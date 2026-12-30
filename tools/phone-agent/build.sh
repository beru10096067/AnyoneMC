#!/bin/sh
# 使い方: ANDROID_NDK_HOME=… JAVA_HOME=… tools/phone-agent/build.sh
# JAVA_HOME は jvmti.h のためだけに使う（JDK 17 以降）。
set -eu
cd "$(dirname "$0")"
ASSETS=../../app/src/main/assets/agent
OUT=$ASSETS/libphone-agent.so
CC="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/clang"
"$CC" --target=aarch64-linux-android26 \
    -O2 -Wall -Wextra -Werror -shared -fPIC -s \
    -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" \
    -Wl,-soname,libphone-agent.so -Wl,-z,max-page-size=16384 \
    -o "$OUT" phone-agent.c tuner.c memo.c trim.c
"$CC" --target=aarch64-linux-android26 -O2 -Wall -Wextra -Werror -fPIE -pie -s \
    -Wl,-z,max-page-size=16384 -o "$ASSETS/core-launcher" core-launcher.c
ls -l "$ASSETS"
