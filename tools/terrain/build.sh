#!/usr/bin/env bash
# 地形の計算を速くする部品（libterrain.so、terrain-probe、terrain.jar）を作る。
# Mojang の設定から作るコードを含むので、できたものはコミットせず、APKを作るたびに組み立てる。
#   NDK … r27 以降   JAVA_HOME … JDK 21 以降（省略時は javac のある所）
# 使い方: tools/terrain/build.sh 出力フォルダ [作業フォルダ]
set -euo pipefail
mkdir -p "$1"; OUT=$(realpath "$1"); cd "$(dirname "$0")"; W=$(realpath -m "${2:-build}"); mkdir -p "$W/gen"
CC=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android26-clang++
JH=${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")}
MAVEN=${MAVEN:-https://repo.maven.apache.org/maven2}
get() { [ -f "$W/$1" ] && echo "$3  $W/$1" | sha1sum -c --quiet 2>/dev/null || { curl -fsSL --retry 5 --retry-all-errors "$2" -o "$W/$1"; echo "$3  $W/$1" | sha1sum -c --quiet; }; }
get server.jar https://piston-data.mojang.com/v1/objects/84194a2f286ef7c14ed7ce0090dba59902951553/server.jar 84194a2f286ef7c14ed7ce0090dba59902951553
get asm.jar "$MAVEN/org/ow2/asm/asm/9.11.1/asm-9.11.1.jar" edb29aa0c2da2918ce338fb7b218c21ea138dde2
get asm-tree.jar "$MAVEN/org/ow2/asm/asm-tree/9.11.1/asm-tree-9.11.1.jar" ad2b01f445d65aa84cb65900d1c848d121843986
get asm-commons.jar "$MAVEN/org/ow2/asm/asm-commons/9.11.1/asm-commons-9.11.1.jar" 3707c04c3f7197c3d1d8dbc728b791a58809a59e
rm -rf "$W/data" "$W/tool" "$W/jar"; mkdir -p "$W/tool" "$W/jar"
unzip -qp "$W/server.jar" META-INF/versions/1.20.1/server-1.20.1.jar > "$W/inner.jar"; unzip -qo "$W/inner.jar" 'data/minecraft/worldgen/*' -d "$W"

# 計算のコードと表
python3 native/gen.py "$W/data/minecraft/worldgen" "$W/gen"
: > "$W/gen/gen_spv.h"
for i in 0 1 2 3; do
  { head -1 native/head.glsl; cat "$W/gen/gen_defs.h" native/layout.h; tail -n +2 native/head.glsl; cat native/acc.glsl "$W/gen/gen_kern.inc" native/p$i.glsl; } > "$W/gen/p$i.comp"
  "$NDK"/shader-tools/linux-x86_64/glslc -O --target-env=vulkan1.0 "$W/gen/p$i.comp" -o "$W/gen/p$i.spv"
  python3 -c 'import struct,sys;d=open(sys.argv[1],"rb").read();print("static const uint32_t SPV%s[]={%s};"%(sys.argv[2],",".join(map(str,struct.unpack("<%dI"%(len(d)//4),d)))))' "$W/gen/p$i.spv" $i >> "$W/gen/gen_spv.h"
done

# -ffp-contract=off: Java と同じ丸めにして、公式と同じ地形にする
FLAGS=(-O3 -ffp-contract=off -std=c++17 -static-libstdc++ -Wl,-z,max-page-size=16384 -s "-I$W/gen" -Inative)
"$CC" "${FLAGS[@]}" -shared -fPIC -fvisibility=hidden -I"$JH/include" -I"$JH/include/linux" native/agent.cpp -ldl -o "$OUT/libterrain.so"
"$CC" "${FLAGS[@]}" -pie -fPIE native/probe.cpp -ldl -o "$OUT/terrain-probe"

# サーバーに足すクラス。versions.txt の版ごとにコンパイルし、公式・Fabric・Forge の名前に置き換える
A=$W/asm.jar:$W/asm-tree.jar:$W/asm-commons.jar
python3 pack/fetch.py versions.txt "$W/versions"
javac -nowarn --release 17 -cp "$A" -d "$W/jar" patcher/terrain/Patcher.java
javac -nowarn -cp "$A" -d "$W/tool" pack/Pack.java
java -Xmx6g -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -cp "$W/tool:$A" Pack versions.txt hook/AnyoneTerrain.java "$W/versions" "$W/jar"
cp LICENSE-ASM.txt "$W/jar/"
rm -f "$OUT/terrain.jar"; (cd "$W/jar" && unzip -qo "$W/asm.jar" 'org/objectweb/asm/*' && zip -qr -X "$OUT/terrain.jar" .)
ls -l "$OUT"/libterrain.so "$OUT"/terrain-probe "$OUT"/terrain.jar
