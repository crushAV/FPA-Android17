#include "sign_bypass.h"
#include <atomic>

#include <android/log.h>
#include <asm-generic/fcntl.h>
#include <cerrno>
#include <cstdlib>
#include <cstring>
#include <fcntl.h>
#include <limits.h>
#include <linux/filter.h>
#include <linux/seccomp.h>
#include <pthread.h>
#include <string>
#include <sys/ioctl.h>
#include <sys/prctl.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/uio.h>
#include <unistd.h>

#include "dobby.h"
#include "native_diag.h"

const char *source;
const char *target;
static int seccomp_fd = 0;

#define SECMAGIC 0xABCDEF00
#undef SECCOMP_IOCTL_NOTIF_RECV
#define SECCOMP_IOCTL_NOTIF_RECV 0xc0502100
#undef SECCOMP_IOCTL_NOTIF_SEND
#define SECCOMP_IOCTL_NOTIF_SEND 0xc0182101
#ifndef __NR_openat2
#define __NR_openat2 437
#endif
#ifndef __NR_process_vm_readv
#define __NR_process_vm_readv 270
#endif
#ifndef __NR_process_vm_writev
#define __NR_process_vm_writev 271
#endif

// XPatch Level2 / FPA Level2 的 dobby 档：直接复用 np_io_redirect 的完整实现
// （openat/open/fopen/openat2 + stat 系列大小伪装 + /proc/maps 过滤 + dl_iterate 过滤），
// 比早期只 hook __openat 的版本覆盖面更大，并与上游 xpatch-manager 的 io_redirect 对齐。
__attribute__((visibility("hidden")))
jboolean do_io_redirect_dobby(JNIEnv *env, jclass clazz, jstring source_, jstring target_) {
    return do_io_redirect_np(env, clazz, source_, target_);
}

// XPatch mix 档：与上游最新一致，dobby 完整重定向与 GOT/PLT 兜底同时尝试，任一成功即可。
__attribute__((visibility("hidden")))
jboolean do_io_redirect_xp_mix(JNIEnv *env, jclass clazz, jstring source_, jstring target_) {
    jboolean dobby_ok = do_io_redirect_dobby(env, clazz, source_, target_);
    jboolean plt_ok = fpa_enable_io_redirect_plt(env, clazz, source_, target_);
    return (dobby_ok == JNI_TRUE || plt_ok == JNI_TRUE) ? JNI_TRUE : JNI_FALSE;
}



__attribute__((visibility("hidden")))
void io_redirect_register(){
    struct sock_filter filter[] = {
            BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr)),
            BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, __NR_openat, 2, 0),
            BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr)),
            BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, __NR_openat2, 0, 2),
            BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, args[4])),
            BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, SECMAGIC, 0, 1),
            BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW),
            BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_USER_NOTIF)
    };
    struct sock_fprog prog = {
            .len = (unsigned short)(sizeof(filter)/sizeof(filter[0])),
            .filter = filter,
    };
    prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0);

    seccomp_fd = syscall(__NR_seccomp, SECCOMP_SET_MODE_FILTER, SECCOMP_FILTER_FLAG_NEW_LISTENER, &prog);
}
__attribute__((visibility("hidden")))
static ssize_t process_read(pid_t pid, void *local, const void *remote, size_t size) {
    struct iovec local_iov = {
            .iov_base = local,
            .iov_len = size,
    };
    struct iovec remote_iov = {
            .iov_base = const_cast<void *>(remote),
            .iov_len = size,
    };
    return syscall(__NR_process_vm_readv, pid, &local_iov, 1, &remote_iov, 1, 0);
}

__attribute__((visibility("hidden")))
static ssize_t process_write(pid_t pid, void *remote, const void *local, size_t size) {
    struct iovec local_iov = {
            .iov_base = const_cast<void *>(local),
            .iov_len = size,
    };
    struct iovec remote_iov = {
            .iov_base = remote,
            .iov_len = size,
    };
    return syscall(__NR_process_vm_writev, pid, &local_iov, 1, &remote_iov, 1, 0);
}

