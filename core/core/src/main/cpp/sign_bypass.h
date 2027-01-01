#pragma once

#include <jni.h>

#ifdef __cplusplus
extern "C" {
#endif

jboolean do_io_redirect(JNIEnv *env, jclass clazz, jstring source_, jstring target_);
jboolean do_io_redirect_mix(JNIEnv *env, jclass clazz, jstring source_, jstring target_);
jboolean do_io_redirect_dobby(JNIEnv *env, jclass clazz, jstring source_, jstring target_);
jboolean do_io_redirect_xp_mix(JNIEnv *env, jclass clazz, jstring source_, jstring target_);
jboolean do_io_redirect_np(JNIEnv *env, jclass clazz, jstring source_, jstring target_);
jboolean do_io_redirect_seccomp_np(JNIEnv *env, jclass clazz, jstring source_, jstring target_);
jboolean fpa_enable_io_redirect_plt(JNIEnv *env, jclass clazz, jstring self, jstring source);
void mix_binder_pm_redirect_register(JNIEnv *env);
jboolean do_io_redirect_binder_engine(JNIEnv *env, jclass clazz, jstring source_, jstring target_);
jboolean fpa_got_binder_enable(JNIEnv *env, jclass clazz, jstring target,
                               jint has_cert_code, jint check_sigs_code,
                               jint get_info_code, jint level);

#ifdef __cplusplus
}
#endif
