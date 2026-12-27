/*
 * librt.c: HotSpot 8 は単調時計（clock_gettime）を dlopen("librt.so.1") の中から探す。
 * Android では libc に入っていて librt が無いため、見つからずに System.nanoTime() が壁時計になり、
 * 時刻合わせのたびにサーバーの tick が飛ぶ。dlsym は依存先の libc まで探すので、中身は空でよい。
 */
