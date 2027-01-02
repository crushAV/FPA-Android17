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
void mix_set_shell_guard(JNIEnv *env, jclass clazz, jboolean enable);
void mix_binder_pm_redirect_register(JNIEnv *env);
jboolean do_io_redirect_binder_engine(JNIEnv *env, jclass clazz, jstring source_, jstring target_);
jboolean fpa_got_binder_enable(JNIEnv *env, jclass clazz, jstring target,
                               jint has_cert_code, jint check_sigs_code,
                               jint get_info_code, jint get_info_versioned_code,
                               jint check_uid_signatures_code, jint has_uid_cert_code,
                               jint level);
jint fpa_read_pm_transaction_code(JNIEnv *env, jclass clazz, jstring field_name);

#ifdef __cplusplus
}
#endif
