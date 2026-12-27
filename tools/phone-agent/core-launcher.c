/*
 * 使い方: core-launcher コマンド 引数…
 * 端末がアプリに使わせていない速いコアを足してから、渡されたコマンドに置き換わる（プロセス番号は変わらない）。
 *
 * サーバーは起動時に見えたコアの数で地形生成の作業役の数を決めるため、Java を起動する前に行う。
 * 今使えるコアは減らさない。一番遅い組は、生成は速くなるが1チャンクの CPU 時間が増えるので足さない。
 * 性能がわからない、全コアが同じ性能、端末が許さない場合は、何も変えずに起動する。
 */
#define _GNU_SOURCE
#include <errno.h>
#include <sched.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#ifndef CPU_DIR
#define CPU_DIR "/sys/devices/system/cpu"
#endif
#define MAX_CPU 64

static long read_long(const char *name, int cpu) {
    char path[256];
    long v = 0;
    snprintf(path, sizeof path, CPU_DIR "/cpu%d/%s", cpu, name);
    FILE *f = fopen(path, "r");
    if (f == NULL) return 0;
    if (fscanf(f, "%ld", &v) != 1) v = 0;
    fclose(f);
    return v;
}

/* 全コアの値が読めたときだけ 1 を返し、一番遅い組より速いコアを set に足す */
static int add_faster(const char *name, int count, cpu_set_t *set) {
    long v[MAX_CPU], slowest = 0;
    for (int c = 0; c < count; c++) {
        v[c] = read_long(name, c);
        if (v[c] <= 0) return 0;
        if (c == 0 || v[c] < slowest) slowest = v[c];
    }
    for (int c = 0; c < count; c++) if (v[c] > slowest) CPU_SET(c, set);
    return 1;
}

static void print_set(const cpu_set_t *set) {
    for (int c = 0; c < MAX_CPU; c++) if (CPU_ISSET(c, set)) printf(" %d", c);
}

int main(int argc, char **argv) {
    cpu_set_t before, want, after;
    int count = (int) sysconf(_SC_NPROCESSORS_CONF);
    if (argc < 2) return 2;
#ifdef CPU_COUNT_TEST
    count = CPU_COUNT_TEST;
#endif
    if (count > 0 && count <= MAX_CPU && sched_getaffinity(0, sizeof before, &before) == 0) {
        want = before;
        if ((add_faster("cpu_capacity", count, &want) || add_faster("cpufreq/cpuinfo_max_freq", count, &want))
            && !CPU_EQUAL(&want, &before)
            && sched_setaffinity(0, sizeof want, &want) == 0
            && sched_getaffinity(0, sizeof after, &after) == 0 && !CPU_EQUAL(&after, &before)) {
            printf("[App] 使えるコアを追加:");
            print_set(&before);
            printf(" →");
            print_set(&after);
            printf("\n");
            fflush(stdout);
        }
    }
    execv(argv[1], argv + 1);
    fprintf(stderr, "%s: %s\n", argv[1], strerror(errno));
    return 127;
}
