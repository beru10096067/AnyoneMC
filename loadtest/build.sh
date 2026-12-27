#!/usr/bin/env bash
# 負荷テストアプリのAPKを作る。
#   ANDROID_HOME … build-tools と platforms/android-34 以上   NDK … r27 以降
#   KS / KSP     … 署名鍵(別名 k)と、パスワードを書いたファイル（リポジトリには入れない）
# 使い方: loadtest/build.sh 出力.apk
set -euo pipefail
OUTAPK=$(realpath -m "$1"); KS=$(realpath "$KS"); KSP=$(realpath "$KSP"); cd "$(dirname "$0")"; W=$(pwd)/build; rm -rf "$W/out"; mkdir -p "$W/out/lib/arm64-v8a" "$W/out/cls" "$W/gen" "$W/out/assets"
BT=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1); AJ=$(ls "$ANDROID_HOME"/platforms/*/android.jar | sort -V | tail -1); CC=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin
get() { [ -f "$W/$1" ] && echo "$3  $W/$1" | sha1sum -c --quiet 2>/dev/null || { curl -fsSL --retry 5 --retry-all-errors "$2" -o "$W/$1"; echo "$3  $W/$1" | sha1sum -c --quiet; }; }
get server.jar https://piston-data.mojang.com/v1/objects/84194a2f286ef7c14ed7ce0090dba59902951553/server.jar 84194a2f286ef7c14ed7ce0090dba59902951553
get xz.jar "${MAVEN:-https://repo.maven.apache.org/maven2}/org/tukaani/xz/1.9/xz-1.9.jar" 1ea4bec1a921180164852c65006d928617bd2caf
[ -d "$W/data" ] || { unzip -qp "$W/server.jar" META-INF/versions/1.20.1/server-1.20.1.jar > "$W/inner.jar"; unzip -qo "$W/inner.jar" 'data/minecraft/worldgen/*' -d "$W"; }
# 地形計算のコードと表（Mojangの設定から作るので、生成物はコミットしない）
python3 native/gen.py "$W/data/minecraft/worldgen" "$W/gen"
: > "$W/gen/gen_spv.h"
for i in 0 1 2 3; do
  { head -1 native/head.glsl; cat "$W/gen/gen_defs.h" native/layout.h; tail -n +2 native/head.glsl; cat native/acc.glsl "$W/gen/gen_kern.inc" native/p$i.glsl; } > "$W/gen/p$i.comp"
  "$NDK"/shader-tools/linux-x86_64/glslc -O --target-env=vulkan1.0 "$W/gen/p$i.comp" -o "$W/gen/p$i.spv"
  python3 -c 'import struct,sys;d=open(sys.argv[1],"rb").read();print("static const uint32_t SPV%s[]={%s};"%(sys.argv[2],",".join(map(str,struct.unpack("<%dI"%(len(d)//4),d)))))' "$W/gen/p$i.spv" $i >> "$W/gen/gen_spv.h"
done
"$CC"/aarch64-linux-android26-clang++ -O3 -std=c++17 -static-libstdc++ -Wl,-z,max-page-size=16384 -s -pie -fPIE -I"$W/gen" -Inative native/bench.cpp -ldl -o "$W/out/lib/arm64-v8a/libbench_exec.so"
# 本体と同じJavaと、待機中のCPUを減らす部品
cp ../app/src/main/assets/agent/libphone-agent.so "$W/out/lib/arm64-v8a/"
cp ../app/src/main/assets/jre/jre17/universal.tar.xz "$W/out/assets/jre17.tar.xz"
"$BT/aapt2" compile --dir res -o "$W/out/res.zip"; "$BT/aapt2" link -I "$AJ" --manifest AndroidManifest.xml -A "$W/out/assets" -0 xz -o "$W/out/u.apk" "$W/out/res.zip"
javac -nowarn -Xlint:-options -source 11 -target 11 -cp "$AJ:$W/xz.jar" -d "$W/out/cls" $(find src -name '*.java')
java -cp "$BT/lib/d8.jar" com.android.tools.r8.D8 --release --min-api 26 --lib "$AJ" --output "$W/out" $(find "$W/out/cls" -name '*.class') "$W/xz.jar"
(cd "$W/out" && zip -q u.apk classes.dex && zip -qr u.apk lib && "$BT/zipalign" -f -p 4 u.apk a.apk)
"$BT/apksigner" sign --ks "$KS" --ks-pass "file:$KSP" --out "$OUTAPK" "$W/out/a.apk"; rm -f "$OUTAPK.idsig"
"$BT/apksigner" verify --print-certs "$OUTAPK"
