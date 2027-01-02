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
#include <sys/mman.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/sysmacros.h>
#include <unistd.h>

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
using openat2_t = int (*)(int, const char *, void *, size_t);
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
dobby_dummy_func_t g_openat2_raw = nullptr;
dobby_dummy_func_t g_open_raw = nullptr;
dobby_dummy_func_t g_fopen_raw = nullptr;
dobby_dummy_func_t g_stat_raw = nullptr;
dobby_dummy_func_t g_lstat_raw = nullptr;
dobby_dummy_func_t g_fstatat_raw = nullptr;
dobby_dummy_func_t g_statx_raw = nullptr;
dobby_dummy_func_t g_dl_iterate_raw = nullptr;
std::atomic<int> g_stat_hit{0};
int g_maps_hit = 0;

int openat_hook(int dirfd, const char *path, int flags, ...);
bool is_injected_module(const char *name);

/**
 * 判断 path 是否指向 /proc 下的 maps / smaps。
 *
 * 安全 SDK 通过读 /proc/self/maps 找注入库（libfpacore/libpine 等），
 * 光过滤 dl_iterate_phdr 不够，还要在这里返回一份剔除了注入条目的内存文件。
 */
bool is_proc_maps(const char *path) {
    if (path == nullptr || strncmp(path, "/proc/", 6) != 0) {
        return false;
    }
    size_t len = strlen(path);
    if (len >= 5 && strcmp(path + len - 5, "/maps") == 0) {
        return true;
    }
    return len >= 6 && strcmp(path + len - 6, "/smaps") == 0;
}

bool hidden_line(const std::string &line) {
    if (is_injected_module(line.c_str())) {
        return true;
    }
    if (line.find("/xp/") != std::string::npos) {
        return true;
    }
    return line.find("libnpth") != std::string::npos;
}

/** 用 memfd 生成一份过滤后的 maps 内容，失败返回 -1。 */
int build_filtered_maps() {
    open_t raw = reinterpret_cast<open_t>(g_open_raw);
    if (raw == nullptr) {
        return -1;
    }
    int source = raw("/proc/self/maps", O_RDONLY | O_CLOEXEC, 0);
    if (source < 0) {
        return -1;
    }
    std::string content;
    char buffer[8192];
    ssize_t got;
    while ((got = ::read(source, buffer, sizeof(buffer))) > 0) {
        content.append(buffer, static_cast<size_t>(got));
    }
    ::close(source);
    std::string filtered;
    filtered.reserve(content.size());
    size_t start = 0;
    while (start < content.size()) {
        size_t end = content.find('\n', start);
        if (end == std::string::npos) {
            end = content.size();
        }
        std::string line = content.substr(start, end - start);
        if (!hidden_line(line)) {
            filtered.append(line);
            filtered.push_back('\n');
        }
        start = end + 1;
    }
    int fd = static_cast<int>(syscall(SYS_memfd_create, "maps", 1U));
    if (fd < 0) {
        return -1;
    }
    size_t written = 0;
    while (written < filtered.size()) {
        ssize_t chunk = ::write(fd, filtered.data() + written, filtered.size() - written);
        if (chunk <= 0) {
            ::close(fd);
            return -1;
        }
        written += static_cast<size_t>(chunk);
    }
    lseek(fd, 0, SEEK_SET);
    if (g_maps_hit < 6) {
        g_maps_hit++;
        logp("maps 已过滤 #%d（隐藏 %zu 字节）", g_maps_hit, content.size() - filtered.size());
    }
    return fd;
}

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
    if (is_proc_maps(path)) {
        int maps_fd = build_filtered_maps();
        if (maps_fd >= 0) {
            return maps_fd;
        }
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
    if (is_proc_maps(path)) {
        int maps_fd = build_filtered_maps();
        if (maps_fd >= 0) {
            return maps_fd;
        }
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
    if (is_proc_maps(path)) {
        int maps_fd = build_filtered_maps();
        if (maps_fd >= 0) {
            FILE *file = fdopen(maps_fd, "r");
            if (file != nullptr) {
                return file;
            }
            ::close(maps_fd);
        }
    }
    fpa_bypass::note_probe("fopen", path, __builtin_return_address(0));
    return raw(fpa_bypass::redirect(path), mode);
}

int openat2_hook(int dirfd, const char *path, void *how, size_t size) {
    openat2_t raw = reinterpret_cast<openat2_t>(g_openat2_raw);
    if (raw == nullptr) {
        errno = ENOSYS;
        return -1;
    }
    const char *next = fpa_bypass::redirect(path);
    if (next != path) {
        // 用 AT_FDCWD + 原包路径，避免 RESOLVE_BENEATH / RESOLVE_IN_ROOT 约束导致 EXDEV
        return raw(AT_FDCWD, next, how, size);
    }
    return raw(dirfd, path, how, size);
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

static jboolean install_np_redirect(JNIEnv *env, jstring source_, jstring target_, bool minimal) {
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

    // NPatch High/Extreme 的完整路径；minimal 对齐 NPatch enableOpenatHookMinimal：
    // 只挂 open/openat/fopen，尽量少干扰加固壳自身对 stat/maps 的读取。
    hook_one("openat", reinterpret_cast<dobby_dummy_func_t>(openat_hook), &g_openat_raw);
    hook_one("open", reinterpret_cast<dobby_dummy_func_t>(open_hook), &g_open_raw);
    hook_one("fopen", reinterpret_cast<dobby_dummy_func_t>(fopen_hook), &g_fopen_raw);
    if (!minimal) {
        hook_one("stat", reinterpret_cast<dobby_dummy_func_t>(stat_hook), &g_stat_raw);
        hook_one("lstat", reinterpret_cast<dobby_dummy_func_t>(lstat_hook), &g_lstat_raw);
        hook_one("fstatat", reinterpret_cast<dobby_dummy_func_t>(fstatat_hook), &g_fstatat_raw);
        hook_one("statx", reinterpret_cast<dobby_dummy_func_t>(statx_hook), &g_statx_raw);
        hook_one("dl_iterate_phdr", reinterpret_cast<dobby_dummy_func_t>(dl_iterate_phdr_hook), &g_dl_iterate_raw);
        hook_one("openat2", reinterpret_cast<dobby_dummy_func_t>(openat2_hook), &g_openat2_raw);
    }

    bool ok = g_openat_raw != nullptr || g_open_raw != nullptr || g_fopen_raw != nullptr;
    g_installed = true;
    g_install_ok = ok;
    logp("np redirect 安装完成 minimal=%d ok=%d (openat=%p open=%p fopen=%p openat2=%p stat=%p)",
         minimal ? 1 : 0, ok ? 1 : 0, g_openat_raw, g_open_raw, g_fopen_raw, g_openat2_raw, g_stat_raw);
    return ok ? JNI_TRUE : JNI_FALSE;
}

extern "C" __attribute__((used, visibility("default"))) jboolean
do_io_redirect_np(JNIEnv *env, jclass, jstring source_, jstring target_) {
    return install_np_redirect(env, source_, target_, false);
}

extern "C" __attribute__((used, visibility("default"))) jboolean
do_io_redirect_np_minimal(JNIEnv *env, jclass, jstring source_, jstring target_) {
    return install_np_redirect(env, source_, target_, true);
}