__attribute__((visibility("hidden")))
static bool read_remote_path(struct seccomp_notif *req, char path[PATH_MAX]) {
    uintptr_t remote_addr = static_cast<uintptr_t>(req->data.args[1]);
    if (remote_addr == 0) {
        return false;
    }
    long page_size = sysconf(_SC_PAGESIZE);
    size_t page = page_size > 0 ? static_cast<size_t>(page_size) : 4096;
    size_t filled = 0;
    while (filled < PATH_MAX - 1) {
        size_t remaining = PATH_MAX - 1 - filled;
        size_t to_page = page - ((remote_addr + filled) % page);
        size_t chunk = remaining < to_page ? remaining : to_page;
        ssize_t size = process_read(static_cast<pid_t>(req->pid), path + filled,
                                    reinterpret_cast<const void *>(remote_addr + filled), chunk);
        if (size <= 0) {
            path[filled] = '\0';
            return false;
        }
        if (memchr(path + filled, '\0', static_cast<size_t>(size)) != nullptr) {
            path[PATH_MAX - 1] = '\0';
            return true;
        }
        filled += static_cast<size_t>(size);
        if (static_cast<size_t>(size) < chunk) {
            path[filled] = '\0';
            return false;
        }
    }
    path[PATH_MAX - 1] = '\0';
    return false;
}

__attribute__((visibility("hidden")))
static bool write_remote_path(struct seccomp_notif *req) {
    auto remote_path = reinterpret_cast<void *>(req->data.args[1]);
    if (remote_path == nullptr) {
        return false;
    }
    size_t size = strlen(target) + 1;
    return process_write(static_cast<pid_t>(req->pid), remote_path, target, size)
           == static_cast<ssize_t>(size);
}

#ifndef AT_FDCWD
#define AT_FDCWD -100
#endif

__attribute__((visibility("hidden")))
static bool fpa_is_same_source_inode(const char *path) {
    if (source == nullptr || path == nullptr || path[0] == '\0') {
        return false;
    }
    struct stat path_stat = {};
    struct stat source_stat = {};
    if (stat(path, &path_stat) != 0 || stat(source, &source_stat) != 0) {
        return false;
    }
    return path_stat.st_dev == source_stat.st_dev && path_stat.st_ino == source_stat.st_ino;
}

__attribute__((visibility("hidden")))
static bool fpa_build_remote_stat_path(const seccomp_notif *req, const char *path,
                                       char resolved[PATH_MAX]) {
    if (path == nullptr || path[0] == '\0') {
        return false;
    }
    if (path[0] == '/') {
        size_t len = strlen(path);
        if (len >= PATH_MAX) {
            return false;
        }
        memcpy(resolved, path, len + 1);
        return true;
    }
    int dirfd = static_cast<int>(req->data.args[0]);
    int written;
    if (dirfd == AT_FDCWD) {
        written = snprintf(resolved, PATH_MAX, "/proc/%u/cwd/%s",
                           static_cast<unsigned int>(req->pid), path);
    } else if (dirfd >= 0) {
        written = snprintf(resolved, PATH_MAX, "/proc/%u/fd/%d/%s",
                           static_cast<unsigned int>(req->pid), dirfd, path);
    } else {
        return false;
    }
    return written > 0 && written < PATH_MAX;
}

__attribute__((visibility("hidden")))
static bool fpa_path_matches_source(const seccomp_notif *req, const char *path,
                                    bool *inode_hit) {
    if (inode_hit != nullptr) {
        *inode_hit = false;
    }
    if (source == nullptr || path == nullptr) {
        return false;
    }
    if (strcmp(path, source) == 0) {
        return true;
    }
    char stat_path[PATH_MAX] = {};
    if (fpa_build_remote_stat_path(req, path, stat_path)
        && fpa_is_same_source_inode(stat_path)) {
        if (inode_hit != nullptr) {
            *inode_hit = true;
        }
        return true;
    }
    return false;
}

