#include "native_diag.h"

#include <android/log.h>
#include <errno.h>
#include <fcntl.h>
#include <link.h>
#include <linux/filter.h>
#include <linux/seccomp.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/prctl.h>
#include <sys/syscall.h>
#include <sys/uio.h>
#include <unistd.h>

#ifndef __NR_openat2
#define __NR_openat2 437
#endif
#ifndef __NR_process_vm_readv
#define __NR_process_vm_readv 270
#endif
#ifndef SECCOMP_IOCTL_NOTIF_RECV
#define SECCOMP_IOCTL_NOTIF_RECV 0xc0502100
#endif
#ifndef SECCOMP_IOCTL_NOTIF_SEND
#define SECCOMP_IOCTL_NOTIF_SEND 0xc0182101
#endif

static uintptr_t g_libc_start = 0;
static uintptr_t g_libc_end = 0;
static atomic_bool g_initialized = false;
static atomic_bool g_observer_installed = false;
static atomic_int g_raw_svc_events = 0;
static int g_observer_fd = -1;
static char g_source_path[1024];
static char g_target_path[1024];

static int find_libc_cb(struct dl_phdr_info *info, size_t, void *) {
    const char *name = info->dlpi_name == nullptr ? "" : info->dlpi_name;
    if (strstr(name, "/libc.so") == nullptr && strstr(name, "libc.so") == nullptr) {
        return 0;
    }
    uintptr_t base = static_cast<uintptr_t>(info->dlpi_addr);
    uintptr_t end = base;
    for (int i = 0; i < info->dlpi_phnum; i++) {
        const ElfW(Phdr) &ph = info->dlpi_phdr[i];
        if (ph.p_type != PT_LOAD) continue;
        uintptr_t seg_end = base + static_cast<uintptr_t>(ph.p_vaddr + ph.p_memsz);
        if (seg_end > end) end = seg_end;
    }
    g_libc_start = base;
    g_libc_end = end;
    return 1;
}

void fpa_svc_detector_init() {
    if (atomic_exchange(&g_initialized, true)) {
        return;
    }
    dl_iterate_phdr(find_libc_cb, nullptr);
    char detail[256];
    snprintf(detail, sizeof(detail), "libcExecRange=0x%lx-0x%lx",
             static_cast<unsigned long>(g_libc_start), static_cast<unsigned long>(g_libc_end));
    fpa_diag_log("bypass", "svc_detector_ready", "ok", detail);
}

static bool ip_inside_libc(uintptr_t ip) {
    if (g_libc_start == 0 || g_libc_end == 0 || ip == 0) {
        return false;
    }
    return ip >= g_libc_start && ip < g_libc_end;
}

/**
 * 在已有 seccomp USER_NOTIF 处理器中调用：如果访问 source/target APK 的 syscall
 * 指令指针不在 libc 的映射范围内，说明调用方用原始 svc #0 绕过了 libc/PLT hook。
 * 仅做非阻塞观测，不改变原重定向逻辑，也不与现有 seccomp 过滤器冲突。
 */
void fpa_svc_detector_on_syscall(uintptr_t instruction_pointer, long nr,
                                 const char *path, const char *source,
                                 const char *target) {
    if (path == nullptr || source == nullptr) {
        return;
    }
    bool hits_apk = (strcmp(path, source) == 0) || (target != nullptr && strcmp(path, target) == 0);
    if (!hits_apk) {
        return;
    }
    if (ip_inside_libc(instruction_pointer)) {
        return;
    }
    int count = atomic_fetch_add(&g_raw_svc_events, 1);
    if (count >= 8) {
        return;
    }
    char detail[320];
    snprintf(detail, sizeof(detail),
             "nr=%ld ip=0x%lx outsideLibc=true path=%s hint=raw_svc_bypass_plt consider_seccomp_or_gotbinder",
             nr, static_cast<unsigned long>(instruction_pointer), path);
    fpa_diag_log("bypass", "raw_svc_observed", "warning", detail);
}

static ssize_t svc_process_read(pid_t pid, void *local, void *remote, size_t size) {
    struct iovec local_iov = {.iov_base = local, .iov_len = size};
    struct iovec remote_iov = {.iov_base = remote, .iov_len = size};
    return syscall(__NR_process_vm_readv, pid, &local_iov, 1, &remote_iov, 1, 0);
}

