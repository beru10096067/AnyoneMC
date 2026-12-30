#!/bin/bash
# 使い方: JDK=/usr/lib/jvm/java-21-openjdk-amd64 tools/jre/trim.sh 元の書庫.tar.xz 出力.tar.xz
# Android 用 JRE 17 / 21 / 25 から、サーバーが使わない開発用のモジュール（コンパイラ、デバッガなど）を外して作り直す。
# クラスとネイティブライブラリの中身は変えない。JDK は元の書庫と同じ大きな版（17 / 21 / 25）のもの。PC で jlink を動かすためだけに使う。
# 元の書庫は、コミット a7536d0 の app/src/main/assets/jre/jre*/universal.tar.xz。
set -euo pipefail
HERE=$(cd "$(dirname "$0")" && pwd)
SRC=$(realpath "$1"); OUT=$(realpath -m "$2")
unset JAVA_TOOL_OPTIONS _JAVA_OPTIONS || true
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
# jdk.attach と jdk.internal.jvmstat は、負荷を調べるプラグイン（spark など）が使うので残す
DROP='jdk\.(accessibility|compiler|editpad|graal\..*|hotspot\.agent|internal\.(ed|le|md|opt|vm\..*)|jartool|javadoc|jcmd|jconsole|jdeps|jdi|jlink|jpackage|jshell|jstatd|jdwp\.agent|unsupported\.desktop)'

mkdir "$TMP/jre" "$TMP/mods" "$TMP/jmods"
tar -xJf "$SRC" -C "$TMP/jre"
"$JDK/bin/jimage" extract --dir "$TMP/mods" "$TMP/jre/lib/modules"
(cd "$TMP/mods" && ls | grep -Ex "$DROP" | xargs rm -rf)
python3 "$HERE/nohash.py" "$TMP"/mods/*/module-info.class
# 前の組み合わせ用に作られた一覧。jlink が作り直す
rm -f "$TMP"/mods/java.base/jdk/internal/module/SystemModules\$*.class
for m in "$TMP"/mods/*/; do "$JDK/bin/jmod" create --class-path "$m" "$TMP/jmods/$(basename "$m").jmod"; done
all=$(cd "$TMP/mods" && ls | paste -sd,)
"$JDK/bin/jlink" --module-path "$TMP/jmods" --add-modules "$all" --disable-plugin generate-jli-classes --output "$TMP/new"

cp "$TMP/new/lib/modules" "$TMP/jre/lib/modules"
grep '^MODULES=' "$TMP/new/release" > "$TMP/line"
sed -i -e "/^MODULES=/{r $TMP/line" -e 'd}' "$TMP/jre/release"
# 外したモジュールだけが使うライブラリ
rm -f "$TMP"/jre/lib/{lible,libsaproc,libattach_tool,libjdwp,libdt_socket}.so
rm -rf "$TMP"/jre/legal/jdk.{compiler,javadoc,jshell,internal.le,internal.ed,internal.opt,internal.md,internal.vm.compiler,graal.compiler}
chmod -R u+rwX,go+rX "$TMP/jre"
# 展開に使うメモリは辞書の大きさで決まる。スマホ向けに 16MiB にする
tar --sort=name --owner=0 --group=0 --numeric-owner --mtime=2026-01-01 -C "$TMP/jre" -cf - . | xz --lzma2=preset=9e,dict=16MiB > "$OUT"
ls -l "$OUT"