__attribute__((visibility("hidden")))
static void seccomp_notify_handler(){
    struct seccomp_notif *req;
    struct seccomp_notif_resp *resp;
    struct seccomp_notif_sizes sizes;

    if (syscall(SYS_seccomp, SECCOMP_GET_NOTIF_SIZES, 0, &sizes) < 0) {
        __android_log_print(ANDROID_LOG_ERROR, "FunNative", "syscall SYS_seccomp SECCOMP_GET_NOTIF_SIZES %s", strerror(errno));
        if (errno == EPERM){
            pthread_exit(nullptr);
        } else if (errno == EINVAL){
            pthread_exit(nullptr);
        }
        return;
    }

    req = static_cast<seccomp_notif *>(malloc(sizes.seccomp_notif));
    resp = static_cast<seccomp_notif_resp *>(malloc(sizes.seccomp_notif_resp));
    if (req == nullptr || resp == nullptr) {
        free(resp);
        free(req);
        return;
    }

    memset(req, 0, sizes.seccomp_notif);
    memset(resp, 0, sizes.seccomp_notif_resp);
    if (ioctl(seccomp_fd, SECCOMP_IOCTL_NOTIF_RECV, req) < 0) {
        // 信号打断（EINTR）或目标退出（ENOENT）都会走到这里；
        // 不释放就直接 return 会在每次失败时泄漏一块请求/响应缓冲。
        free(resp);
        free(req);
        return;
    }


    if (req->data.nr == __NR_openat) {
        char real_path[PATH_MAX] = {};
        if (read_remote_path(req, real_path)) {
            fpa_svc_detector_on_syscall(req->data.instruction_pointer,
                                        static_cast<long>(req->data.nr),
                                        real_path, source, target);
            bool inode_hit = false;
            if (fpa_path_matches_source(req, real_path, &inode_hit)) {
                if (strlen(real_path) < strlen(target)) {
                    static std::atomic<int> fpa_seccomp_short_hits{0};
                    if (fpa_seccomp_short_hits.fetch_add(1) < 4) {
                        char detail[320];
                        snprintf(detail, sizeof(detail),
                                 "engine=fpa type=seccomp inode=%d reason=path_buffer_too_small path=%s",
                                 inode_hit ? 1 : 0, real_path);
                        fpa_diag_log("bypass", "redirect_skipped", "degraded", detail);
                    }
                } else {
                    bool wrote = write_remote_path(req);
                    static std::atomic<int> fpa_seccomp_hits{0};
                    int hit = fpa_seccomp_hits.fetch_add(1);
                    if (hit < 4) {
                        char detail[320];
                        snprintf(detail, sizeof(detail),
                                 "engine=fpa type=seccomp wrote=%d inode=%d path=%s",
                                 wrote ? 1 : 0, inode_hit ? 1 : 0, real_path);
                        fpa_diag_log("bypass", "redirect_hit", wrote ? "ok" : "failed", detail);
                    }
                    if (!wrote) {
                        resp->id = req->id;
                        resp->error = -EFAULT;
                        resp->val = 0;
                        resp->flags = 0;
                        ioctl(seccomp_fd, SECCOMP_IOCTL_NOTIF_SEND, resp);
                        free(resp);
                        free(req);
                        return;
                    }
                }
            }
        }
    } else if (req->data.nr == __NR_openat2) {
        // openat2 参数布局：args[1]=pathname，args[2]=open_how；改写 pathname 即可。
        char real_path[PATH_MAX] = {};
        if (read_remote_path(req, real_path)) {
            fpa_svc_detector_on_syscall(req->data.instruction_pointer,
                                        static_cast<long>(req->data.nr),
                                        real_path, source, target);
            bool inode_hit = false;
            if (fpa_path_matches_source(req, real_path, &inode_hit)) {
                if (strlen(real_path) < strlen(target)) {
                    static std::atomic<int> fpa_seccomp_openat2_short_hits{0};
                    if (fpa_seccomp_openat2_short_hits.fetch_add(1) < 4) {
                        char detail[320];
                        snprintf(detail, sizeof(detail),
                                 "engine=fpa type=seccomp method=openat2 inode=%d reason=path_buffer_too_small path=%s",
                                 inode_hit ? 1 : 0, real_path);
                        fpa_diag_log("bypass", "redirect_skipped", "degraded", detail);
                    }
                } else {
                    bool wrote = write_remote_path(req);
                    static std::atomic<int> fpa_seccomp_openat2_hits{0};
                    int hit = fpa_seccomp_openat2_hits.fetch_add(1);
                    if (hit < 4) {
                        char detail[320];
                        snprintf(detail, sizeof(detail),
                                 "engine=fpa type=seccomp method=openat2 wrote=%d inode=%d path=%s",
                                 wrote ? 1 : 0, inode_hit ? 1 : 0, real_path);
                        fpa_diag_log("bypass", "redirect_hit", wrote ? "ok" : "failed", detail);
                    }
                    if (!wrote) {
                        resp->id = req->id;
                        resp->error = -EFAULT;
                        resp->val = 0;
                        resp->flags = 0;
                        ioctl(seccomp_fd, SECCOMP_IOCTL_NOTIF_SEND, resp);
                        free(resp);
                        free(req);
                        return;
                    }
                }
            }
        }
    }

    resp->id = req->id;
    resp->error = 0;
    resp->flags = SECCOMP_USER_NOTIF_FLAG_CONTINUE;

    ioctl(seccomp_fd, SECCOMP_IOCTL_NOTIF_SEND, resp);

    free(resp);
    free(req);
}
__attribute__((visibility("hidden")))
[[noreturn]] void *seccomp_notify_handler_thread(void *args) {
    while (true){
        seccomp_notify_handler();
    }
}

