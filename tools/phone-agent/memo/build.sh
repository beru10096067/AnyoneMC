#!/usr/bin/env bash
# 計算の使い回し（phone-memo.jar）を、versions.txt の版ごと・サーバーの種類ごとに作る。
# Mojang の対応表から作る名前の表を含むので、できたものはコミットせず、APKを作るたびに組み立てる。
# 使い方: tools/phone-agent/memo/build.sh 出力フォルダ 作業フォルダ（先に tools/terrain/build.sh を同じ作業フォルダで動かしておく）
set -euo pipefail
OUT=$(realpath "$1"); W=$(realpath "$2"); cd "$(dirname "$0")"
TERRAIN=../../terrain; A=$W/asm.jar:$W/asm-tree.jar:$W/asm-commons.jar; M=$W/memo
rm -rf "$M"; mkdir -p "$M/tool" "$M/jar" "$M/log"
PAPER=1 python3 $TERRAIN/pack/fetch.py versions.txt "$W/versions"
javac -nowarn -encoding UTF-8 --release 17 -XDstringConcat=inline -cp "$A" -d "$M/jar" patcher/tinymemo/*.java
javac -nowarn -encoding UTF-8 -cp "$A:$M/jar" -d "$M/tool" $TERRAIN/pack/Pack.java pack/MemoPack.java pack/Down.java
# 1.16.5 以前のサーバーは Java 8 で動くので、書き換え役は Java 8 でも読める形にする
java -cp "$M/tool:$A" Down "$M/jar"
# 版ごとに別々に作り、並べて進める。CHECK=true なら、組み込んだクラスを JVM に検査させる（時間が延びる）
one() { echo "$1" > "$M/$1.txt"; java -Xmx2g -Dstdout.encoding=UTF-8 -Dfile.encoding=UTF-8 -Dcheck="${CHECK:-false}" -cp "$M/tool:$M/jar:$A" MemoPack "$M/$1.txt" . "$W/versions" "$M/out/$1" > "$M/log/$1" 2>&1 || { cat "$M/log/$1"; return 1; }; cat "$M/log/$1"; }
export -f one; export A M W CHECK
grep -v '^#' versions.txt | grep . | xargs -P"${JOBS:-3}" -I{} bash -c 'one {}'
for d in "$M"/out/*; do cp -r "$d"/. "$M/jar/"; done
cp $TERRAIN/LICENSE-ASM.txt "$M/jar/"
for j in asm asm-tree asm-commons; do unzip -qo "$W/$j.jar" 'org/objectweb/asm/*' -d "$M/jar"; done
rm -f "$OUT/phone-memo.jar"; (cd "$M/jar" && zip -qr -X "$OUT/phone-memo.jar" .)
ls -l "$OUT/phone-memo.jar"
