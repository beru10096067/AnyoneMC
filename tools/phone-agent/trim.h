#pragma once

#include <jvmti.h>

/* 頼まれたときに、使っていないメモリを端末へ返す処理を、別スレッドで始める */
void trim_start(JavaVM *vm, jvmtiEnv *ti);
