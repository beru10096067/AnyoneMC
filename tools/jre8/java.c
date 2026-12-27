/*
 * java.c: JRE 8 の bin/java の代わりに使う起動役。元の java と同じく JLI_Launch を呼ぶだけだが、その前にヒープの印を切る。
 *
 * Android 11 以降の arm64 では、malloc が返す番地の上位 8 ビットに検査用の印（タグ）が付く。
 * OpenJDK 8 の HotSpot は番地が 48 ビットに収まる前提で機械語を作るため、印があると起動直後に
 * "guarantee(val < (1U << nbits)) failed: Field too big for insn" で落ちる。
 * アプリ本体と違い、別プロセスとして実行するものには targetSdk による除外が効かないので、ここで切る。
 *
 * もうひとつ、この JRE の libnet.so は読み込まれるときに標準入力（fd 0）を閉じてしまい、コンソールの命令が届かなくなる。
 * 実行ファイルが公開する関数は .so の中からの呼び出しでも優先されるので、close を差し替えて fd 0 だけは閉じない。
 */
#include <malloc.h>
#include <sys/syscall.h>
#include <unistd.h>

typedef unsigned char jboolean;
typedef int jint;

int JLI_Launch(int argc, char **argv, int jargc, const char **jargv, int appclassc, const char **appclassv,
               const char *fullversion, const char *dotversion, const char *pname, const char *lname,
               jboolean javaargs, jboolean cpwildcard, jboolean javaw, jint ergo);

__attribute__((visibility("default"))) int close(int fd) {
    return fd == STDIN_FILENO ? 0 : (int) syscall(SYS_close, fd);
}

int main(int argc, char **argv) {
    /* 対応していない古い Android では 0 が返るだけで、何も起きない */
    mallopt(M_BIONIC_SET_HEAP_TAGGING_LEVEL, M_HEAP_TAGGING_LEVEL_NONE);
    return JLI_Launch(argc, argv, 0, 0, 0, 0, "1.8.0_482", "1.8", "java", "java", 0, 1, 0, 0);
}