static void *svc_observer_thread(void *) {
    struct seccomp_notif_sizes sizes{};
    if (syscall(SYS_seccomp, SECCOMP_GET_NOTIF_SIZES, 0, &sizes) < 0) {
        fpa_diag_log("bypass", "svc_observer", "failed", "SECCOMP_GET_NOTIF_SIZES failed");
        return nullptr;
    }
    auto *req = static_cast<seccomp_notif *>(malloc(sizes.seccomp_notif));
    auto *resp = static_cast<seccomp_notif_resp *>(malloc(sizes.seccomp_notif_resp));
    if (req == nullptr || resp == nullptr) {
        free(req);
        free(resp);
        return nullptr;
    }
    for (;;) {
        memset(req, 0, sizes.seccomp_notif);
        if (ioctl(g_observer_fd, SECCOMP_IOCTL_NOTIF_RECV, req) < 0) {
            if (errno == EINTR) continue;
            break;
        }
        if (req->data.nr == __NR_openat) {
            char path[1024] = {};
            auto remote_path = reinterpret_cast<void *>(req->data.args[1]);
            if (remote_path != nullptr) {
                ssize_t n = svc_process_read(static_cast<pid_t>(req->pid), path, remote_path,
                                             sizeof(path) - 1);
                if (n > 0) {
                    path[sizeof(path) - 1] = '\0';
                    fpa_svc_detector_on_syscall(req->data.instruction_pointer,
                                                static_cast<long>(req->data.nr),
                                                path, g_source_path, g_target_path);
                }
            }
        }
        memset(resp, 0, sizes.seccomp_notif_resp);
        resp->id = req->id;
        resp->error = 0;
        resp->flags = SECCOMP_USER_NOTIF_FLAG_CONTINUE;
        ioctl(g_observer_fd, SECCOMP_IOCTL_NOTIF_SEND, resp);
    }
    free(req);
    free(resp);
    return nullptr;
}

/**
 * XPatch PLT 档没有 seccomp 过滤器：安装一层只读观察过滤器（全部 CONTINUE，不硬拦），
 * 捕获不经 libc 的 raw svc 访问 base.apk 并记录诊断日志。
 */
jboolean fpa_svc_observer_install(JNIEnv *env, jclass, jstring source, jstring target) {
    if (atomic_load(&g_observer_installed)) {
        return JNI_TRUE;
    }
    if (source == nullptr) {
        return JNI_FALSE;
    }
    const char *s = env->GetStringUTFChars(source, nullptr);
    const char *t = target == nullptr ? nullptr : env->GetStringUTFChars(target, nullptr);
    if (s == nullptr) {
        return JNI_FALSE;
    }
    snprintf(g_source_path, sizeof(g_source_path), "%s", s);
    snprintf(g_target_path, sizeof(g_target_path), "%s", t == nullptr ? "" : t);
    env->ReleaseStringUTFChars(source, s);
    if (t != nullptr) env->ReleaseStringUTFChars(target, t);

    struct sock_filter filter[] = {
            BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr)),
            BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, __NR_openat, 0, 1),
            BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_USER_NOTIF),
            BPF_STMT(BPF_LD | BPF_W | BPF_ABS, offsetof(struct seccomp_data, nr)),
            BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, __NR_openat2, 0, 1),
            BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_USER_NOTIF),
            BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW),
    };
    struct sock_fprog prog = {
            .len = static_cast<unsigned short>(sizeof(filter) / sizeof(filter[0])),
            .filter = filter,
    };
    prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0);
    int fd = static_cast<int>(syscall(__NR_seccomp, SECCOMP_SET_MODE_FILTER,
                                      SECCOMP_FILTER_FLAG_NEW_LISTENER, &prog));
    if (fd <= 0) {
        char detail[64];
        snprintf(detail, sizeof(detail), "errno=%d", errno);
        fpa_diag_log("bypass", "svc_observer", "failed", detail);
        return JNI_FALSE;
    }
    g_observer_fd = fd;
    atomic_store(&g_observer_installed, true);
    pthread_t thread;
    if (pthread_create(&thread, nullptr, svc_observer_thread, nullptr) == 0) {
        pthread_detach(thread);
        pthread_setname_np(thread, "binder:svc_obs");
        fpa_diag_log("bypass", "svc_observer", "ok", "mode=non_blocking_continue");
        return JNI_TRUE;
    }
    fpa_diag_log("bypass", "svc_observer", "failed", "pthread_create_failed");
    return JNI_FALSE;
}
