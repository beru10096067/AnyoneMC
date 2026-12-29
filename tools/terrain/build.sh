#!/usr/bin/env bash
# 地形の計算を速くする部品（libterrain.so、terrain-probe、terrain.jar）を作る。
# Mojang の設定から作るコードを含むので、できたものはコミットせず、APKを作るたびに組み立てる。
#   NDK … r27 以降   JAVA_HOME … JDK 17 以降（省略時は javac のある所）
# 使い方: tools/terrain/build.sh 出力フォルダ [作業フォルダ]
set -euo pipefail
mkdir -p "$1"; OUT=$(realpath "$1"); cd "$(dirname "$0")"; W=$(realpath -m "${2:-build}"); mkdir -p "$W/gen"
CC=$NDK/toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android26-clang++
JH=${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")}
MAVEN=${MAVEN:-https://repo.maven.apache.org/maven2}
get() { [ -f "$W/$1" ] && echo "$3  $W/$1" | sha1sum -c --quiet 2>/dev/null || { curl -fsSL --retry 5 --retry-all-errors "$2" -o "$W/$1"; echo "$3  $W/$1" | sha1sum -c --quiet; }; }
get server.jar https://piston-data.mojang.com/v1/objects/84194a2f286ef7c14ed7ce0090dba59902951553/server.jar 84194a2f286ef7c14ed7ce0090dba59902951553
get mojang.txt https://piston-data.mojang.com/v1/objects/0b4dba049482496c507b2387a73a913230ebbd76/server.txt 0b4dba049482496c507b2387a73a913230ebbd76
get intermediary.jar https://maven.fabricmc.net/net/fabricmc/intermediary/1.20.1/intermediary-1.20.1-v2.jar 20ba9399cb5a23aa06ea901eff0a84e648d866db
get mcp.zip https://maven.minecraftforge.net/de/oceanlabs/mcp/mcp_config/1.20.1-20230612.114412/mcp_config-1.20.1-20230612.114412.zip c7d29380ddb38becad7c0819b5b325e43bca23f0
get asm.jar "$MAVEN/org/ow2/asm/asm/9.6/asm-9.6.jar" aa205cf0a06dbd8e04ece91c0b37c3f5d567546a
get asm-tree.jar "$MAVEN/org/ow2/asm/asm-tree/9.6/asm-tree-9.6.jar" c0cdda9d211e965d2a4448aa3fd86110f2f8c2de
get asm-commons.jar "$MAVEN/org/ow2/asm/asm-commons/9.6/asm-commons-9.6.jar" f1a9e5508eff490744144565c47326c8648be309
rm -rf "$W/srv" "$W/data" "$W/hook" "$W/tool" "$W/jar"; mkdir -p "$W/srv" "$W/hook" "$W/tool" "$W/jar"
unzip -qo "$W/server.jar" 'META-INF/libraries/*' 'META-INF/versions/*' -d "$W/srv"
S=$W/srv/META-INF/versions/1.20.1/server-1.20.1.jar; zip -qd "$S" 'META-INF/*.SF' 'META-INF/*.RSA'
unzip -qo "$S" 'data/minecraft/worldgen/*' -d "$W"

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

# サーバーに足すクラス。難読化名で書いたものを、Fabric と Forge の名前にも置き換える
unzip -qo "$W/intermediary.jar" mappings/mappings.tiny -d "$W"; unzip -qo "$W/mcp.zip" config/joined.tsrg -d "$W"
A=$W/asm.jar:$W/asm-tree.jar:$W/asm-commons.jar
javac -nowarn --release 17 -proc:none -cp "$(find "$W/srv" -name '*.jar' | tr '\n' ':')" -d "$W/hook" hook/AnyoneTerrain.java
javac -nowarn --release 17 -cp "$A" -d "$W/tool" remap/Remap.java
javac -nowarn --release 17 -cp "$A" -d "$W/jar" patcher/terrain/Patcher.java
java -cp "$W/tool:$A" Remap "$S" "$W/mojang.txt" "$W/mappings/mappings.tiny" "$W/config/joined.tsrg" "$W/hook" "$W/jar"
cp LICENSE-ASM.txt "$W/jar/"
rm -f "$OUT/terrain.jar"; (cd "$W/jar" && unzip -qo "$W/asm.jar" 'org/objectweb/asm/*' && zip -qr -X "$OUT/terrain.jar" .)
ls -l "$OUT"/libterrain.so "$OUT"/terrain-probe "$OUT"/terrain.jar