__attribute__((visibility("hidden")))
bool containsPrivilegedProcess() {
    int fd = open("/proc/self/cmdline", O_RDONLY);
    if (fd < 0) {
        return false;
    }
    char buffer[4096];
    ssize_t bytesRead = read(fd, buffer, sizeof(buffer) - 1);
    close(fd);

    if (bytesRead <= 0) {
        return false;
    }

    buffer[bytesRead] = '\0';
    for (ssize_t i = 0; i < bytesRead; ++i) {
        if (buffer[i] == '\0') {
            buffer[i] = ' ';
        }
    }
    if (strstr(buffer, "privileged_process") != nullptr) {
        return true;
    }
    return false;
}


__attribute__((visibility("hidden")))
jboolean do_io_redirect(JNIEnv *env, jclass clazz, jstring source_, jstring target_) {
    if (source_ == nullptr || target_ == nullptr) {
        __android_log_print(ANDROID_LOG_ERROR, "FPANative", "redirect path is null");
        return false;
    }
    if (seccomp_fd > 0) {
        // 已经安装过 seccomp 过滤器，避免重复注册和创建多个监听线程
        return true;
    }
    const char *srcChars = env->GetStringUTFChars(source_, nullptr);
    const char *dstChars = env->GetStringUTFChars(target_, nullptr);
    if (srcChars == nullptr || dstChars == nullptr) {
        if (srcChars != nullptr) env->ReleaseStringUTFChars(source_, srcChars);
        if (dstChars != nullptr) env->ReleaseStringUTFChars(target_, dstChars);
        return false;
    }
    char *srcCopy = strdup(srcChars);
    char *dstCopy = strdup(dstChars);
    env->ReleaseStringUTFChars(source_, srcChars);
    env->ReleaseStringUTFChars(target_, dstChars);
    if (srcCopy == nullptr || dstCopy == nullptr) {
        free(srcCopy);
        free(dstCopy);
        return false;
    }

    if (strlen(srcCopy) < strlen(dstCopy)){
        __android_log_print(ANDROID_LOG_ERROR, "FPANative", "source must be longer than target");
        free(srcCopy);
        free(dstCopy);
        return false;
    }

    if (containsPrivilegedProcess()){
        __android_log_print(ANDROID_LOG_ERROR, "FPANative", "chrome privileged_process will disable some syscall, skip set hook");
        free(srcCopy);
        free(dstCopy);
        return false;
    }

    source = srcCopy;
    target = dstCopy;
    io_redirect_register();
    fpa_diag_log("bypass", "seccomp_install", seccomp_fd > 0 ? "ok" : "failed",
                 seccomp_fd > 0 ? "engine=fpa type=seccomp" : "engine=fpa type=seccomp seccomp_fd_error");
    if (seccomp_fd <= 0){
        __android_log_print(ANDROID_LOG_ERROR, "FPANative", "seccomp_fd error");
        free(srcCopy);
        free(dstCopy);
        source = nullptr;
        target = nullptr;
        return false;
    }
    pthread_t thread;
    int create_err = pthread_create(&thread, NULL, seccomp_notify_handler_thread, NULL);
    if (create_err != 0) {
        __android_log_print(ANDROID_LOG_ERROR, "FPANative",
                            "failed to create seccomp monitor thread: %s", strerror(create_err));
        // The filter is already installed; closing the listener makes matching syscalls fail
        // with ENOSYS instead of blocking forever waiting for a nonexistent handler.
        close(seccomp_fd);
        seccomp_fd = -1;
        free(srcCopy);
        free(dstCopy);
        source = nullptr;
        target = nullptr;
        char detail[96];
        snprintf(detail, sizeof(detail),
                 "engine=fpa type=seccomp pthread_create_errno=%d", create_err);
        fpa_diag_log("bypass", "seccomp_listener", "failed", detail);
        return false;
    }
    pthread_detach(thread);
    pthread_setname_np(thread, "binder:sec_mon");
    return true;
}
