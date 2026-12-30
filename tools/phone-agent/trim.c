/*
 * trim.c: 誰も遊んでいないときに、サーバーが抱えたままの空きメモリを端末へ返す。
 *
 * Java は一度広げたヒープ（Java が使うメモリの置き場）を、無人になってもほとんど縮めない。
 * アプリは無人が続くと tmp/ に目印のファイルを置く。それを見つけたら、その1回だけ空きの上限を小さくして
 * 全体の片付け（full GC）をする。設定はすぐ戻すので、遊んでいる間の動きは変わらない。
 */
#define _GNU_SOURCE
#include "trim.h"
#include <malloc.h>
#include <pthread.h>
#include <stdio.h>
#include <string.h>
#include <time.h>
#include <unistd.h>

/* 作業ディレクトリはサーバーのフォルダ。アプリ側は MemoryTrim.kt */
static const char REQUEST[] = "tmp/anyonemc-trim";

static JavaVM *jvm;
static jvmtiEnv *jvmti;

static long rss_mb(void) {
    long size, rss = -1;
    FILE *f = fopen("/proc/self/statm", "r");
    if (f == NULL) return -1;
    if (fscanf(f, "%ld %ld", &size, &rss) != 2) rss = -1;
    fclose(f);
    return rss < 0 ? -1 : (long) (rss * (sysconf(_SC_PAGESIZE) / 1024.0) / 1024);
}

/* HotSpotDiagnosticMXBean は、実行中に変えてよい設定だけを受け付ける。使えなければ NULL */
static jobject diagnostics(JNIEnv *env, jmethodID *get, jmethodID *set, jmethodID *value) {
    jclass factory = (*env)->FindClass(env, "java/lang/management/ManagementFactory");
    if (factory == NULL) return NULL;
    jclass bean = (*env)->FindClass(env, "com/sun/management/HotSpotDiagnosticMXBean");
    if (bean == NULL) return NULL;
    jclass option = (*env)->FindClass(env, "com/sun/management/VMOption");
    if (option == NULL) return NULL;
    jmethodID find = (*env)->GetStaticMethodID(env, factory, "getPlatformMXBean",
                                               "(Ljava/lang/Class;)Ljava/lang/management/PlatformManagedObject;");
    if (find == NULL) return NULL;
    *get = (*env)->GetMethodID(env, bean, "getVMOption", "(Ljava/lang/String;)Lcom/sun/management/VMOption;");
    if (*get == NULL) return NULL;
    *set = (*env)->GetMethodID(env, bean, "setVMOption", "(Ljava/lang/String;Ljava/lang/String;)V");
    if (*set == NULL) return NULL;
    *value = (*env)->GetMethodID(env, option, "getValue", "()Ljava/lang/String;");
    if (*value == NULL) return NULL;
    jobject b = (*env)->CallStaticObjectMethod(env, factory, find, bean);
    return (*env)->ExceptionCheck(env) ? NULL : b;
}

static void trim(JNIEnv *env) {
    jmethodID get, set, value;
    long before = rss_mb();
    jobject bean = diagnostics(env, &get, &set, &value);
    if (bean == NULL) return;
    /* Min ≦ Max を保つ順に下げ、逆の順で戻す */
    const char *const name[2] = {"MinHeapFreeRatio", "MaxHeapFreeRatio"};
    const char *const low[2] = {"5", "10"};
    jstring key[2], old[2];
    for (int i = 0; i < 2; i++) {
        if ((key[i] = (*env)->NewStringUTF(env, name[i])) == NULL) return;
        jobject o = (*env)->CallObjectMethod(env, bean, get, key[i]);
        if ((*env)->ExceptionCheck(env) || o == NULL) return;
        old[i] = (*env)->CallObjectMethod(env, o, value);
        if ((*env)->ExceptionCheck(env) || old[i] == NULL) return;
    }
    int lowered = 0;
    for (; lowered < 2; lowered++) {
        jstring v = (*env)->NewStringUTF(env, low[lowered]);
        if (v != NULL) (*env)->CallVoidMethod(env, bean, set, key[lowered], v);
        if ((*env)->ExceptionCheck(env)) break;
    }
    (*env)->ExceptionClear(env);
    /* System.gc() は起動オプションで止めてあるが、こちらは効く */
    if (lowered == 2) (*jvmti)->ForceGarbageCollection(jvmti);
    while (lowered-- > 0) {
        (*env)->CallVoidMethod(env, bean, set, key[lowered], old[lowered]);
        (*env)->ExceptionClear(env);
    }
#ifdef __ANDROID__
    mallopt(-101 /* M_PURGE。Android 9 より前では何もしない */, 0);
#endif
    /* 空いた場所を端末へ返す作業は、片付けの後に裏で少しずつ進む */
    struct timespec t = {5, 0};
    nanosleep(&t, NULL);
    printf("[App] phone-agent: メモリ返却 %ld %ld\n", before, rss_mb());
    fflush(stdout);
}

static void *run(void *unused) {
    (void) unused;
    for (;;) {
        struct timespec t = {5, 0};
        nanosleep(&t, NULL);
        /* 消せたときだけ1回行う */
        if (unlink(REQUEST) != 0) continue;
        JNIEnv *env;
        JavaVMAttachArgs a = {JNI_VERSION_10, (char *) "phone-agent trim", NULL};
        if ((*jvm)->AttachCurrentThreadAsDaemon(jvm, (void **) &env, &a) != JNI_OK) continue;
        trim(env);
        (*env)->ExceptionClear(env);
        (*jvm)->DetachCurrentThread(jvm);
    }
    return NULL;
}

void trim_start(JavaVM *vm, jvmtiEnv *ti) {
    jvm = vm;
    jvmti = ti;
    pthread_t t;
    pthread_attr_t a;
    pthread_attr_init(&a);
    pthread_attr_setdetachstate(&a, PTHREAD_CREATE_DETACHED);
    pthread_create(&t, &a, run, NULL);
    pthread_attr_destroy(&a);
}
