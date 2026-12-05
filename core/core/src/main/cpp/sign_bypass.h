#pragma once

#include <jni.h>

#ifdef __cplusplus
extern "C" {
#endif

jboolean do_io_redirect(JNIEnv *env, jclass clazz, jstring source_, jstring target_);
jboolean do_io_redirect_mix(JNIEnv *env, jclass clazz, jstring source_, jstring target_);
void do_io_redirect_dobby(JNIEnv *env, jclass clazz, jstring source_, jstring target_);
jboolean do_io_redirect_np(JNIEnv *env, jclass clazz, jstring source_, jstring target_);
jboolean fpa_enable_io_redirect_plt(JNIEnv *env, jclass clazz, jstring self, jstring source);
void mix_binder_pm_redirect_register(JNIEnv *env);

#ifdef __cplusplus
}
#endif
