// NPatch 过签引擎的 native 侧：libc open/openat/fopen 重定向 + stat 系列大小伪装。
// 能力对齐 NPatch 的 enableOpenatHook：让它读取本包路径时拿到原始 APK 的内容与大小。

#include <jni.h>

#include <android/log.h>
#include <atomic>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <link.h>
#include <stdarg.h>
#include <stdio.h>
#include <string.h>
#include <mutex>
#include <string>
#include <sys/stat.h>
#include <sys/sysmacros.h>

#include "bypass_state.h"
#include "dobby.h"

namespace np_redirect {

constexpr const char *kTag = "FPANp";

void logp(const char *fmt, ...) {
    va_list ap;
    va_start(ap, fmt);
    __android_log_vprint(ANDROID_LOG_INFO, kTag, fmt, ap);
    va_end(ap);
}

using openat_t = int (*)(int, const char *, int, ...);
using open_t = int (*)(const char *, int, ...);
using fopen_t = FILE *(*)(const char *, const char *);
using stat_t = int (*)(const char *, struct stat *);
using lstat_t = int (*)(const char *, struct stat *);
using fstatat_t = int (*)(int, const char *, struct stat *, int);
using statx_t = int (*)(int, const char *, int, unsigned, struct statx *);
using dl_iterate_phdr_t = int (*)(int (*)(struct dl_phdr_info *, size_t, void *), void *);

std::recursive_mutex g_lock;
bool g_installed = false;
bool g_install_ok = false;

dobby_dummy_func_t g_openat_raw = nullptr;
dobby_dummy_func_t g_open_raw = nullptr;
dobby_dummy_func_t g_fopen_raw = nullptr;
dobby_dummy_func_t g_stat_raw = nullptr;
dobby_dummy_func_t g_lstat_raw = nullptr;
dobby_dummy_func_t g_fstatat_raw = nullptr;
dobby_dummy_func_t g_statx_raw = nullptr;
dobby_dummy_func_t g_dl_iterate_raw = nullptr;
std::atomic<int> g_stat_hit{0};

int openat_hook(int dirfd, const char *path, int flags, ...) {
    mode_t mode = 0;
    if ((flags & O_CREAT) != 0) {
        va_list ap;
        va_start(ap, flags);
        mode = static_cast<mode_t>(va_arg(ap, int));
        va_end(ap);
    }
    openat_t raw = reinterpret_cast<openat_t>(g_openat_raw);
    if (raw == nullptr) {
        errno = ENOSYS;
        return -1;
    }
    fpa_bypass::note_probe("openat", path, __builtin_return_address(0));
    const char *next = fpa_bypass::redirect(path);
    if (next != path) {
        return raw(AT_FDCWD, next, flags, mode);
    }
    return raw(dirfd, path, flags, mode);
}

int open_hook(const char *path, int flags, ...) {
    mode_t mode = 0;
    if ((flags & O_CREAT) != 0) {
        va_list ap;
        va_start(ap, flags);
        mode = static_cast<mode_t>(va_arg(ap, int));
        va_end(ap);
    }
    open_t raw = reinterpret_cast<open_t>(g_open_raw);
    if (raw == nullptr) {
        errno = ENOSYS;
        return -1;
    }
    fpa_bypass::note_probe("open", path, __builtin_return_address(0));
    return raw(fpa_bypass::redirect(path), flags, mode);
}

FILE *fopen_hook(const char *path, const char *mode) {
    fopen_t raw = reinterpret_cast<fopen_t>(g_fopen_raw);
    if (raw == nullptr) {
        errno = ENOSYS;
        return nullptr;
    }
    fpa_bypass::note_probe("fopen", path, __builtin_return_address(0));
    return raw(fpa_bypass::redirect(path), mode);
}

/**
 * 判断一个已加载模块是否属于 FPA 注入的库。
 *
 * 安全 SDK 用 dl_iterate_phdr 枚举模块列表，看到多出来的
 * libfpa/liblsplant/libpine 等就能判定被注入。这条路径不经过
 * open/read，所以文件层面的重定向拦不住。
 */
bool is_injected_module(const char *name) {
    if (name == nullptr || *name == '\0') {
        return false;
    }
    static const char *const kMarkers[] = {
            "libfpacore",
            "libfpa.so",
            "liblsplant",
            "libpine",
            "hook_core",
    };
    for (const char *marker : kMarkers) {
        if (strstr(name, marker) != nullptr) {
            return true;
        }
    }
    return false;
}

struct DlIterateArgs {
    int (*callback)(struct dl_phdr_info *, size_t, void *);
    void *data;
};

int dl_iterate_phdr_filter(struct dl_phdr_info *info, size_t size, void *data) {
    auto *args = static_cast<DlIterateArgs *>(data);
    if (info != nullptr && is_injected_module(info->dlpi_name)) {
        // 跳过注入库，但继续枚举：返回 0 表示继续。
        return 0;
    }
    return args->callback(info, size, args->data);
}

int dl_iterate_phdr_hook(int (*callback)(struct dl_phdr_info *, size_t, void *), void *data) {
    dl_iterate_phdr_t raw = reinterpret_cast<dl_iterate_phdr_t>(g_dl_iterate_raw);
    if (raw == nullptr) {
        errno = ENOSYS;
        return -1;
    }
    if (callback == nullptr) {
        return raw(callback, data);
    }
    DlIterateArgs args{callback, data};
    return raw(dl_iterate_phdr_filter, &args);
}

// 重定向之后 open 返回的是原包，但 stat 仍看到补丁包，两者大小不一致会让校验器起疑。
void spoof_stat_size(const char *path, struct stat *buf) {
    if (buf == nullptr || fpa_bypass::target_path().empty() || !fpa_bypass::is_self_apk(path)) {
        return;
    }
    stat_t raw = reinterpret_cast<stat_t>(g_stat_raw);
    if (raw == nullptr) {
        return;
    }
    struct stat src{};
    if (raw(fpa_bypass::target_path().c_str(), &src) != 0) {
        return;
    }
    if (buf->st_size == src.st_size) {
        return;
    }
    buf->st_size = src.st_size;
    int hit = g_stat_hit.fetch_add(1);
    if (hit < 6) {
        logp("stat size 已伪装 #%d -> %lld", hit + 1, static_cast<long long>(src.st_size));
    }
}

int stat_hook(const char *path, struct stat *buf) {
    stat_t raw = reinterpret_cast<stat_t>(g_stat_raw);
    if (raw == nullptr) {
        errno = ENOSYS;
        return -1;
    }
    int rc = raw(path, buf);
    if (rc == 0) {
        spoof_stat_size(path, buf);
    }
    return rc;
}

int lstat_hook(const char *path, struct stat *buf) {
    lstat_t raw = reinterpret_cast<lstat_t>(g_lstat_raw);
    if (raw == nullptr) {
        errno = ENOSYS;
        return -1;
    }
    int rc = raw(path, buf);
    if (rc == 0) {
        spoof_stat_size(path, buf);
    }
    return rc;
}

int fstatat_hook(int dirfd, const char *path, struct stat *buf, int flags) {
    fstatat_t raw = reinterpret_cast<fstatat_t>(g_fstatat_raw);
    if (raw == nullptr) {
        errno = ENOSYS;
        return -1;
    }
    int rc = raw(dirfd, path, buf, flags);
    if (rc == 0 && dirfd == AT_FDCWD) {
        spoof_stat_size(path, buf);
    }
    return rc;
}

int statx_hook(int dirfd, const char *path, int flags, unsigned mask, struct statx *buf) {
    statx_t raw = reinterpret_cast<statx_t>(g_statx_raw);
    if (raw == nullptr) {
        errno = ENOSYS;
        return -1;
    }
    int rc = raw(dirfd, path, flags, mask, buf);
    if (rc == 0 && dirfd == AT_FDCWD && buf != nullptr && !fpa_bypass::target_path().empty() && fpa_bypass::is_self_apk(path)) {
        struct statx src{};
        if (raw(AT_FDCWD, fpa_bypass::target_path().c_str(), flags, STATX_SIZE, &src) == 0
            && (src.stx_mask & STATX_SIZE) != 0
            && (buf->stx_mask & STATX_SIZE) != 0
            && buf->stx_size != src.stx_size) {
            buf->stx_size = src.stx_size;
            int hit = g_stat_hit.fetch_add(1);
            if (hit < 6) {
                logp("statx size 已伪装 #%d -> %llu", hit + 1,
                     static_cast<unsigned long long>(src.stx_size));
            }
        }
    }
    return rc;
}

void hook_one(const char *name, dobby_dummy_func_t replacement, dobby_dummy_func_t *raw) {
    void *addr = dlsym(RTLD_DEFAULT, name);
    if (addr == nullptr) {
        logp("%s 符号不存在，跳过", name);
        return;
    }
    dobby_dummy_func_t backup = nullptr;
    if (DobbyHook(addr, replacement, &backup) == 0 && backup != nullptr) {
        *raw = backup;
        logp("%s hook 成功", name);
    } else {
        logp("%s hook 失败", name);
    }
}

}  // namespace np_redirect

