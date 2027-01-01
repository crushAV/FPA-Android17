#include "native_diag.h"

#include <android/api-level.h>
#include <android/log.h>
#include <dlfcn.h>
#include <errno.h>
#include <linux/seccomp.h>
#include <stdio.h>
#include <string.h>
#include <sys/prctl.h>
#include <sys/syscall.h>
#include <unistd.h>

#include "dobby.h"

#ifndef __NR_seccomp
#define __NR_seccomp 277
#endif

static void sanitize_into(char *out, size_t out_size, const char *in) {
    if (out_size == 0) return;
    size_t j = 0;
    if (in != nullptr) {
        for (size_t i = 0; in[i] != '\0' && j + 1 < out_size && j < 220; i++) {
            char c = in[i];
            if (c == '"' || c == '\\' || c == '\n' || c == '\r' || c == '\t') c = '\'';
            out[j++] = c;
        }
    }
    out[j] = '\0';
}

void fpa_diag_log(const char *category, const char *event, const char *status,
                  const char *detail) {
    char c[48], e[64], s[32], d[224];
    sanitize_into(c, sizeof(c), category);
    sanitize_into(e, sizeof(e), event);
    sanitize_into(s, sizeof(s), status);
    sanitize_into(d, sizeof(d), detail);
    __android_log_print(ANDROID_LOG_INFO, "FPADiag",
                        "{\"scope\":\"native\",\"pid\":%d,\"tid\":%ld,\"cat\":\"%s\","
                        "\"event\":\"%s\",\"status\":\"%s\",\"detail\":\"%s\"}",
                        getpid(), (long) syscall(SYS_gettid), c, e, s, d);
}

static bool test_user_notif_supported() {
#if defined(__linux__) && defined(__NR_seccomp) && defined(SECCOMP_GET_ACTION_AVAIL)
    uint32_t action = SECCOMP_RET_USER_NOTIF;
    errno = 0;
    long ret = syscall(__NR_seccomp, SECCOMP_GET_ACTION_AVAIL, 0, &action);
    return ret == 0;
#else
    return false;
#endif
}

static bool test_seccomp_available() {
    errno = 0;
    long ret = prctl(PR_GET_SECCOMP, 0, 0, 0, 0);
    return ret >= 0;
}

static bool test_binder_loaded() {
    void *handle = dlopen("libbinder.so", RTLD_NOW | RTLD_NOLOAD);
    if (handle != nullptr) {
        dlclose(handle);
        return true;
    }
    handle = dlopen("libbinder.so", RTLD_NOW | RTLD_LOCAL);
    if (handle != nullptr) {
        // 保持引用，避免已打开的 libbinder 被卸载；GotBinder 依赖其 GOT。
        return true;
    }
    return false;
}

const char *fpa_native_self_check() {
    static char buffer[512];
    static bool initialized = false;
    if (!initialized) {
        bool seccomp = test_seccomp_available();
        bool user_notif = test_user_notif_supported();
        bool binder = test_binder_loaded();
        bool dobby = reinterpret_cast<uintptr_t>(&DobbyHook) != 0;
        bool plt = true;
        int api = android_get_device_api_level();
        snprintf(buffer, sizeof(buffer),
                 "seccomp=%d;dobby=%d;plt=%d;binder=%d;user_notif=%d;api=%d",
                 seccomp ? 1 : 0, dobby ? 1 : 0, plt ? 1 : 0, binder ? 1 : 0,
                 user_notif ? 1 : 0, api > 0 ? api : __ANDROID_API__);
        initialized = true;
    }
    return buffer;
}

jstring fpa_native_self_check_jni(JNIEnv *env, jclass) {
    const char *raw = fpa_native_self_check();
    return env->NewStringUTF(raw);
}
