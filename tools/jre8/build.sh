#!/bin/sh
# 使い方: JAVA8_HOME=… ANDROID_NDK_HOME=… tools/jre8/build.sh
# Minecraft 1.16.5 以前に使う Android 用 JRE 8 の書庫（assets/jre/jre8/universal.tar.xz）を作る。
# 中身は FoldCraftLauncher が配っている OpenJDK 8u482（bionic / aarch64）。クラスとライブラリの中身は変えない。
#  - .jar.pack を先に .jar へ戻す（書庫は約10MB増えるが、アプリ側で unpack200 を動かさずに済む）
#  - サーバーで使わない道具を除く。lib/fonts の Lucida は OpenJDK のライセンスの対象外なので必ず除く
#  - bin/java を java.c に替え、librt.c を足す（理由は各ファイルの先頭）
# JAVA8_HOME は、PC で unpack200 を動かすためだけに使う。
set -eu
cd "$(dirname "$0")"
SRC=$PWD
COMMIT=b39b64cbad0b07b91aad204378d80b35c1014edc
OUT=$PWD/../../app/src/main/assets/jre/jre8
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
mkdir "$TMP/jre" "$OUT" 2>/dev/null || true

git clone -q --depth 1 --filter=blob:none --no-checkout https://github.com/FCL-Team/FoldCraftLauncher "$TMP/fcl"
git -C "$TMP/fcl" fetch -q --depth 1 --filter=blob:none origin "$COMMIT"
for f in universal bin-arm64; do
    git -C "$TMP/fcl" show "$COMMIT:FCL/src/main/jreAssets/app_runtime/java/jre8/$f.tar.xz" > "$TMP/$f.tar.xz"
done
(cd "$TMP" && sha256sum -c) < sha256.txt
for f in universal bin-arm64; do tar -xJf "$TMP/$f.tar.xz" -C "$TMP/jre"; done

cd "$TMP/jre"
find . -name '*.pack' | while read -r p; do "$JAVA8_HOME/bin/unpack200" --remove-pack-file "$p" "${p%.pack}"; done
find bin -type f ! -name java -exec rm {} +
rm -r lib/fonts
rm -f lib/aarch64/libjdwp.so lib/aarch64/libdt_socket.so lib/aarch64/libhprof.so lib/aarch64/libjava_crw_demo.so \
    lib/aarch64/libnpt.so lib/aarch64/libunpack.so lib/jvm.hprof.txt
CC="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/clang --target=aarch64-linux-android26 \
    -O2 -Wall -Wextra -Werror -s -Wl,-z,max-page-size=16384"
$CC -rdynamic -o bin/java "$SRC/java.c" -Llib/aarch64/jli -ljli
$CC -shared -fPIC -nostartfiles -Wl,--no-as-needed -Wl,-soname,librt.so.1 -o lib/aarch64/librt.so.1 "$SRC/librt.c"
chmod -R u+rwX,go+rX .
tar --sort=name --owner=0 --group=0 --numeric-owner --mtime=2026-01-01 -cf - . | xz -9e > "$OUT/universal.tar.xz"
ls -l "$OUT/universal.tar.xz"