extern "C" __attribute__((used, visibility("default"))) jboolean
do_io_redirect_np(JNIEnv *env, jclass, jstring source_, jstring target_) {
    using namespace np_redirect;
    if (source_ == nullptr || target_ == nullptr) {
        return JNI_FALSE;
    }
    const char *self = env->GetStringUTFChars(source_, nullptr);
    const char *target = env->GetStringUTFChars(target_, nullptr);
    if (self == nullptr || target == nullptr) {
        if (self != nullptr) env->ReleaseStringUTFChars(source_, self);
        if (target != nullptr) env->ReleaseStringUTFChars(target_, target);
        return JNI_FALSE;
    }

    std::lock_guard<std::recursive_mutex> guard(g_lock);
    fpa_bypass::set_paths(self, target);

    env->ReleaseStringUTFChars(source_, self);
    env->ReleaseStringUTFChars(target_, target);

    if (g_installed) {
        // 重复调用直接返回上次的安装结果；原实现会在安装失败后仍误报成功。
        return g_install_ok ? JNI_TRUE : JNI_FALSE;
    }

    hook_one("openat", reinterpret_cast<dobby_dummy_func_t>(openat_hook), &g_openat_raw);
    hook_one("open", reinterpret_cast<dobby_dummy_func_t>(open_hook), &g_open_raw);
    hook_one("fopen", reinterpret_cast<dobby_dummy_func_t>(fopen_hook), &g_fopen_raw);
    hook_one("stat", reinterpret_cast<dobby_dummy_func_t>(stat_hook), &g_stat_raw);
    hook_one("lstat", reinterpret_cast<dobby_dummy_func_t>(lstat_hook), &g_lstat_raw);
    hook_one("fstatat", reinterpret_cast<dobby_dummy_func_t>(fstatat_hook), &g_fstatat_raw);
    hook_one("statx", reinterpret_cast<dobby_dummy_func_t>(statx_hook), &g_statx_raw);
    hook_one("dl_iterate_phdr", reinterpret_cast<dobby_dummy_func_t>(dl_iterate_phdr_hook), &g_dl_iterate_raw);

    bool ok = g_openat_raw != nullptr || g_open_raw != nullptr || g_fopen_raw != nullptr;
    g_installed = true;
    g_install_ok = ok;
    logp("np redirect 安装完成 ok=%d (openat=%p open=%p fopen=%p)", ok ? 1 : 0,
         g_openat_raw, g_open_raw, g_fopen_raw);
    return ok ? JNI_TRUE : JNI_FALSE;
}
