#pragma once
#include <jni.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

void fpa_diag_log(const char *category, const char *event, const char *status,
                  const char *detail);
const char *fpa_native_self_check();
jstring fpa_native_self_check_jni(JNIEnv *env, jclass clazz);
void fpa_svc_detector_init();
void fpa_svc_detector_on_syscall(uintptr_t instruction_pointer, long nr,
                                 const char *path, const char *source,
                                 const char *target);
jboolean fpa_svc_observer_install(JNIEnv *env, jclass clazz, jstring source, jstring target);

#ifdef __cplusplus
}
#endif
