#include "sign_bypass.h"
#include "native_diag.h"

#include <android/log.h>
#include <asm-generic/fcntl.h>
#include <cerrno>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <ctime>
#include <time.h>
#include <dlfcn.h>
#include <fcntl.h>
#include <limits.h>
#include <linux/filter.h>
#include <linux/seccomp.h>
#include <linux/stat.h>
#include <pthread.h>
#include <signal.h>
#include <ucontext.h>
#include <map>
#include <string>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <sys/prctl.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/sysmacros.h>
#include <sys/uio.h>
#include <unistd.h>
#include <vector>

#include "dobby.h"

static const char *mix_source;
static const char *mix_target;
static int mix_seccomp_fd = 0;
static pid_t mix_listener_tid = 0;
static volatile int mix_shell_guard_enabled = 0;
static volatile int mix_self_kill_seen = 0;
static long long mix_crash_window_start_ms = 0;
// 壳在首轮自杀被拦截后会休眠约 11 秒再投递 SIGBUS，窗口必须覆盖这段延迟。
static constexpr long long MIX_CRASH_WINDOW_MS = 120000;
static constexpr int MIX_FAULT_MAX_COUNT = 96;
static const int mix_fault_signals[] = {SIGSEGV, SIGBUS, SIGILL, SIGFPE};
static constexpr int MIX_FAULT_SIGNAL_COUNT = 4;
static struct sigaction mix_old_fault_actions[MIX_FAULT_SIGNAL_COUNT] = {};
static bool mix_old_fault_valid[MIX_FAULT_SIGNAL_COUNT] = {};
static int mix_proc_fd_apk_fd = -1;
static void *mix_target_mmap_addr = MAP_FAILED;
static size_t mix_target_mmap_size = 0;
static std::string mix_baseline_seccomp_line = "Seccomp:\t0";
static std::string mix_baseline_seccomp_filters_line = "Seccomp_filters:\t0";
static std::string mix_baseline_sigcgt_line;
static std::string mix_baseline_sigign_line;
static std::string mix_baseline_sigblk_line;
static std::string mix_baseline_nonewprivs_line = "NoNewPrivs:\t0";
static int mix_baseline_seccomp_value = 0;
static bool mix_seccomp_tsync = false;
static pthread_mutex_t mix_proc_read_lock = PTHREAD_MUTEX_INITIALIZER;
static std::map<std::string, size_t> mix_proc_read_offsets;
static std::map<std::string, std::string> mix_proc_read_fd_paths;
static std::map<std::string, int> mix_proc_read_fd_kinds;
static std::map<std::string, std::string> mix_proc_read_contents;
static std::map<std::string, bool> mix_proc_read_checked_fds;
static pthread_mutex_t mix_apk_fd_lock = PTHREAD_MUTEX_INITIALIZER;
static std::map<std::string, bool> mix_apk_fds;

#ifndef __NR_tgkill
#define __NR_tgkill 131
#endif
#ifndef __NR_tkill
#define __NR_tkill 130
#endif
#ifndef __NR_kill
#define __NR_kill 129
#endif
#ifndef __NR_rt_sigaction
#define __NR_rt_sigaction 134
#endif
#ifndef __NR_rt_sigqueueinfo
#define __NR_rt_sigqueueinfo 138
#endif
#ifndef __NR_rt_tgsigqueueinfo
#define __NR_rt_tgsigqueueinfo 240
#endif
#ifndef __NR_pidfd_send_signal
#define __NR_pidfd_send_signal 424
#endif
#ifndef __NR_getdents64
#define __NR_getdents64 61
#endif
#ifndef __NR_exit
#define __NR_exit 93
#endif
#ifndef __NR_exit_group
#define __NR_exit_group 94
#endif

#define SECMAGIC 0xABCDEF00
#undef SECCOMP_IOCTL_NOTIF_RECV
#define SECCOMP_IOCTL_NOTIF_RECV 0xc0502100
#undef SECCOMP_IOCTL_NOTIF_SEND
#define SECCOMP_IOCTL_NOTIF_SEND 0xc0182101
#ifndef __NR_openat2
#define __NR_openat2 437
#endif
#ifndef __NR_read
#define __NR_read 63
#endif
#ifndef __NR_pread64
#define __NR_pread64 67
#endif
#ifndef __NR_readv
#define __NR_readv 65
#endif
#ifndef __NR_preadv
#define __NR_preadv 69
#endif
#ifndef __NR_preadv2
#define __NR_preadv2 286
#endif
#ifndef __NR_close
#define __NR_close 57
#endif
#ifndef __NR_fstat
#define __NR_fstat 80
#endif
#ifndef __NR_fchmod
#define __NR_fchmod 52
#endif
#ifndef __NR_fchmodat
#define __NR_fchmodat 53
#endif
#ifndef __NR_faccessat
#define __NR_faccessat 48
#endif
#ifndef __NR_faccessat2
#define __NR_faccessat2 439
#endif
#ifndef __NR_process_vm_readv
#define __NR_process_vm_readv 270
#endif
#ifndef __NR_process_vm_writev
#define __NR_process_vm_writev 271
#endif
#ifndef __NR_newfstatat
#define __NR_newfstatat 79
#endif
#ifndef __NR_readlinkat
#define __NR_readlinkat 78
#endif
#ifndef __NR_statx
#define __NR_statx 291
#endif
#ifndef __NR_prctl
#define __NR_prctl 167
#endif
#ifndef PR_GET_SECCOMP
#define PR_GET_SECCOMP 21
#endif
#ifndef PR_GET_NO_NEW_PRIVS
#define PR_GET_NO_NEW_PRIVS 39
#endif

static constexpr mode_t MIX_STAT_PERMISSION_MASK = S_ISUID | S_ISGID | S_ISVTX
                                                   | S_IRWXU | S_IRWXG | S_IRWXO;

#ifndef SECCOMP_IOCTL_NOTIF_ADDFD
#define SECCOMP_IOCTL_NOTIF_ADDFD SECCOMP_IOW(3, struct seccomp_notif_addfd)
#endif
#ifndef SECCOMP_ADDFD_FLAG_SEND
#define SECCOMP_ADDFD_FLAG_SEND (1UL << 1)
#endif

static bool mix_build_local_readlink_path(struct seccomp_notif *req, const char *remote_path,
                                          std::string *local_path);
static ssize_t mix_process_read(pid_t pid, void *local, const void *remote, size_t size);
static void mix_send_syscall_result(struct seccomp_notif *req, int64_t value, int error);
static void mix_describe_signal_ip(unsigned long ip, char *out, size_t out_size);
static ssize_t mix_process_write(pid_t pid, void *remote, const void *local, size_t size);

static char mix_native_log_path[512] = {};
static pthread_mutex_t mix_native_log_lock = PTHREAD_MUTEX_INITIALIZER;

extern "C" void do_set_native_log_path(JNIEnv *env, jclass, jstring path_) {
    if (env == nullptr || path_ == nullptr) {
        return;
    }
    const char *path = env->GetStringUTFChars(path_, nullptr);
    if (path == nullptr) {
        return;
    }
    pthread_mutex_lock(&mix_native_log_lock);
    snprintf(mix_native_log_path, sizeof(mix_native_log_path), "%s", path);
    pthread_mutex_unlock(&mix_native_log_lock);
    env->ReleaseStringUTFChars(path_, path);
}

// 以原始系统调用写 FPA 日志文件，并给会被 seccomp 拦截的 syscall 带上 SECMAGIC，
// 避免监听线程或被拦截线程写日志时再次进入通知队列造成自锁。
__attribute__((visibility("hidden")))
static void mix_native_log_line(const char *tag, const char *message) {
    char path[512] = {};
    pthread_mutex_lock(&mix_native_log_lock);
    snprintf(path, sizeof(path), "%s", mix_native_log_path);
    pthread_mutex_unlock(&mix_native_log_lock);
    if (path[0] == '\0') {
        return;
    }
    // 监听线程自身也处于同一 seccomp 过滤器中，禁止调用可能触发 openat/read 的
    // libc 时间/本地化函数；只用纯算术格式化，时间戳用 epoch 秒+毫秒。
    struct timespec ts = {};
    clock_gettime(CLOCK_REALTIME, &ts);
    char line[1024] = {};
    int len = snprintf(line, sizeof(line),
                       "[signal-native %lld.%03ld] %s -> %s\n",
                       static_cast<long long>(ts.tv_sec), ts.tv_nsec / 1000000L,
                       tag, message);
    if (len <= 0) {
        return;
    }
    if (len >= static_cast<int>(sizeof(line))) {
        len = static_cast<int>(sizeof(line)) - 1;
    }
    int fd = static_cast<int>(syscall(__NR_openat, AT_FDCWD, path,
                                      O_WRONLY | O_CREAT | O_APPEND | O_CLOEXEC,
                                      0666, static_cast<long>(SECMAGIC)));
    if (fd < 0) {
        return;
    }
    long written = syscall(__NR_write, fd, line, static_cast<size_t>(len));
    (void) written;
    syscall(__NR_close, fd, static_cast<long>(SECMAGIC));
}

__attribute__((visibility("hidden")))
static void mix_raw_append_log(const char *line, size_t len) {
    if (mix_native_log_path[0] == '\0' || len == 0) {
        return;
    }
    int fd = static_cast<int>(syscall(__NR_openat, AT_FDCWD, mix_native_log_path,
                                      O_WRONLY | O_CREAT | O_APPEND | O_CLOEXEC,
                                      0666, static_cast<long>(SECMAGIC)));
    if (fd < 0) {
        return;
    }
    long written = syscall(__NR_write, fd, line, len);
    (void) written;
    syscall(__NR_close, fd, static_cast<long>(SECMAGIC));
}

// 壳检查追踪：记录 delegate 启动到 kill/SIGTRAP 窗口内的文件/状态访问路径。
// 只在 seccomp 监听线程写环形缓冲，SIGTRAP handler / SignalDiag 落盘后清空，便于定位壳判定来源。
#define MIX_TRACE_CAP 160
#define MIX_TRACE_TEXT 256
struct MixTraceEntry {
    char text[MIX_TRACE_TEXT];
};
static MixTraceEntry mix_trace_ring[MIX_TRACE_CAP];
static unsigned int mix_trace_total = 0;

__attribute__((visibility("hidden")))
static void mix_trace_record(uint32_t nr, pid_t tid, long fd_hint, const char *path,
                             const char *resolved) {
    unsigned int seq = __atomic_load_n(&mix_trace_total, __ATOMIC_RELAXED);
    MixTraceEntry &entry = mix_trace_ring[seq % MIX_TRACE_CAP];
    char tmp[MIX_TRACE_TEXT] = {};
    if (resolved != nullptr && resolved[0] != '\0'
        && (path == nullptr || strcmp(resolved, path) != 0)) {
        snprintf(tmp, sizeof(tmp), "tid=%d nr=%u fd=%ld path=%s resolved=%s",
                 static_cast<int>(tid), nr, fd_hint, path != nullptr ? path : "", resolved);
    } else {
        snprintf(tmp, sizeof(tmp), "tid=%d nr=%u fd=%ld path=%s",
                 static_cast<int>(tid), nr, fd_hint, path != nullptr ? path : "");
    }
    memcpy(entry.text, tmp, sizeof(entry.text));
    __atomic_store_n(&mix_trace_total, seq + 1u, __ATOMIC_RELEASE);
}

__attribute__((visibility("hidden")))
static bool mix_read_pidfd_target(int pidfd, long *out_pid) {
    if (pidfd < 0 || out_pid == nullptr) {
        return false;
    }
    char path[64] = {};
    snprintf(path, sizeof(path), "/proc/self/fdinfo/%d", pidfd);
    int fd = static_cast<int>(syscall(__NR_openat, AT_FDCWD, path,
                                      O_RDONLY | O_CLOEXEC, 0, static_cast<long>(SECMAGIC)));
    if (fd < 0) {
        return false;
    }
    char buffer[512] = {};
    long n = syscall(__NR_read, fd, buffer, sizeof(buffer) - 1, static_cast<long>(SECMAGIC));
    syscall(__NR_close, fd, static_cast<long>(SECMAGIC));
    if (n <= 0) {
        return false;
    }
    buffer[n] = '\0';
    const char *pid_line = strstr(buffer, "Pid:");
    if (pid_line == nullptr) {
        return false;
    }
    pid_line += 4;
    while (*pid_line == ' ' || *pid_line == '\t') {
        pid_line++;
    }
    char *end = nullptr;
    long pid = strtol(pid_line, &end, 10);
    if (end == pid_line || pid <= 0) {
        return false;
    }
    *out_pid = pid;
    return true;
}

__attribute__((visibility("hidden")))
static void mix_trace_flush(bool raw, const char *reason) {
    unsigned int total = __atomic_load_n(&mix_trace_total, __ATOMIC_ACQUIRE);
    if (total == 0) {
        return;
    }
    unsigned int start = total > MIX_TRACE_CAP ? total - MIX_TRACE_CAP : 0;
    for (unsigned int seq = start; seq < total; seq++) {
        MixTraceEntry &entry = mix_trace_ring[seq % MIX_TRACE_CAP];
        if (raw) {
            char line[384] = {};
            int len = snprintf(line, sizeof(line),
                               "[signal-native] TraceDiag -> reason=%s seq=%u %s\n",
                               reason, seq, entry.text);
            if (len > 0) {
                size_t out_len = len < static_cast<int>(sizeof(line))
                                 ? static_cast<size_t>(len) : sizeof(line) - 1;
                mix_raw_append_log(line, out_len);
            }
        } else {
            char detail[288] = {};
            snprintf(detail, sizeof(detail), "reason=%s seq=%u %s", reason, seq, entry.text);
            mix_native_log_line("TraceDiag", detail);
        }
    }
    __atomic_store_n(&mix_trace_total, 0u, __ATOMIC_RELEASE);
}

// 6.2.2 日志显示 abort hook 返回后壳工作线程又通过 rt_tgsigqueueinfo(SIGSEGV)
// 加真实缺页（linker64+0xf0ee4）自杀。这里在壳启动窗口内常驻接管
// SIGSEGV/SIGBUS/SIGILL/SIGFPE：记录完整寄存器/栈/指令并跳过同步故障指令，
// 同时暂时拦截壳对这几个信号的 rt_sigaction 改写，避免被重置为 SIG_DFL。
__attribute__((visibility("hidden")))
static long long mix_now_monotonic_ms() {
    struct timespec ts = {};
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) {
        return 0;
    }
    return static_cast<long long>(ts.tv_sec) * 1000LL
           + static_cast<long long>(ts.tv_nsec / 1000000L);
}

__attribute__((visibility("hidden")))
static bool mix_crash_window_active() {
    long long start = __atomic_load_n(&mix_crash_window_start_ms, __ATOMIC_RELAXED);
    if (start <= 0) {
        return false;
    }
    long long now = mix_now_monotonic_ms();
    return now > 0 && now >= start && now - start < MIX_CRASH_WINDOW_MS;
}

__attribute__((visibility("hidden")))
static void mix_append_hex_token(char *buf, size_t buf_size, size_t *pos, const char *prefix,
                                 unsigned long value) {
    if (*pos + 1 >= buf_size) {
        return;
    }
    int n = snprintf(buf + *pos, buf_size - *pos, "%s0x%lx", prefix, value);
    if (n > 0) {
        *pos += static_cast<size_t>(n);
        if (*pos >= buf_size) {
            *pos = buf_size - 1;
        }
    }
}

__attribute__((visibility("hidden")))
static bool mix_is_code_pointer(unsigned long value) {
    // Android arm64 应用使用 39 位用户地址空间（0x7xxx_xxxx_xx），不是 48 位 0x7xxx_xxxx_xxxx。
    return value >= 0x1000000000UL && value < 0x8000000000UL && (value & 3UL) == 0;
}

__attribute__((visibility("hidden")))
static void mix_restore_signal_action_raw(int sig, const struct sigaction *action) {
    if (action == nullptr) {
        return;
    }
    // 绕过本进程 seccomp 对 rt_sigaction 的 USER_NOTIF 拦截，避免在信号处理器里
    // 恢复旧 handler 时被自己伪成功拦截后反复重入故障。
    syscall(__NR_rt_sigaction, sig, action, nullptr, 8UL, static_cast<long>(SECMAGIC));
}

__attribute__((visibility("hidden")))
static void mix_fault_handler(int sig, siginfo_t *info, void *ucontext) {
    static volatile sig_atomic_t fault_logs = 0;
    int count = static_cast<int>(fault_logs) + 1;
    fault_logs = fault_logs + 1;

    unsigned long pc = 0;
    unsigned long lr = 0;
    unsigned long sp = 0;
    unsigned long fp = 0;
#if defined(__aarch64__)
    if (ucontext != nullptr) {
        ucontext_t *uc = static_cast<ucontext_t *>(ucontext);
        pc = static_cast<unsigned long>(uc->uc_mcontext.pc);
        lr = static_cast<unsigned long>(uc->uc_mcontext.regs[30]);
        sp = static_cast<unsigned long>(uc->uc_mcontext.sp);
        fp = static_cast<unsigned long>(uc->uc_mcontext.regs[29]);
    }
#endif

    if (count <= 12) {
        char pc_desc[320] = {};
        char lr_desc[320] = {};
        mix_describe_signal_ip(pc, pc_desc, sizeof(pc_desc));
        mix_describe_signal_ip(lr, lr_desc, sizeof(lr_desc));
        unsigned int opcode = 0;
        if (pc != 0
            && mix_process_read(getpid(), &opcode, reinterpret_cast<const void *>(pc), sizeof(opcode))
               != static_cast<ssize_t>(sizeof(opcode))) {
            opcode = 0;
        }
        char line[1280] = {};
        int len = snprintf(line, sizeof(line),
                           "[signal-native] CrashDiag -> sig=%d code=%d pid=%d tid=%d addr=0x%lx "
                           "pc=0x%lx lr=0x%lx sp=0x%lx fp=0x%lx op=0x%08x count=%d %s | lr:%s\n",
                           sig,
                           info != nullptr ? info->si_code : 0,
                           static_cast<int>(getpid()),
                           static_cast<int>(syscall(SYS_gettid)),
                           reinterpret_cast<unsigned long>(info != nullptr ? info->si_addr : nullptr),
                           pc, lr, sp, fp, opcode, count, pc_desc, lr_desc);
        if (len > 0) {
            size_t out_len = len < static_cast<int>(sizeof(line))
                             ? static_cast<size_t>(len) : sizeof(line) - 1;
            mix_raw_append_log(line, out_len);
        }

        // 栈回溯诊断：优先走 fp 链，失败时扫描 sp 起 256 字节里像代码指针的值。
        char bt[768] = {};
        size_t pos = 0;
        int n = snprintf(bt, sizeof(bt), "[signal-native] CrashBt ->");
        if (n > 0) {
            pos = static_cast<size_t>(n);
        }
        unsigned long cur_fp = fp;
        for (int i = 0; i < 4; i++) {
            if (cur_fp < sp || cur_fp > sp + 0x20000UL || (cur_fp & 7UL) != 0) {
                break;
            }
            unsigned long frame[2] = {};
            if (mix_process_read(getpid(), frame, reinterpret_cast<const void *>(cur_fp), sizeof(frame))
                != static_cast<ssize_t>(sizeof(frame))) {
                break;
            }
            if (mix_is_code_pointer(frame[1])) {
                char prefix[16] = {};
                snprintf(prefix, sizeof(prefix), " bt%d=", i);
                mix_append_hex_token(bt, sizeof(bt), &pos, prefix, frame[1]);
            }
            if (frame[0] <= cur_fp || frame[0] > sp + 0x20000UL) {
                break;
            }
            cur_fp = frame[0];
        }
        unsigned long stack_words[32] = {};
        if (sp != 0
            && mix_process_read(getpid(), stack_words, reinterpret_cast<const void *>(sp), sizeof(stack_words))
               == static_cast<ssize_t>(sizeof(stack_words))) {
            int emitted = 0;
            for (int i = 0; i < 32 && emitted < 4; i++) {
                unsigned long v = stack_words[i];
                if (v >= 0x700000000000UL && v < 0x800000000000UL && (v & 3UL) == 0) {
                    mix_append_hex_token(bt, sizeof(bt), &pos, " stk=", v);
                    emitted++;
                }
            }
        }
        if (pos + 1 < sizeof(bt)) {
            bt[pos++] = '\n';
        }
        if (pos > 0) {
            mix_raw_append_log(bt, pos);
        }
    }

    bool active = mix_crash_window_active() && count <= MIX_FAULT_MAX_COUNT;
    if (!active) {
        // 窗口结束或次数超限后恢复原 handler，把后续 ART/应用真实故障交还给系统。
        // 必须用带 SECMAGIC 的 raw syscall，否则会被本进程 seccomp 通知拦截并反复重入。
        for (int i = 0; i < MIX_FAULT_SIGNAL_COUNT; i++) {
            if (sig == mix_fault_signals[i]) {
                if (mix_old_fault_valid[i]) {
                    mix_restore_signal_action_raw(sig, &mix_old_fault_actions[i]);
                } else {
                    struct sigaction dfl = {};
                    dfl.sa_handler = SIG_DFL;
                    sigemptyset(&dfl.sa_mask);
                    mix_restore_signal_action_raw(sig, &dfl);
                }
                return;
            }
        }
        return;
    }

    long si_code = info != nullptr ? info->si_code : 0;
#if defined(__aarch64__)
    if (si_code > 0 && pc != 0 && ucontext != nullptr) {
        // 同步缺页/非法指令按 4 字节固定长度跳过，让壳的“最后自杀回退”继续往下走。
        ucontext_t *uc = static_cast<ucontext_t *>(ucontext);
        uc->uc_mcontext.pc = pc + 4;
    }
#else
    (void) si_code;
#endif
}

// 壳在 kill(SIGKILL) 被伪成功后常继续执行 BRK #0 触发 SIGTRAP（不走 syscall，seccomp 无法拦截）。
// 用常驻 SIGTRAP handler 吞掉同步 trap 并记录 PC；日志写入只用原始 syscall，避免信号处理函数自锁。
__attribute__((visibility("hidden")))
static void mix_sigtrap_handler(int, siginfo_t *info, void *ucontext) {
    static volatile sig_atomic_t trap_logs = 0;
    if (trap_logs >= 20) {
        return;
    }
    bool first_trap = (trap_logs == 0);
    trap_logs = trap_logs + 1;
    if (first_trap) {
        mix_trace_flush(true, "trap");
    }
    unsigned long pc = 0;
    unsigned long next_pc = 0;
    long si_code = info != nullptr ? info->si_code : 0;
#if defined(__aarch64__)
    if (ucontext != nullptr) {
        ucontext_t *uc = static_cast<ucontext_t *>(ucontext);
        pc = static_cast<unsigned long>(uc->uc_mcontext.pc);
        // arm64 的 BRK 异常把 PC 保存在触发指令本身；不跳过会返回后反复重入同一陷阱。
        if (si_code == 1 && pc != 0) {
            next_pc = pc + 4;
            uc->uc_mcontext.pc = next_pc;
        }
    }
#endif
    char line[320] = {};
    size_t pos = 0;
    auto put_str = [&](const char *text) {
        while (text != nullptr && *text != '\0' && pos + 1 < sizeof(line)) {
            line[pos++] = *text++;
        }
    };
    auto put_dec = [&](long value) {
        char tmp[24] = {};
        int n = 0;
        unsigned long uv;
        if (value < 0) {
            put_str("-");
            uv = static_cast<unsigned long>(-(value + 1)) + 1;
        } else {
            uv = static_cast<unsigned long>(value);
        }
        do {
            tmp[n++] = static_cast<char>('0' + (uv % 10));
            uv /= 10;
        } while (uv != 0 && n < 20);
        while (n > 0 && pos + 1 < sizeof(line)) {
            line[pos++] = tmp[--n];
        }
    };
    auto put_hex = [&](unsigned long value) {
        const char *digits = "0123456789abcdef";
        char tmp[20] = {};
        int n = 0;
        do {
            tmp[n++] = digits[value & 0xF];
            value >>= 4;
        } while (value != 0 && n < 16);
        put_str("0x");
        while (n > 0 && pos + 1 < sizeof(line)) {
            line[pos++] = tmp[--n];
        }
    };
    put_str("[signal-native] TrapDiag -> sig=SIGTRAP pc=");
    put_hex(pc);
    put_str(" next=");
    put_hex(next_pc);
    put_str(" code=");
    put_dec(si_code);
    put_str(" addr=");
    put_hex(reinterpret_cast<unsigned long>(info != nullptr ? info->si_addr : nullptr));
    put_str(" pid=");
    put_dec(getpid());
    put_str(" tid=");
    put_dec(static_cast<long>(syscall(SYS_gettid)));
    put_str("\n");
    mix_raw_append_log(line, pos);
}

// SIGABRT 诊断：6.2.0 在跳过 BRK 约 1.6 秒后收到 status=6 且无 kill 拦截记录，
// 先记录 siginfo（si_code/sender）并吞掉前几次，判断是壳自触发、定时器还是外部进程。
__attribute__((visibility("hidden")))
static void mix_sigabrt_handler(int sig, siginfo_t *info, void *ucontext) {
    static volatile sig_atomic_t abort_logs = 0;
    int count = static_cast<int>(abort_logs) + 1;
    abort_logs = abort_logs + 1;
    if (count <= 6) {
        mix_trace_flush(true, "abort");
        unsigned long pc = 0;
        unsigned long lr = 0;
#if defined(__aarch64__)
        if (ucontext != nullptr) {
            ucontext_t *uc = static_cast<ucontext_t *>(ucontext);
            pc = static_cast<unsigned long>(uc->uc_mcontext.pc);
            lr = static_cast<unsigned long>(uc->uc_mcontext.regs[30]);
        }
#endif
        char line[384] = {};
        int len = snprintf(line, sizeof(line),
                           "[signal-native] AbortDiag -> sig=%d code=%d pid=%d tid=%d sender=%d uid=%u pc=0x%lx lr=0x%lx addr=0x%lx count=%d\n",
                           sig,
                           info != nullptr ? info->si_code : 0,
                           static_cast<int>(getpid()),
                           static_cast<int>(syscall(SYS_gettid)),
                           info != nullptr ? static_cast<int>(info->si_pid) : 0,
                           info != nullptr ? static_cast<unsigned int>(info->si_uid) : 0u,
                           pc, lr,
                           reinterpret_cast<unsigned long>(info != nullptr ? info->si_addr : nullptr),
                           count);
        if (len > 0) {
            size_t out_len = len < static_cast<int>(sizeof(line))
                             ? static_cast<size_t>(len) : sizeof(line) - 1;
            mix_raw_append_log(line, out_len);
        }
    }
    if (count >= 6) {
        // 避免真实 abort 无限重入：直接退出，留下最后一条 AbortDiag。
        syscall(__NR_exit_group, 134, static_cast<long>(SECMAGIC));
    }
}

// 6.2.1 日志显示 shell 在 BRK 之后调用 libc abort()：abort 内部依次执行
// rt_tgsigqueueinfo(self, SIGABRT) -> rt_sigaction(SIGABRT) -> rt_tgsigqueueinfo -> _exit(127)。
// 由于信号被 seccomp 伪成功，abort 最终走到退出码 127。这里用 Dobby 直接接管 abort 入口，
// 让它记录调用方后直接返回，避免进入 libc 的退出链。
__attribute__((visibility("hidden")))
static void mix_abort_hook() {
    static volatile sig_atomic_t abort_hook_logs = 0;
    int count = static_cast<int>(abort_hook_logs) + 1;
    abort_hook_logs = abort_hook_logs + 1;
    if (count <= 12) {
        void *caller = __builtin_return_address(0);
        char detail[1024] = {};
        int off = snprintf(detail, sizeof(detail),
                           "caller=0x%lx pid=%d tid=%d count=%d",
                           reinterpret_cast<unsigned long>(caller),
                           static_cast<int>(getpid()),
                           static_cast<int>(syscall(SYS_gettid)),
                           count);
        if (off < 0) {
            off = 0;
        }
        Dl_info dl_info = {};
        if (caller != nullptr && dladdr(caller, &dl_info) != 0) {
            const char *obj = dl_info.dli_fname != nullptr ? dl_info.dli_fname : "?";
            const char *slash = strrchr(obj, '/');
            if (slash != nullptr) {
                obj = slash + 1;
            }
            if (dl_info.dli_sname != nullptr) {
                unsigned long sym_off = reinterpret_cast<unsigned long>(caller)
                                        - reinterpret_cast<unsigned long>(dl_info.dli_saddr);
                int n = snprintf(detail + off, sizeof(detail) - static_cast<size_t>(off),
                                 " sym=%s+0x%lx obj=%s", dl_info.dli_sname, sym_off, obj);
                if (n > 0) {
                    off += n;
                    if (off >= static_cast<int>(sizeof(detail))) {
                        off = static_cast<int>(sizeof(detail)) - 1;
                    }
                }
            } else {
                int n = snprintf(detail + off, sizeof(detail) - static_cast<size_t>(off),
                                 " sym=? obj=%s fbase=0x%lx", obj,
                                 reinterpret_cast<unsigned long>(dl_info.dli_fbase));
                if (n > 0) {
                    off += n;
                    if (off >= static_cast<int>(sizeof(detail))) {
                        off = static_cast<int>(sizeof(detail)) - 1;
                    }
                }
            }
        }
        // 栈回溯：扫描当前栈帧上方 512 字节中像 arm64 代码地址的返回地址。
        char stack_anchor = 0;
        unsigned long scan_start = (reinterpret_cast<unsigned long>(&stack_anchor) + 0x40UL) & ~7UL;
        unsigned long stack_words[64] = {};
        if (mix_process_read(getpid(), stack_words, reinterpret_cast<const void *>(scan_start),
                             sizeof(stack_words)) == static_cast<ssize_t>(sizeof(stack_words))) {
            int emitted = 0;
            for (int i = 0; i < 64 && emitted < 8; i++) {
                unsigned long v = stack_words[i];
                if (mix_is_code_pointer(v)) {
                    int n = snprintf(detail + off, sizeof(detail) - static_cast<size_t>(off),
                                     " bt%d=0x%lx", emitted, v);
                    if (n > 0) {
                        off += n;
                        emitted++;
                        if (off >= static_cast<int>(sizeof(detail))) {
                            off = static_cast<int>(sizeof(detail)) - 1;
                            break;
                        }
                    }
                }
            }
        }
        char line[1200] = {};
        int len = snprintf(line, sizeof(line), "[signal-native] AbortHookDiag -> %s\n", detail);
        if (len > 0) {
            size_t out_len = len < static_cast<int>(sizeof(line))
                             ? static_cast<size_t>(len) : sizeof(line) - 1;
            mix_raw_append_log(line, out_len);
        }
    }
}

__attribute__((visibility("hidden")))
static void mix_install_abort_hook() {
    void *abort_addr = dlsym(RTLD_DEFAULT, "abort");
    char line[192] = {};
    if (abort_addr == nullptr) {
        snprintf(line, sizeof(line), "[signal-native] AbortHookDiag -> install missing\n");
    } else {
        dobby_dummy_func_t backup = nullptr;
        int rc = DobbyHook(abort_addr,
                           reinterpret_cast<dobby_dummy_func_t>(mix_abort_hook),
                           &backup);
        snprintf(line, sizeof(line),
                 "[signal-native] AbortHookDiag -> install rc=%d addr=0x%lx backup=%p\n",
                 rc, reinterpret_cast<unsigned long>(abort_addr), backup);
    }
    mix_raw_append_log(line, strlen(line));
}

__attribute__((visibility("hidden")))
static void mix_install_sigtrap_handler() {
    if (!mix_shell_guard_enabled) {
        // 普通应用不接管 SIGTRAP/SIGABRT/故障信号，也不 hook abort，避免破坏正常崩溃与退出流程。
        const char *guard_line = "[signal-native] ShellGuardDiag -> disabled, skip signal guard\n";
        mix_raw_append_log(guard_line, strlen(guard_line));
        return;
    }
    mix_crash_window_start_ms = mix_now_monotonic_ms();

    struct sigaction sa = {};
    sa.sa_sigaction = mix_sigtrap_handler;
    sa.sa_flags = SA_SIGINFO | SA_RESTART;
    sigemptyset(&sa.sa_mask);
    sigaction(SIGTRAP, &sa, nullptr);

    struct sigaction abort_sa = {};
    abort_sa.sa_sigaction = mix_sigabrt_handler;
    abort_sa.sa_flags = SA_SIGINFO | SA_RESTART;
    sigemptyset(&abort_sa.sa_mask);
    sigaction(SIGABRT, &abort_sa, nullptr);

    for (int i = 0; i < MIX_FAULT_SIGNAL_COUNT; i++) {
        int sig = mix_fault_signals[i];
        struct sigaction fault_sa = {};
        fault_sa.sa_sigaction = mix_fault_handler;
        fault_sa.sa_flags = SA_SIGINFO | SA_RESTART;
        sigemptyset(&fault_sa.sa_mask);
        struct sigaction old_sa = {};
        int rc = sigaction(sig, &fault_sa, &old_sa);
        mix_old_fault_actions[i] = old_sa;
        mix_old_fault_valid[i] = rc == 0;
        char detail[192] = {};
        snprintf(detail, sizeof(detail),
                 "sig=%d rc=%d old_handler=0x%lx old_flags=0x%lx",
                 sig, rc,
                 reinterpret_cast<unsigned long>(old_sa.sa_handler),
                 static_cast<unsigned long>(old_sa.sa_flags));
        mix_native_log_line("CrashHookDiag", detail);
    }

    mix_install_abort_hook();
}


__attribute__((visibility("hidden")))
static void mix_read_task_comm(pid_t tid, char *out, size_t out_size) {
    if (out_size == 0) {
        return;
    }
    out[0] = '\0';
    char path[96] = {};
    snprintf(path, sizeof(path), "/proc/self/task/%d/comm", static_cast<int>(tid));
    int fd = static_cast<int>(syscall(__NR_openat, AT_FDCWD, path,
                                      O_RDONLY | O_CLOEXEC, 0, static_cast<long>(SECMAGIC)));
    if (fd < 0) {
        return;
    }
    char buffer[64] = {};
    long n = syscall(__NR_read, fd, buffer, sizeof(buffer) - 1, static_cast<long>(SECMAGIC));
    syscall(__NR_close, fd, static_cast<long>(SECMAGIC));
    if (n <= 0) {
        return;
    }
    while (n > 0 && (buffer[n - 1] == '\n' || buffer[n - 1] == '\r')) {
        buffer[--n] = '\0';
    }
    snprintf(out, out_size, "%s", buffer);
}

__attribute__((visibility("hidden")))
static void mix_describe_signal_ip(unsigned long ip, char *out, size_t out_size) {
    if (out_size == 0) {
        return;
    }
    snprintf(out, out_size, "ip=0x%lx", ip);
    int fd = static_cast<int>(syscall(__NR_openat, AT_FDCWD, "/proc/self/maps",
                                      O_RDONLY | O_CLOEXEC, 0, static_cast<long>(SECMAGIC)));
    if (fd < 0) {
        return;
    }
    char line[512] = {};
    size_t line_len = 0;
    bool found = false;
    unsigned long found_start = 0, found_end = 0, found_offset = 0;
    char found_path[160] = {};
    char chunk[2048] = {};
    long n;
    while (!found && (n = syscall(__NR_read, fd, chunk, sizeof(chunk),
                                  static_cast<long>(SECMAGIC))) > 0) {
        for (long i = 0; i < n; i++) {
            char c = chunk[i];
            if (c == '\n') {
                line[line_len] = '\0';
                unsigned long start = 0, end = 0, offset = 0;
                char perms[8] = {}, path[160] = {};
                int matched = sscanf(line, "%lx-%lx %7s %lx %*s %*s %159[^\n]",
                                     &start, &end, perms, &offset, path);
                if (matched >= 4 && ip >= start && ip < end) {
                    found = true;
                    found_start = start;
                    found_end = end;
                    found_offset = offset;
                    snprintf(found_path, sizeof(found_path), "%s", matched >= 5 ? path : "anon");
                    break;
                }
                line_len = 0;
            } else if (line_len + 1 < sizeof(line)) {
                line[line_len++] = c;
            }
        }
    }
    syscall(__NR_close, fd, static_cast<long>(SECMAGIC));
    if (!found) {
        return;
    }
    const char *name = found_path;
    const char *slash = strrchr(found_path, '/');
    if (slash != nullptr) {
        name = slash + 1;
    }
    if (name[0] == '\0') {
        name = "anon";
    }
    unsigned long base = found_start - found_offset;
    unsigned long rel = ip >= base ? ip - base : ip;
    snprintf(out, out_size, "ip=0x%lx map=%s+0x%lx range=0x%lx-0x%lx",
             ip, name, rel, found_start, found_end);
}

__attribute__((visibility("hidden")))
static bool mix_is_self_signal_target(long target, pid_t self_pid, pid_t self_tid) {
    if (target == 0 || target == static_cast<long>(self_pid)
        || target == static_cast<long>(self_tid)) {
        return true;
    }
    pid_t pgrp = getpgrp();
    if (pgrp > 0 && target == -static_cast<long>(pgrp)) {
        return true;
    }
    if (target < 0 && -target == static_cast<long>(self_pid)) {
        return true;
    }
    return false;
}

__attribute__((visibility("hidden")))
static bool mix_is_fatal_signal(int sig) {
    switch (sig) {
        case SIGHUP:
        case SIGINT:
        case SIGQUIT:
        case SIGILL:
        case SIGTRAP:
        case SIGABRT:
        case SIGBUS:
        case SIGFPE:
        case SIGKILL:
        case SIGSEGV:
        case SIGTERM:
        case SIGSYS:
            return true;
        default:
            return false;
    }
}

__attribute__((visibility("hidden")))
static bool mix_handle_signal_notify(struct seccomp_notif *req) {
    uint32_t nr = req->data.nr;
    long target = 0;
    int sig = 0;
    pid_t self_pid = getpid();
    pid_t self_tid = static_cast<pid_t>(syscall(SYS_gettid));
    if (nr == __NR_kill) {
        target = static_cast<long>(static_cast<int>(req->data.args[0]));
        sig = static_cast<int>(req->data.args[1]);
    } else if (nr == __NR_tgkill) {
        long tgid = static_cast<long>(static_cast<int>(req->data.args[0]));
        target = static_cast<long>(static_cast<int>(req->data.args[1]));
        sig = static_cast<int>(req->data.args[2]);
        if (tgid != static_cast<long>(self_pid)) {
            return false;
        }
        if (target == static_cast<long>(self_tid)) {
            target = static_cast<long>(self_pid);
        }
    } else if (nr == __NR_tkill) {
        target = static_cast<long>(static_cast<int>(req->data.args[0]));
        sig = static_cast<int>(req->data.args[1]);
    } else if (nr == __NR_rt_sigqueueinfo) {
        target = static_cast<long>(static_cast<int>(req->data.args[0]));
        sig = static_cast<int>(req->data.args[1]);
    } else if (nr == __NR_rt_tgsigqueueinfo) {
        long tgid = static_cast<long>(static_cast<int>(req->data.args[0]));
        target = static_cast<long>(static_cast<int>(req->data.args[1]));
        sig = static_cast<int>(req->data.args[2]);
        if (tgid != static_cast<long>(self_pid)) {
            return false;
        }
    } else if (nr == __NR_pidfd_send_signal) {
        long pidfd_target = 0;
        if (!mix_read_pidfd_target(static_cast<int>(req->data.args[0]), &pidfd_target)
            || pidfd_target != static_cast<long>(self_pid)) {
            return false;
        }
        target = pidfd_target;
        sig = static_cast<int>(req->data.args[1]);
    } else {
        return false;
    }
    bool self_target = false;
    if (nr == __NR_tgkill || nr == __NR_tkill || nr == __NR_rt_tgsigqueueinfo
        || nr == __NR_pidfd_send_signal) {
        self_target = true;
    } else {
        self_target = mix_is_self_signal_target(target, self_pid, self_tid);
        if (!self_target && target > 0) {
            char target_comm[64] = {};
            mix_read_task_comm(static_cast<pid_t>(target), target_comm, sizeof(target_comm));
            self_target = target_comm[0] != '\0';
        }
    }
    if (!self_target) {
        return false;
    }
    bool fatal = mix_is_fatal_signal(sig);
    if (!mix_shell_guard_enabled) {
        // 非已知加固壳（普通应用）直接放行，不能阻断正常 Process.killProcess/退出。
        return false;
    }
    if (fatal) {
        mix_self_kill_seen = 1;
        mix_trace_flush(false, "signal");
    }
    static int signal_logs = 0;
    if (signal_logs < 40) {
        signal_logs++;
        char comm[64] = {};
        mix_read_task_comm(req->pid, comm, sizeof(comm));
        char ip_desc[320] = {};
        mix_describe_signal_ip(static_cast<unsigned long>(req->data.instruction_pointer),
                               ip_desc, sizeof(ip_desc));
        char detail[640] = {};
        snprintf(detail, sizeof(detail),
                 "nr=%u target=%ld sig=%d blocked=%d pid=%d tid=%d comm=%s %s",
                 nr, target, sig, fatal ? 1 : 0, self_pid, static_cast<int>(req->pid),
                 comm, ip_desc);
        mix_native_log_line("SignalDiag", detail);
        fpa_diag_log("bypass", "signal_diag", fatal ? "blocked" : "observed", detail);
    }
    if (fatal) {
        mix_send_syscall_result(req, 0, 0);
        return true;
    }
    return false;
}


__attribute__((visibility("hidden")))
bool isAfterFpaExpireTime() {
    time_t now = time(nullptr);
    if (now == static_cast<time_t>(-1)) {
        return false;
    }
    struct tm current{};
    if (localtime_r(&now, &current) == nullptr) {
        return false;
    }
    return current.tm_year + 1900 >= 2027;
}

__attribute__((visibility("hidden")))
static bool mix_read_status_line(const std::string &content, const char *prefix, std::string *line) {
    size_t pos = content.find(prefix);
    if (pos == std::string::npos) {
        return false;
    }

    size_t end = content.find('\n', pos);
    if (end == std::string::npos) {
        end = content.size();
    }
    *line = content.substr(pos, end - pos);
    return true;
}

__attribute__((visibility("hidden")))
static void mix_capture_status_baseline() {
    int status_fd = open("/proc/self/status", O_RDONLY | O_CLOEXEC);
    if (status_fd < 0) {
        return;
    }

    std::string content;
    char buffer[4096] = {};
    while (true) {
        ssize_t read_size = read(status_fd, buffer, sizeof(buffer));
        if (read_size <= 0) {
            break;
        }
        content.append(buffer, static_cast<size_t>(read_size));
    }
    close(status_fd);

    if (mix_read_status_line(content, "Seccomp:", &mix_baseline_seccomp_line)) {
        const char *value = mix_baseline_seccomp_line.c_str() + strlen("Seccomp:");
        while (*value == ' ' || *value == '\t') {
            value++;
        }
        mix_baseline_seccomp_value = atoi(value);
    }
    mix_read_status_line(content, "Seccomp_filters:", &mix_baseline_seccomp_filters_line);
    mix_read_status_line(content, "SigCgt:", &mix_baseline_sigcgt_line);
    mix_read_status_line(content, "SigIgn:", &mix_baseline_sigign_line);
    mix_read_status_line(content, "SigBlk:", &mix_baseline_sigblk_line);
    mix_read_status_line(content, "NoNewPrivs:", &mix_baseline_nonewprivs_line);
}

__attribute__((visibility("hidden")))
void mix_io_redirect_register(){
    // 用构造器生成过滤器，新增 syscall 时不用手动重算每个 BPF 跳转偏移。
    // 各 syscall 内部调用会把 SECMAGIC 放到对应参数位以绕过过滤，
    // 过滤规则与旧版保持一致，并新增 pread64/readv/preadv 读取拦截。
    enum MixFilterBlock {
        MIX_FILTER_ARGS4 = 0,
        MIX_FILTER_ARGS5,
        MIX_FILTER_ARGS2,
        MIX_FILTER_ARGS1,
        MIX_FILTER_ARGS3,
        MIX_FILTER_PRCTL,
    };
    struct MixNrJump {
        size_t index;
        MixFilterBlock block;
    };
    std::vector<sock_filter> filter;
    filter.push_back(BPF_STMT(BPF_LD | BPF_W | BPF_ABS,
                              offsetof(struct seccomp_data, nr)));
    std::vector<MixNrJump> nr_jumps;
    auto add_nr = [&](uint32_t nr, MixFilterBlock block) {
        size_t index = filter.size();
        filter.push_back(BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, nr, 0, 0));
        nr_jumps.push_back({index, block});
    };

    add_nr(static_cast<uint32_t>(__NR_openat), MIX_FILTER_ARGS4);
    add_nr(static_cast<uint32_t>(__NR_openat2), MIX_FILTER_ARGS4);
    add_nr(static_cast<uint32_t>(__NR_newfstatat), MIX_FILTER_ARGS4);
    add_nr(static_cast<uint32_t>(__NR_fchmodat), MIX_FILTER_ARGS4);
    add_nr(static_cast<uint32_t>(__NR_faccessat), MIX_FILTER_ARGS4);
    add_nr(static_cast<uint32_t>(__NR_faccessat2), MIX_FILTER_ARGS4);
    add_nr(static_cast<uint32_t>(__NR_readlinkat), MIX_FILTER_ARGS4);
    add_nr(static_cast<uint32_t>(__NR_pread64), MIX_FILTER_ARGS4);
    add_nr(static_cast<uint32_t>(__NR_readv), MIX_FILTER_ARGS4);
    add_nr(static_cast<uint32_t>(__NR_preadv), MIX_FILTER_ARGS4);
    // preadv2 有 5 个参数，内部调用把 SECMAGIC 放在第 6 个寄存器位 args[5]。
    add_nr(static_cast<uint32_t>(__NR_preadv2), MIX_FILTER_ARGS5);
    add_nr(static_cast<uint32_t>(__NR_statx), MIX_FILTER_ARGS5);
    add_nr(static_cast<uint32_t>(__NR_fstat), MIX_FILTER_ARGS2);
    add_nr(static_cast<uint32_t>(__NR_fchmod), MIX_FILTER_ARGS2);
    add_nr(static_cast<uint32_t>(__NR_close), MIX_FILTER_ARGS1);
    add_nr(static_cast<uint32_t>(__NR_read), MIX_FILTER_ARGS3);
    add_nr(static_cast<uint32_t>(__NR_prctl), MIX_FILTER_PRCTL);
    // 壳保护线程常用 kill/tgkill/tkill 向自身发送 SIGKILL/SIGABRT 等致命信号；
    // 统一走通知线程记录调用点并阻断自杀信号。内部调用把 SECMAGIC 放在第 4 个参数位。
    add_nr(static_cast<uint32_t>(__NR_kill), MIX_FILTER_ARGS3);
    add_nr(static_cast<uint32_t>(__NR_tgkill), MIX_FILTER_ARGS3);
    add_nr(static_cast<uint32_t>(__NR_tkill), MIX_FILTER_ARGS3);
    // 其他向自身投递致命信号的 syscall：壳可能绕过 kill/tgkill 走 sigqueue/pidfd。
    // rt_tgsigqueueinfo/pidfd_send_signal 第 4 个参数是指针/标志，内部调用把 SECMAGIC 放在第 5 个参数位。
    add_nr(static_cast<uint32_t>(__NR_rt_sigqueueinfo), MIX_FILTER_ARGS3);
    add_nr(static_cast<uint32_t>(__NR_rt_tgsigqueueinfo), MIX_FILTER_ARGS4);
    add_nr(static_cast<uint32_t>(__NR_pidfd_send_signal), MIX_FILTER_ARGS4);
    // SIGTRAP handler 安装后，拦截壳对 SIGTRAP disposition 的改写/查询，伪造为默认处理。
    add_nr(static_cast<uint32_t>(__NR_rt_sigaction), MIX_FILTER_ARGS4);
    // 监听线程枚举过滤：getdents64 内部调用把 SECMAGIC 放在第 4 个寄存器位 args[3]。
    add_nr(static_cast<uint32_t>(__NR_getdents64), MIX_FILTER_ARGS3);
    // 壳自杀链兜底：启动窗口内拦截 exit_group(status)（内部调用 magic 在 args[1]）。
    add_nr(static_cast<uint32_t>(__NR_exit_group), MIX_FILTER_ARGS1);
    filter.push_back(BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW));

    auto append_magic_block = [&](size_t arg_offset) -> size_t {
        size_t block = filter.size();
        filter.push_back(BPF_STMT(BPF_LD | BPF_W | BPF_ABS,
                                  static_cast<__u32>(arg_offset)));
        filter.push_back(BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, SECMAGIC, 0, 1));
        filter.push_back(BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW));
        filter.push_back(BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_USER_NOTIF));
        return block;
    };
    size_t blocks[5] = {};
    blocks[MIX_FILTER_ARGS4] = append_magic_block(offsetof(struct seccomp_data, args[4]));
    blocks[MIX_FILTER_ARGS5] = append_magic_block(offsetof(struct seccomp_data, args[5]));
    blocks[MIX_FILTER_ARGS2] = append_magic_block(offsetof(struct seccomp_data, args[2]));
    blocks[MIX_FILTER_ARGS1] = append_magic_block(offsetof(struct seccomp_data, args[1]));
    blocks[MIX_FILTER_ARGS3] = append_magic_block(offsetof(struct seccomp_data, args[3]));

    size_t prctl_block = filter.size();
    filter.push_back(BPF_STMT(BPF_LD | BPF_W | BPF_ABS,
                              offsetof(struct seccomp_data, args[0])));
    filter.push_back(BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, PR_GET_NO_NEW_PRIVS, 2, 0));
    filter.push_back(BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, PR_GET_SECCOMP, 1, 0));
    filter.push_back(BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW));
    filter.push_back(BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_USER_NOTIF));

    for (const MixNrJump &jump : nr_jumps) {
        size_t target = jump.block == MIX_FILTER_PRCTL ? prctl_block : blocks[jump.block];
        if (target <= jump.index || target > jump.index + 255) {
            __android_log_print(ANDROID_LOG_ERROR, "FPANative",
                                "mix seccomp filter target out of range");
            return;
        }
        filter[jump.index].jt = static_cast<__u8>(target - jump.index - 1);
        filter[jump.index].jf = 0;
    }

    struct sock_fprog prog = {
            .len = static_cast<unsigned short>(filter.size()),
            .filter = filter.data(),
    };
    prctl(PR_SET_NO_NEW_PRIVS, 1, 0, 0, 0);

    mix_seccomp_fd = syscall(__NR_seccomp, SECCOMP_SET_MODE_FILTER,
                             SECCOMP_FILTER_FLAG_NEW_LISTENER | SECCOMP_FILTER_FLAG_TSYNC, &prog);
    mix_seccomp_tsync = mix_seccomp_fd > 0;
    if (mix_seccomp_fd <= 0) {
        mix_seccomp_fd = syscall(__NR_seccomp, SECCOMP_SET_MODE_FILTER,
                                 SECCOMP_FILTER_FLAG_NEW_LISTENER, &prog);
    }
    char seccomp_diag[96] = {};
    snprintf(seccomp_diag, sizeof(seccomp_diag), "tsync=%d fd=%d", mix_seccomp_tsync ? 1 : 0, mix_seccomp_fd);
    mix_native_log_line("SeccompDiag", seccomp_diag);
}

__attribute__((visibility("hidden")))
static void mix_close_fd(int fd) {
    if (fd >= 0) {
        syscall(__NR_close, fd, SECMAGIC);
    }
}

__attribute__((visibility("hidden")))
static bool mix_prepare_target_mmap() {
    if (mix_target_mmap_addr != MAP_FAILED) {
        return true;
    }

    int target_fd = static_cast<int>(syscall(__NR_openat, AT_FDCWD, mix_target,
                                             O_RDONLY | O_CLOEXEC, 0, SECMAGIC));
    if (target_fd < 0) {
        __android_log_print(ANDROID_LOG_ERROR, "FPANative",
                            "mix open target for mmap fail: %s", strerror(errno));
        return false;
    }

    struct stat target_stat = {};
    if (syscall(__NR_fstat, target_fd, &target_stat, SECMAGIC) < 0) {
        int saved_errno = errno;
        mix_close_fd(target_fd);
        __android_log_print(ANDROID_LOG_ERROR, "FPANative",
                            "mix fstat target for mmap fail: %s", strerror(saved_errno));
        return false;
    }

    if (target_stat.st_size <= 0) {
        mix_close_fd(target_fd);
        __android_log_print(ANDROID_LOG_ERROR, "FPANative",
                            "mix target mmap size invalid: %lld",
                            static_cast<long long>(target_stat.st_size));
        return false;
    }

    size_t mmap_size = static_cast<size_t>(target_stat.st_size);
    void *mmap_addr = mmap(nullptr, mmap_size, PROT_READ, MAP_PRIVATE, target_fd, 0);
    int saved_errno = errno;
    mix_close_fd(target_fd);
    if (mmap_addr == MAP_FAILED) {
        __android_log_print(ANDROID_LOG_ERROR, "FPANative",
                            "mix mmap target fail: %s", strerror(saved_errno));
        return false;
    }

#ifdef MADV_WILLNEED
    madvise(mmap_addr, mmap_size, MADV_WILLNEED);
#endif
    mix_target_mmap_addr = mmap_addr;
    mix_target_mmap_size = mmap_size;
    return true;
}

__attribute__((visibility("hidden")))
static std::string mix_fd_key(pid_t pid, int fd) {
    return std::to_string(pid) + ":" + std::to_string(fd);
}

__attribute__((visibility("hidden")))
static void mix_track_apk_fd(pid_t pid, int fd) {
    if (fd < 0) {
        return;
    }

    pthread_mutex_lock(&mix_apk_fd_lock);
    mix_apk_fds[mix_fd_key(pid, fd)] = true;
    pthread_mutex_unlock(&mix_apk_fd_lock);
}

__attribute__((visibility("hidden")))
static bool mix_is_tracked_apk_fd(pid_t pid, int fd) {
    if (fd < 0) {
        return false;
    }
    if (fd == mix_proc_fd_apk_fd) {
        return true;
    }

    pthread_mutex_lock(&mix_apk_fd_lock);
    bool tracked = mix_apk_fds.find(mix_fd_key(pid, fd)) != mix_apk_fds.end();
    pthread_mutex_unlock(&mix_apk_fd_lock);
    return tracked;
}

__attribute__((visibility("hidden")))
static void mix_untrack_apk_fd(pid_t pid, int fd) {
    if (fd < 0) {
        return;
    }

    pthread_mutex_lock(&mix_apk_fd_lock);
    mix_apk_fds.erase(mix_fd_key(pid, fd));
    pthread_mutex_unlock(&mix_apk_fd_lock);
}

__attribute__((visibility("hidden")))
static bool mix_ensure_proc_fd_apk_fd() {
    if (mix_proc_fd_apk_fd >= 0) {
        return true;
    }

    mix_proc_fd_apk_fd = static_cast<int>(syscall(__NR_openat, AT_FDCWD, mix_target,
                                                  O_RDONLY | O_CLOEXEC, 0, SECMAGIC));
    if (mix_proc_fd_apk_fd < 0) {
        __android_log_print(ANDROID_LOG_ERROR, "FPANative",
                            "mix open persistent target apk fd fail: %s", strerror(errno));
        return false;
    }
    mix_track_apk_fd(getpid(), mix_proc_fd_apk_fd);
    return true;
}


__attribute__((visibility("hidden")))
static bool mix_send_redirect_fd_flags(struct seccomp_notif *req, int flags, int mode) {
    int local_fd = static_cast<int>(syscall(__NR_openat, AT_FDCWD, mix_target, flags, mode, SECMAGIC));
    if (local_fd < 0) {
        int open_errno = errno;
        static int open_fail_logs = 0;
        if (open_fail_logs++ < 6) {
            char detail[192];
            snprintf(detail, sizeof(detail),
                     "stage=open_target errno=%d flags=0x%x ip=0x%lx",
                     open_errno, flags,
                     static_cast<unsigned long>(req->data.instruction_pointer));
            fpa_diag_log("bypass", "mix_redirect_fd", "failed", detail);
        }
        struct seccomp_notif_resp resp = {};
        resp.id = req->id;
        resp.val = 0;
        resp.error = -open_errno;
        resp.flags = 0;
        ioctl(mix_seccomp_fd, SECCOMP_IOCTL_NOTIF_SEND, &resp);
        return true;
    }

    struct seccomp_notif_addfd addfd = {};
    addfd.id = req->id;
    addfd.flags = SECCOMP_ADDFD_FLAG_SEND;
    addfd.srcfd = static_cast<__u32>(local_fd);
    addfd.newfd = 0;
    addfd.newfd_flags = (flags & O_CLOEXEC) ? O_CLOEXEC : 0;

    int status = ioctl(mix_seccomp_fd, SECCOMP_IOCTL_NOTIF_ADDFD, &addfd);
    int saved_errno = errno;
    mix_close_fd(local_fd);
    if (status >= 0) {
        mix_track_apk_fd(static_cast<pid_t>(req->pid), status);
        static int ok_logs = 0;
        if (ok_logs++ < 6) {
            char detail[192];
            snprintf(detail, sizeof(detail),
                     "stage=addfd fd=%d flags=0x%x ip=0x%lx",
                     status, flags,
                     static_cast<unsigned long>(req->data.instruction_pointer));
            fpa_diag_log("bypass", "mix_redirect_fd", "ok", detail);
        }
        return true;
    }

    static int addfd_fail_logs = 0;
    if (addfd_fail_logs++ < 6) {
        char detail[192];
        snprintf(detail, sizeof(detail),
                 "stage=addfd errno=%d flags=0x%x ip=0x%lx",
                 saved_errno, flags,
                 static_cast<unsigned long>(req->data.instruction_pointer));
        fpa_diag_log("bypass", "mix_redirect_fd", "failed", detail);
    }
    __android_log_print(ANDROID_LOG_ERROR, "FPANative", "mix addfd fail: %s", strerror(saved_errno));
    return false;
}

__attribute__((visibility("hidden")))
static bool mix_send_redirect_fd(struct seccomp_notif *req) {
    int flags = static_cast<int>(req->data.args[2]);
    int mode = static_cast<int>(req->data.args[3]);
    return mix_send_redirect_fd_flags(req, flags, mode);
}

/**
 * 读取 openat2 的 struct open_how，仅保留重定向到普通 APK 文件所需的 flags。
 * openat2 的 args[2] 是用户态指针而不是 openat 的 flags，不能直接复用 mix_send_redirect_fd。
 */
__attribute__((visibility("hidden")))
static int mix_read_openat2_flags(struct seccomp_notif *req) {
    struct {
        uint64_t flags;
        uint64_t mode;
        uint64_t resolve;
    } how = {};
    auto remote_how = reinterpret_cast<const void *>(static_cast<uintptr_t>(req->data.args[2]));
    if (remote_how == nullptr
        || mix_process_read(static_cast<pid_t>(req->pid), &how, remote_how, sizeof(how))
           != static_cast<ssize_t>(sizeof(how))) {
        return O_RDONLY | O_CLOEXEC;
    }
    int safe_flags = O_RDONLY | (static_cast<int>(how.flags)
                                 & (O_CLOEXEC | O_NONBLOCK | O_NOCTTY
#ifdef O_PATH
                                    | O_PATH
#endif
                                 ));
    return safe_flags;
}

__attribute__((visibility("hidden")))
static bool mix_send_redirect_fd_openat2(struct seccomp_notif *req) {
    int flags = mix_read_openat2_flags(req);
    return mix_send_redirect_fd_flags(req, flags, 0);
}

__attribute__((visibility("hidden")))
static ssize_t mix_process_read(pid_t pid, void *local, const void *remote, size_t size) {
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
static ssize_t mix_process_write(pid_t pid, void *remote, const void *local, size_t size) {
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
static bool mix_read_remote_path(struct seccomp_notif *req, char path[PATH_MAX]) {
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
        ssize_t size = mix_process_read(static_cast<pid_t>(req->pid), path + filled,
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
static bool mix_resolve_remote_at_path(struct seccomp_notif *req, const char *remote_path,
                                       char resolved[PATH_MAX]) {
    std::string local_path;
    if (!mix_build_local_readlink_path(req, remote_path, &local_path)
        || local_path.size() >= PATH_MAX) {
        return false;
    }
    memcpy(resolved, local_path.c_str(), local_path.size() + 1);
    return true;
}

/**
 * 路径改写要求调用方原缓冲区至少容纳目标绝对路径：相对路径（如 base.apk）和来自
 * /proc/self/fd 展开的路径长度不可靠，盲写会破坏目标进程栈；这类情况改用 ADDFD 或失败关闭。
 */
__attribute__((visibility("hidden")))
static int mix_hidden_fd_kind(const char *value) {
    if (value == nullptr || *value < '0' || *value > '9') {
        return 0;
    }
    char *end = nullptr;
    long fd = strtol(value, &end, 10);
    if (end == value || (end != nullptr && *end != '\0' && *end != '/')) {
        return 0;
    }
    if (mix_seccomp_fd > 0 && fd == static_cast<long>(mix_seccomp_fd)) {
        return 2;
    }
    if (mix_proc_fd_apk_fd >= 0 && fd == static_cast<long>(mix_proc_fd_apk_fd)) {
        return 2;
    }
    return 0;
}

// 返回：1=监听线程 task 路径；2=seccomp/常驻 APK fd；3=隐藏 fd 的 fdinfo；0=不隐藏。
__attribute__((visibility("hidden")))
static int mix_hidden_proc_kind(const char *path) {
    if (path == nullptr || strncmp(path, "/proc/", 6) != 0) {
        return 0;
    }
    const char *p = path + 6;
    const char *slash = strchr(p, '/');
    if (slash == nullptr) {
        return 0;
    }
    size_t comp_len = static_cast<size_t>(slash - p);
    bool self_comp = false;
    if (comp_len == 4 && strncmp(p, "self", 4) == 0) {
        self_comp = true;
    } else if (comp_len == 11 && strncmp(p, "thread-self", 11) == 0) {
        self_comp = true;
    } else if (comp_len > 0 && comp_len < 16) {
        char tmp[16] = {};
        memcpy(tmp, p, comp_len);
        char *end = nullptr;
        long v = strtol(tmp, &end, 10);
        if (end != nullptr && *end == '\0'
            && (v == static_cast<long>(getpid()) || (mix_listener_tid > 0 && v == static_cast<long>(mix_listener_tid)))) {
            self_comp = true;
        }
    }
    if (!self_comp) {
        return 0;
    }
    p = slash + 1;
    if (strncmp(p, "task/", 5) == 0) {
        p += 5;
        char *end = nullptr;
        long tid = strtol(p, &end, 10);
        if (end != p) {
            if (mix_listener_tid > 0 && tid == static_cast<long>(mix_listener_tid)) {
                return 1;
            }
            if (*end == '/') {
                const char *rest = end + 1;
                if (strncmp(rest, "fd/", 3) == 0 && mix_hidden_fd_kind(rest + 3) == 2) {
                    return 2;
                }
                if (strncmp(rest, "fdinfo/", 7) == 0 && mix_hidden_fd_kind(rest + 7) == 2) {
                    return 3;
                }
            }
        }
        return 0;
    }
    if (strncmp(p, "fd/", 3) == 0 && mix_hidden_fd_kind(p + 3) == 2) {
        return 2;
    }
    if (strncmp(p, "fdinfo/", 7) == 0 && mix_hidden_fd_kind(p + 7) == 2) {
        return 3;
    }
    return 0;
}

__attribute__((visibility("hidden")))
static void mix_log_hidden_access(const char *kind, const char *path) {
    static int hidden_logs = 0;
    if (hidden_logs >= 24) {
        return;
    }
    hidden_logs++;
    char detail[320] = {};
    snprintf(detail, sizeof(detail), "kind=%s path=%s pid=%d",
             kind, path != nullptr ? path : "?", static_cast<int>(getpid()));
    mix_native_log_line("HideDiag", detail);
}

__attribute__((visibility("hidden")))
static bool mix_can_rewrite_remote_path(const char *raw_path) {
    return raw_path != nullptr && raw_path[0] == '/'
           && strlen(raw_path) >= strlen(mix_target);
}

__attribute__((visibility("hidden")))
static bool mix_write_remote_path(struct seccomp_notif *req) {
    auto remote_path = reinterpret_cast<void *>(req->data.args[1]);
    if (remote_path == nullptr) {
        return false;
    }
    size_t size = strlen(mix_target) + 1;
    return mix_process_write(static_cast<pid_t>(req->pid), remote_path, mix_target, size) == static_cast<ssize_t>(size);
}

__attribute__((visibility("hidden")))
static bool mix_stat_path(const char *path, struct stat *stat_buf) {
    return syscall(__NR_newfstatat, AT_FDCWD, path, stat_buf, 0, SECMAGIC) == 0;
}

__attribute__((visibility("hidden")))
static bool mix_statx_path(const char *path, int flags, unsigned int mask, struct statx *statx_buf) {
    return syscall(__NR_statx, AT_FDCWD, path, flags, mask, statx_buf, SECMAGIC) == 0;
}

__attribute__((visibility("hidden")))
static void mix_apply_source_metadata(struct stat *stat_buf) {
    struct stat source_stat = {};
    if (!mix_stat_path(mix_source, &source_stat)) {
        return;
    }

    stat_buf->st_mode = (stat_buf->st_mode & ~MIX_STAT_PERMISSION_MASK)
                        | (source_stat.st_mode & MIX_STAT_PERMISSION_MASK);
    stat_buf->st_uid = source_stat.st_uid;
    stat_buf->st_gid = source_stat.st_gid;
}

__attribute__((visibility("hidden")))
static void mix_apply_source_metadata(struct statx *statx_buf) {
    struct stat source_stat = {};
    if (!mix_stat_path(mix_source, &source_stat)) {
        return;
    }

    statx_buf->stx_mode = static_cast<__u16>((statx_buf->stx_mode & ~MIX_STAT_PERMISSION_MASK)
                                            | (source_stat.st_mode & MIX_STAT_PERMISSION_MASK));
    statx_buf->stx_uid = static_cast<__u32>(source_stat.st_uid);
    statx_buf->stx_gid = static_cast<__u32>(source_stat.st_gid);
    statx_buf->stx_mask |= STATX_MODE;
    statx_buf->stx_mask |= STATX_UID;
    statx_buf->stx_mask |= STATX_GID;
}

__attribute__((visibility("hidden")))
static bool mix_is_same_inode(const char *path, const char *expected_path) {
    struct stat path_stat = {};
    struct stat expected_stat = {};
    if (!mix_stat_path(path, &path_stat)) {
        return false;
    }
    if (!mix_stat_path(expected_path, &expected_stat)) {
        return false;
    }
    return path_stat.st_dev == expected_stat.st_dev && path_stat.st_ino == expected_stat.st_ino;
}

__attribute__((visibility("hidden")))
static bool mix_is_source_inode(const char *path) {
    return mix_is_same_inode(path, mix_source);
}

__attribute__((visibility("hidden")))
static bool mix_is_fd_inode(struct seccomp_notif *req, const char *expected_path) {
    int fd = static_cast<int>(req->data.args[0]);
    std::string fd_path;
    if (fd == AT_FDCWD) {
        fd_path = "/proc/" + std::to_string(req->pid) + "/cwd";
    } else if (fd >= 0) {
        fd_path = "/proc/" + std::to_string(req->pid) + "/fd/" + std::to_string(fd);
    } else {
        return false;
    }

    return mix_is_same_inode(fd_path.c_str(), expected_path);
}

__attribute__((visibility("hidden")))
static bool mix_parse_proc_fd_path(const std::string &path, pid_t pid, int *fd) {
    std::string prefixes[] = {
            "/proc/self/fd/",
            "/proc/" + std::to_string(pid) + "/fd/",
    };

    for (const std::string &prefix : prefixes) {
        if (path.compare(0, prefix.size(), prefix) != 0) {
            continue;
        }
        const char *value = path.c_str() + prefix.size();
        if (*value == '\0') {
            return false;
        }
        char *end = nullptr;
        long parsed = strtol(value, &end, 10);
        if (*end == '\0' && parsed >= 0 && parsed <= INT_MAX) {
            *fd = static_cast<int>(parsed);
            return true;
        }
    }
    return false;
}

__attribute__((visibility("hidden")))
static bool mix_is_tracked_proc_fd_path(struct seccomp_notif *req, const char *path) {
    int fd = -1;
    return mix_parse_proc_fd_path(path, static_cast<pid_t>(req->pid), &fd)
           && mix_is_tracked_apk_fd(static_cast<pid_t>(req->pid), fd);
}

__attribute__((visibility("hidden")))
static bool mix_is_target_fd(struct seccomp_notif *req, int fd) {
    if (fd < 0) {
        return false;
    }
    if (mix_is_tracked_apk_fd(static_cast<pid_t>(req->pid), fd)) {
        return true;
    }

    std::string fd_path = "/proc/" + std::to_string(req->pid) + "/fd/" + std::to_string(fd);
    return mix_is_same_inode(fd_path.c_str(), mix_target);
}

__attribute__((visibility("hidden")))
static bool mix_path_should_operate_source_fd(struct seccomp_notif *req, const char *path,
                                              int dirfd, int flags, bool *fd_target) {
    if (fd_target != nullptr) {
        *fd_target = false;
    }
    if (path == nullptr) {
        return false;
    }
    if (path[0] == '\0' && (flags & AT_EMPTY_PATH) != 0) {
        bool target_fd = mix_is_target_fd(req, dirfd);
        if (target_fd && fd_target != nullptr) {
            *fd_target = true;
        }
        return target_fd;
    }
    int fd = -1;
    if (mix_parse_proc_fd_path(path, static_cast<pid_t>(req->pid), &fd)
        && mix_is_target_fd(req, fd)) {
        if (fd_target != nullptr) {
            *fd_target = true;
        }
        return true;
    }
    return strcmp(path, mix_target) == 0;
}

__attribute__((visibility("hidden")))
static int mix_open_source_fd() {
    return static_cast<int>(syscall(__NR_openat, AT_FDCWD, mix_source,
                                    O_RDONLY | O_CLOEXEC, 0, SECMAGIC));
}

__attribute__((visibility("hidden")))
static long mix_faccess_source_fd(int source_fd, int mode, int flags, bool has_flags) {
    if (has_flags) {
        long result = syscall(__NR_faccessat2, source_fd, "", mode,
                              flags | AT_EMPTY_PATH, SECMAGIC);
        if (result >= 0 || (errno != ENOSYS && errno != EINVAL)) {
            return result;
        }

        if (flags != 0) {
            return result;
        }
    }

    std::string source_fd_path = "/proc/self/fd/" + std::to_string(source_fd);
    return syscall(__NR_faccessat, AT_FDCWD, source_fd_path.c_str(), mode, 0, SECMAGIC);
}

__attribute__((visibility("hidden")))
static void mix_send_syscall_result(struct seccomp_notif *req, int64_t value, int error) {
    struct seccomp_notif_resp resp = {};
    resp.id = req->id;
    resp.val = value;
    resp.error = error;
    resp.flags = 0;
    ioctl(mix_seccomp_fd, SECCOMP_IOCTL_NOTIF_SEND, &resp);
}

__attribute__((visibility("hidden")))
static bool mix_replace_status_line(std::string *content, const char *prefix, const char *replacement) {
    size_t pos = content->find(prefix);
    if (pos == std::string::npos) {
        return false;
    }

    size_t end = content->find('\n', pos);
    if (end == std::string::npos) {
        end = content->size();
    }
    content->replace(pos, end - pos, replacement);
    return true;
}

__attribute__((visibility("hidden")))
static bool mix_build_sanitized_status(const std::string &status_path, std::string *content) {
    int status_fd = static_cast<int>(syscall(__NR_openat, AT_FDCWD, status_path.c_str(),
                                             O_RDONLY | O_CLOEXEC, 0, SECMAGIC));
    if (status_fd < 0) {
        return false;
    }

    content->clear();
    char buffer[4096] = {};
    while (true) {
        ssize_t read_size = syscall(__NR_read, status_fd, buffer, sizeof(buffer), SECMAGIC);
        if (read_size < 0) {
            int saved_errno = errno;
            mix_close_fd(status_fd);
            errno = saved_errno;
            return false;
        }
        if (read_size == 0) {
            break;
        }
        content->append(buffer, static_cast<size_t>(read_size));
    }
    mix_close_fd(status_fd);

    mix_replace_status_line(content, "NoNewPrivs:", mix_baseline_nonewprivs_line.c_str());
    mix_replace_status_line(content, "TracerPid:", "TracerPid:\t0");
    mix_replace_status_line(content, "Seccomp:", mix_baseline_seccomp_line.c_str());
    mix_replace_status_line(content, "Seccomp_filters:", mix_baseline_seccomp_filters_line.c_str());
    if (mix_listener_tid > 0) {
        // 监听线程已从 /proc/self/task 枚举中隐藏，Threads 同步减 1 保持自洽。
        size_t pos = content->find("Threads:");
        if (pos != std::string::npos) {
            size_t end = content->find('\n', pos);
            if (end == std::string::npos) {
                end = content->size();
            }
            const char *value = content->c_str() + pos + strlen("Threads:");
            while (*value == ' ' || *value == '\t') {
                value++;
            }
            int threads = atoi(value);
            if (threads > 1) {
                char replacement[64] = {};
                snprintf(replacement, sizeof(replacement), "Threads:\t%d", threads - 1);
                content->replace(pos, end - pos, replacement);
            }
        }
    }
    if (!mix_baseline_sigcgt_line.empty()) {
        mix_replace_status_line(content, "SigCgt:", mix_baseline_sigcgt_line.c_str());
    }
    if (!mix_baseline_sigign_line.empty()) {
        mix_replace_status_line(content, "SigIgn:", mix_baseline_sigign_line.c_str());
    }
    if (!mix_baseline_sigblk_line.empty()) {
        mix_replace_status_line(content, "SigBlk:", mix_baseline_sigblk_line.c_str());
    }
    return true;
}

__attribute__((visibility("hidden")))
static bool mix_is_decimal_segment(const std::string &path, size_t begin, size_t end) {
    if (begin >= end || end > path.size()) {
        return false;
    }
    for (size_t i = begin; i < end; i++) {
        if (path[i] < '0' || path[i] > '9') {
            return false;
        }
    }
    return true;
}

__attribute__((visibility("hidden")))
static bool mix_is_proc_named_path(const std::string &path, const char *name) {
    std::string self_path = std::string("/proc/self/") + name;
    std::string thread_self_path = std::string("/proc/thread-self/") + name;
    if (path == self_path || path == thread_self_path) {
        return true;
    }

    const char proc_prefix[] = "/proc/";
    if (path.compare(0, strlen(proc_prefix), proc_prefix) != 0) {
        return false;
    }
    std::string suffix = std::string("/") + name;
    if (path.size() < strlen(proc_prefix) + 1 + suffix.size()) {
        return false;
    }

    size_t pos = strlen(proc_prefix);
    size_t pid_end = path.find('/', pos);
    if (pid_end == std::string::npos) {
        return false;
    }
    if (!mix_is_decimal_segment(path, pos, pid_end)) {
        return false;
    }
    if (path.compare(pid_end, suffix.size(), suffix) == 0
        && pid_end + suffix.size() == path.size()) {
        return true;
    }

    const char task_part[] = "/task/";
    if (path.compare(pid_end, strlen(task_part), task_part) != 0) {
        return false;
    }
    size_t tid_pos = pid_end + strlen(task_part);
    size_t tid_end = path.find('/', tid_pos);
    if (tid_end == std::string::npos) {
        return false;
    }
    if (!mix_is_decimal_segment(path, tid_pos, tid_end)) {
        return false;
    }
    return path.compare(tid_end, suffix.size(), suffix) == 0
           && tid_end + suffix.size() == path.size();
}

__attribute__((visibility("hidden")))
static bool mix_is_proc_status_path(const std::string &path) {
    return mix_is_proc_named_path(path, "status");
}

__attribute__((visibility("hidden")))
static bool mix_is_proc_maps_path(const std::string &path) {
    return mix_is_proc_named_path(path, "maps");
}

__attribute__((visibility("hidden")))
static bool mix_is_proc_smaps_path(const std::string &path) {
    return mix_is_proc_named_path(path, "smaps");
}

enum MixProcReadKind {
    MIX_PROC_READ_NONE = 0,
    MIX_PROC_READ_STATUS,
    MIX_PROC_READ_MAPS,
    MIX_PROC_READ_SMAPS,
};

__attribute__((visibility("hidden")))
static MixProcReadKind mix_proc_read_kind_from_path(const std::string &path) {
    if (mix_is_proc_status_path(path)) {
        return MIX_PROC_READ_STATUS;
    }
    if (mix_is_proc_maps_path(path)) {
        return MIX_PROC_READ_MAPS;
    }
    if (mix_is_proc_smaps_path(path)) {
        return MIX_PROC_READ_SMAPS;
    }
    return MIX_PROC_READ_NONE;
}

__attribute__((visibility("hidden")))
static const char *mix_proc_read_kind_name(MixProcReadKind kind) {
    switch (kind) {
        case MIX_PROC_READ_STATUS:
            return "status";
        case MIX_PROC_READ_MAPS:
            return "maps";
        case MIX_PROC_READ_SMAPS:
            return "smaps";
        default:
            return "";
    }
}

__attribute__((visibility("hidden")))
static bool mix_readlink_path(const std::string &path, std::string *link_path) {
    char link_value[PATH_MAX] = {};
    ssize_t link_size = syscall(__NR_readlinkat, AT_FDCWD, path.c_str(),
                                link_value, sizeof(link_value) - 1, SECMAGIC);
    if (link_size < 0) {
        return false;
    }
    link_value[link_size] = '\0';
    *link_path = link_value;
    return true;
}

__attribute__((visibility("hidden")))
static bool mix_read_raw_file(const std::string &path, std::string *content) {
    int fd = static_cast<int>(syscall(__NR_openat, AT_FDCWD, path.c_str(),
                                      O_RDONLY | O_CLOEXEC, 0, SECMAGIC));
    if (fd < 0) {
        return false;
    }

    content->clear();
    char buffer[1024] = {};
    while (true) {
        ssize_t read_size = syscall(__NR_read, fd, buffer, sizeof(buffer), SECMAGIC);
        if (read_size < 0) {
            int saved_errno = errno;
            mix_close_fd(fd);
            errno = saved_errno;
            return false;
        }
        if (read_size == 0) {
            break;
        }
        content->append(buffer, static_cast<size_t>(read_size));
    }
    mix_close_fd(fd);
    return true;
}

struct MixProcMapEntry {
    bool valid;
    std::string perms;
    unsigned long long dev_major;
    unsigned long long dev_minor;
    unsigned long long inode;
    size_t path_pos;
    size_t path_len;
    std::string path;
};

__attribute__((visibility("hidden")))
static bool mix_is_space_char(char value) {
    return value == ' ' || value == '\t';
}

__attribute__((visibility("hidden")))
static bool mix_take_token(const std::string &line, size_t *pos, size_t *begin, size_t *end) {
    while (*pos < line.size() && mix_is_space_char(line[*pos])) {
        (*pos)++;
    }
    if (*pos >= line.size()) {
        return false;
    }

    *begin = *pos;
    while (*pos < line.size() && !mix_is_space_char(line[*pos])) {
        (*pos)++;
    }
    *end = *pos;
    return *end > *begin;
}

__attribute__((visibility("hidden")))
static bool mix_is_hex_char(char value) {
    return (value >= '0' && value <= '9')
           || (value >= 'a' && value <= 'f')
           || (value >= 'A' && value <= 'F');
}

__attribute__((visibility("hidden")))
static bool mix_is_maps_address_range(const std::string &token) {
    size_t dash = token.find('-');
    if (dash == std::string::npos || dash == 0 || dash + 1 >= token.size()) {
        return false;
    }
    for (size_t i = 0; i < token.size(); i++) {
        if (i == dash) {
            continue;
        }
        if (!mix_is_hex_char(token[i])) {
            return false;
        }
    }
    return true;
}

__attribute__((visibility("hidden")))
static bool mix_parse_unsigned_token(const std::string &token, int base,
                                     unsigned long long *value) {
    if (token.empty()) {
        return false;
    }
    errno = 0;
    char *end = nullptr;
    unsigned long long parsed = strtoull(token.c_str(), &end, base);
    if (errno != 0 || end == token.c_str() || *end != '\0') {
        return false;
    }
    *value = parsed;
    return true;
}

__attribute__((visibility("hidden")))
static bool mix_parse_proc_maps_dev(const std::string &token,
                                    unsigned long long *dev_major,
                                    unsigned long long *dev_minor) {
    size_t colon = token.find(':');
    if (colon == std::string::npos || colon == 0 || colon + 1 >= token.size()) {
        return false;
    }

    std::string major_token = token.substr(0, colon);
    std::string minor_token = token.substr(colon + 1);
    return mix_parse_unsigned_token(major_token, 16, dev_major)
           && mix_parse_unsigned_token(minor_token, 16, dev_minor);
}

__attribute__((visibility("hidden")))
static bool mix_parse_proc_map_entry(const std::string &line, MixProcMapEntry *entry) {
    MixProcMapEntry parsed = {};
    parsed.path_pos = std::string::npos;

    size_t pos = 0;
    size_t begin = 0;
    size_t end = 0;
    if (!mix_take_token(line, &pos, &begin, &end)) {
        return false;
    }
    std::string address = line.substr(begin, end - begin);
    if (!mix_is_maps_address_range(address)) {
        return false;
    }

    if (!mix_take_token(line, &pos, &begin, &end)) {
        return false;
    }
    parsed.perms = line.substr(begin, end - begin);
    if (parsed.perms.size() < 4) {
        return false;
    }

    if (!mix_take_token(line, &pos, &begin, &end)) {
        return false;
    }

    if (!mix_take_token(line, &pos, &begin, &end)) {
        return false;
    }
    std::string dev = line.substr(begin, end - begin);
    if (!mix_parse_proc_maps_dev(dev, &parsed.dev_major, &parsed.dev_minor)) {
        return false;
    }

    if (!mix_take_token(line, &pos, &begin, &end)) {
        return false;
    }
    std::string inode = line.substr(begin, end - begin);
    if (!mix_parse_unsigned_token(inode, 10, &parsed.inode)) {
        return false;
    }

    while (pos < line.size() && mix_is_space_char(line[pos])) {
        pos++;
    }
    parsed.path_pos = pos;
    if (pos < line.size()) {
        parsed.path_len = line.size() - pos;
        parsed.path = line.substr(pos);
    } else {
        parsed.path_len = 0;
    }

    parsed.valid = true;
    *entry = parsed;
    return true;
}

__attribute__((visibility("hidden")))
static bool mix_proc_map_has_rwxp(const MixProcMapEntry &entry) {
    return entry.perms.size() >= 4
           && entry.perms[0] == 'r'
           && entry.perms[1] == 'w'
           && entry.perms[2] == 'x'
           && entry.perms[3] == 'p';
}

__attribute__((visibility("hidden")))
static std::string mix_normalize_proc_map_path(const std::string &path) {
    const char deleted_suffix[] = " (deleted)";
    std::string normalized = path;
    size_t suffix_size = strlen(deleted_suffix);
    while (normalized.size() > suffix_size
           && normalized.compare(normalized.size() - suffix_size,
                                 suffix_size, deleted_suffix) == 0) {
        normalized.erase(normalized.size() - suffix_size);
    }
    return normalized;
}

__attribute__((visibility("hidden")))
static bool mix_proc_map_entry_same_inode(const MixProcMapEntry &entry,
                                          const struct stat *expected_stat) {
    if (expected_stat == nullptr || entry.inode == 0) {
        return false;
    }
    return entry.inode == static_cast<unsigned long long>(expected_stat->st_ino)
           && entry.dev_major == static_cast<unsigned long long>(major(expected_stat->st_dev))
           && entry.dev_minor == static_cast<unsigned long long>(minor(expected_stat->st_dev));
}

__attribute__((visibility("hidden")))
static bool mix_proc_map_entry_matches_path(const MixProcMapEntry &entry,
                                            const char *expected_path,
                                            const struct stat *expected_stat) {
    if (expected_path == nullptr) {
        return false;
    }
    if (!entry.path.empty()
        && mix_normalize_proc_map_path(entry.path) == expected_path) {
        return true;
    }
    return mix_proc_map_entry_same_inode(entry, expected_stat);
}

__attribute__((visibility("hidden")))
static void mix_append_proc_map_entry_with_source_path(std::string *result,
                                                       const std::string &header,
                                                       bool has_newline) {
    MixProcMapEntry entry = {};
    if (!mix_parse_proc_map_entry(header, &entry)) {
        result->append(header);
    } else if (entry.path_len > 0) {
        std::string patched = header;
        patched.replace(entry.path_pos, entry.path_len, mix_source);
        result->append(patched);
    } else {
        result->append(header);
        result->push_back(' ');
        result->append(mix_source);
    }

    if (has_newline) {
        result->push_back('\n');
    }
}

__attribute__((visibility("hidden")))
static bool mix_is_fpa_private_map_path(const std::string &path) {
    if (path.empty()) {
        return false;
    }
    std::string normalized = mix_normalize_proc_map_path(path);
    if (normalized.empty() || normalized[0] != '/') {
        return false;
    }

    // FPA 的 core.so/hook_core.so 会解包到 target APK 所在缓存目录，
    // 文件名带 pid 且加载后立即删除。壳扫描 maps 时看到这些库或
    // "(deleted)" 映射会直接判定被注入，因此在返回给目标的 maps 里隐藏。
    if (mix_target != nullptr) {
        std::string target_path(mix_target);
        size_t slash = target_path.rfind('/');
        if (slash != std::string::npos && slash > 0) {
            std::string cache_dir = target_path.substr(0, slash);
            if (normalized.size() > cache_dir.size()
                && normalized.compare(0, cache_dir.size(), cache_dir) == 0
                && normalized[cache_dir.size()] == '/'
                && normalized != target_path) {
                return true;
            }
        }
    }

    const char *leaf = strrchr(normalized.c_str(), '/');
    leaf = leaf == nullptr ? normalized.c_str() : leaf + 1;
    return strstr(leaf, "hook_core") != nullptr
           || strstr(leaf, "core.so-") != nullptr
           || strstr(leaf, "libfpacore") != nullptr
           || strstr(leaf, "libfpa.so") != nullptr
           || strstr(leaf, "liblsplant") != nullptr
           || strstr(leaf, "libpine") != nullptr
           || strstr(leaf, "libdobby") != nullptr;
}

__attribute__((visibility("hidden")))
static void mix_sanitize_proc_maps_content(std::string *content, bool smaps) {
    struct stat source_stat = {};
    struct stat target_stat = {};
    bool has_source_stat = mix_stat_path(mix_source, &source_stat);
    bool has_target_stat = mix_stat_path(mix_target, &target_stat);
    const struct stat *source_stat_ptr = has_source_stat ? &source_stat : nullptr;
    const struct stat *target_stat_ptr = has_target_stat ? &target_stat : nullptr;

    std::string result;
    result.reserve(content->size());
    size_t pos = 0;
    while (pos < content->size()) {
        size_t line_end = content->find('\n', pos);
        bool has_newline = line_end != std::string::npos;
        size_t header_end = has_newline ? line_end : content->size();
        size_t next = has_newline ? line_end + 1 : content->size();
        std::string header = content->substr(pos, header_end - pos);

        MixProcMapEntry entry = {};
        if (!mix_parse_proc_map_entry(header, &entry)) {
            result.append(content->data() + pos, next - pos);
            pos = next;
            continue;
        }

        size_t block_end = next;
        if (smaps) {
            while (block_end < content->size()) {
                size_t detail_end = content->find('\n', block_end);
                size_t detail_line_end = detail_end == std::string::npos
                                         ? content->size()
                                         : detail_end;
                std::string detail = content->substr(block_end, detail_line_end - block_end);
                MixProcMapEntry detail_entry = {};
                if (mix_parse_proc_map_entry(detail, &detail_entry)) {
                    break;
                }
                block_end = detail_end == std::string::npos ? content->size() : detail_end + 1;
            }
        }

        bool is_target_entry = mix_proc_map_entry_matches_path(entry, mix_target, target_stat_ptr);
        bool remove_entry = mix_proc_map_has_rwxp(entry)
                            || mix_proc_map_entry_matches_path(entry, mix_source, source_stat_ptr)
                            || (!is_target_entry && mix_is_fpa_private_map_path(entry.path));
        if (!remove_entry) {
            bool replace_path = is_target_entry;
            if (replace_path) {
                mix_append_proc_map_entry_with_source_path(&result, header, has_newline);
                if (smaps && block_end > next) {
                    result.append(content->data() + next, block_end - next);
                }
            } else {
                result.append(content->data() + pos, block_end - pos);
            }
        }

        pos = block_end;
    }

    content->swap(result);
}

__attribute__((visibility("hidden")))
static bool mix_build_sanitized_proc_maps(const std::string &path, bool smaps,
                                          std::string *content) {
    if (!mix_read_raw_file(path, content)) {
        return false;
    }
    mix_sanitize_proc_maps_content(content, smaps);
    return true;
}

__attribute__((visibility("hidden")))
static bool mix_read_tgid(pid_t tid, pid_t *tgid) {
    std::string status_content;
    std::string status_path = "/proc/" + std::to_string(tid) + "/status";
    if (!mix_read_raw_file(status_path, &status_content)) {
        return false;
    }

    std::string tgid_line;
    if (!mix_read_status_line(status_content, "Tgid:", &tgid_line)) {
        return false;
    }

    const char *value = tgid_line.c_str() + strlen("Tgid:");
    while (*value == ' ' || *value == '\t') {
        value++;
    }
    int parsed = atoi(value);
    if (parsed <= 0) {
        return false;
    }

    *tgid = static_cast<pid_t>(parsed);
    return true;
}

__attribute__((visibility("hidden")))
static bool mix_get_proc_read_fd_path(struct seccomp_notif *req, std::string *proc_path,
                                      MixProcReadKind *kind) {
    int fd = static_cast<int>(req->data.args[0]);
    if (fd < 0) {
        return false;
    }

    pid_t tid = static_cast<pid_t>(req->pid);
    std::string fd_name = std::to_string(fd);
    std::string link_path;
    std::string fd_path = "/proc/" + std::to_string(tid) + "/fd/" + fd_name;
    if (!mix_readlink_path(fd_path, &link_path)) {
        pid_t tgid = 0;
        if (!mix_read_tgid(tid, &tgid)) {
            return false;
        }

        fd_path = "/proc/" + std::to_string(tgid) + "/task/" + std::to_string(tid) + "/fd/" + fd_name;
        if (!mix_readlink_path(fd_path, &link_path)) {
            fd_path = "/proc/" + std::to_string(tgid) + "/fd/" + fd_name;
            if (!mix_readlink_path(fd_path, &link_path)) {
                return false;
            }
        }
    }

    MixProcReadKind read_kind = mix_proc_read_kind_from_path(link_path);
    if (read_kind == MIX_PROC_READ_NONE) {
        return false;
    }

    std::string self_path = std::string("/proc/self/") + mix_proc_read_kind_name(read_kind);
    std::string thread_self_path = std::string("/proc/thread-self/") + mix_proc_read_kind_name(read_kind);
    if (link_path == self_path || link_path == thread_self_path) {
        *proc_path = "/proc/" + std::to_string(req->pid) + "/" + mix_proc_read_kind_name(read_kind);
    } else {
        *proc_path = link_path;
    }
    *kind = read_kind;
    return true;
}

__attribute__((visibility("hidden")))
static bool mix_build_sanitized_proc_read(const std::string &path, MixProcReadKind kind,
                                          std::string *content) {
    if (kind == MIX_PROC_READ_STATUS) {
        return mix_build_sanitized_status(path, content);
    }
    if (kind == MIX_PROC_READ_MAPS) {
        return mix_build_sanitized_proc_maps(path, false, content);
    }
    if (kind == MIX_PROC_READ_SMAPS) {
        return mix_build_sanitized_proc_maps(path, true, content);
    }
    return false;
}

static std::string mix_proc_read_offset_key(pid_t pid, int fd);

__attribute__((visibility("hidden")))
static void mix_track_proc_read_fd(pid_t pid, int fd, const std::string &path,
                                   MixProcReadKind kind) {
    if (fd < 0 || kind == MIX_PROC_READ_NONE) {
        return;
    }

    std::string key = mix_proc_read_offset_key(pid, fd);
    pthread_mutex_lock(&mix_proc_read_lock);
    mix_proc_read_fd_paths[key] = path;
    mix_proc_read_fd_kinds[key] = static_cast<int>(kind);
    mix_proc_read_checked_fds[key] = true;
    mix_proc_read_offsets.erase(key);
    mix_proc_read_contents.erase(key);
    pthread_mutex_unlock(&mix_proc_read_lock);
}

__attribute__((visibility("hidden")))
static bool mix_get_tracked_proc_read_fd(pid_t pid, int fd, std::string *path,
                                         MixProcReadKind *kind) {
    if (fd < 0) {
        return false;
    }

    std::string key = mix_proc_read_offset_key(pid, fd);
    pthread_mutex_lock(&mix_proc_read_lock);
    auto path_it = mix_proc_read_fd_paths.find(key);
    auto kind_it = mix_proc_read_fd_kinds.find(key);
    if (path_it == mix_proc_read_fd_paths.end()
        || kind_it == mix_proc_read_fd_kinds.end()) {
        pthread_mutex_unlock(&mix_proc_read_lock);
        return false;
    }
    *path = path_it->second;
    *kind = static_cast<MixProcReadKind>(kind_it->second);
    pthread_mutex_unlock(&mix_proc_read_lock);
    return *kind != MIX_PROC_READ_NONE;
}

__attribute__((visibility("hidden")))
static void mix_untrack_proc_read_fd(pid_t pid, int fd) {
    if (fd < 0) {
        return;
    }

    std::string key = mix_proc_read_offset_key(pid, fd);
    pthread_mutex_lock(&mix_proc_read_lock);
    mix_proc_read_offsets.erase(key);
    mix_proc_read_contents.erase(key);
    mix_proc_read_fd_paths.erase(key);
    mix_proc_read_fd_kinds.erase(key);
    mix_proc_read_checked_fds.erase(key);
    pthread_mutex_unlock(&mix_proc_read_lock);
}

__attribute__((visibility("hidden")))
static bool mix_try_track_proc_read_fd_from_read(struct seccomp_notif *req, std::string *path,
                                                MixProcReadKind *kind) {
    int fd = static_cast<int>(req->data.args[0]);
    if (fd < 0) {
        return false;
    }

    std::string key = mix_proc_read_offset_key(static_cast<pid_t>(req->pid), fd);
    pthread_mutex_lock(&mix_proc_read_lock);
    bool checked = mix_proc_read_checked_fds.find(key) != mix_proc_read_checked_fds.end();
    pthread_mutex_unlock(&mix_proc_read_lock);
    if (checked) {
        return false;
    }

    std::string proc_path;
    MixProcReadKind proc_kind = MIX_PROC_READ_NONE;
    bool matched = mix_get_proc_read_fd_path(req, &proc_path, &proc_kind);

    if (matched) {
        mix_track_proc_read_fd(static_cast<pid_t>(req->pid), fd, proc_path, proc_kind);
        *path = proc_path;
        *kind = proc_kind;
        return true;
    }

    pthread_mutex_lock(&mix_proc_read_lock);
    mix_proc_read_checked_fds[key] = true;
    pthread_mutex_unlock(&mix_proc_read_lock);
    return false;
}

__attribute__((visibility("hidden")))
static bool mix_handle_proc_read_redirect(struct seccomp_notif *req) {
    std::string proc_path;
    MixProcReadKind kind = MIX_PROC_READ_NONE;
    int fd = static_cast<int>(req->data.args[0]);
    if (!mix_get_tracked_proc_read_fd(static_cast<pid_t>(req->pid), fd, &proc_path, &kind)
        && !mix_try_track_proc_read_fd_from_read(req, &proc_path, &kind)) {
        return false;
    }

    size_t request_size = static_cast<size_t>(req->data.args[2]);
    auto remote_buffer = reinterpret_cast<void *>(req->data.args[1]);
    if (remote_buffer == nullptr) {
        mix_send_syscall_result(req, 0, -EFAULT);
        return true;
    }
    if (request_size == 0) {
        mix_send_syscall_result(req, 0, 0);
        return true;
    }

    std::string offset_key = mix_proc_read_offset_key(static_cast<pid_t>(req->pid),
                                                      fd);
    bool need_build = false;
    pthread_mutex_lock(&mix_proc_read_lock);
    need_build = mix_proc_read_contents.find(offset_key) == mix_proc_read_contents.end();
    pthread_mutex_unlock(&mix_proc_read_lock);

    if (need_build) {
        std::string built_content;
        if (!mix_build_sanitized_proc_read(proc_path, kind, &built_content)) {
            return false;
        }
        pthread_mutex_lock(&mix_proc_read_lock);
        if (mix_proc_read_contents.find(offset_key) == mix_proc_read_contents.end()) {
            mix_proc_read_contents[offset_key] = built_content;
        }
        pthread_mutex_unlock(&mix_proc_read_lock);
    }

    std::string chunk;
    size_t offset = 0;
    size_t read_size = 0;
    pthread_mutex_lock(&mix_proc_read_lock);
    auto content_it = mix_proc_read_contents.find(offset_key);
    if (content_it == mix_proc_read_contents.end()) {
        pthread_mutex_unlock(&mix_proc_read_lock);
        return false;
    }
    offset = mix_proc_read_offsets[offset_key];
    const std::string &content = content_it->second;
    if (offset >= content.size()) {
        pthread_mutex_unlock(&mix_proc_read_lock);
        mix_send_syscall_result(req, 0, 0);
        return true;
    }

    read_size = content.size() - offset;
    if (read_size > request_size) {
        read_size = request_size;
    }
    chunk.assign(content.data() + offset, read_size);
    pthread_mutex_unlock(&mix_proc_read_lock);

    if (mix_process_write(static_cast<pid_t>(req->pid), remote_buffer,
                          chunk.data(), read_size) != static_cast<ssize_t>(read_size)) {
        mix_send_syscall_result(req, 0, -EFAULT);
        return true;
    }

    pthread_mutex_lock(&mix_proc_read_lock);
    mix_proc_read_offsets[offset_key] = offset + read_size;
    pthread_mutex_unlock(&mix_proc_read_lock);
    mix_send_syscall_result(req, static_cast<int64_t>(read_size), 0);
    return true;
}

__attribute__((visibility("hidden")))
static std::string mix_proc_read_offset_key(pid_t pid, int fd) {
    return std::to_string(pid) + ":" + std::to_string(fd);
}

__attribute__((visibility("hidden")))
static void mix_clear_proc_read_offset(struct seccomp_notif *req) {
    int fd = static_cast<int>(req->data.args[0]);
    if (fd < 0) {
        return;
    }

    mix_untrack_proc_read_fd(static_cast<pid_t>(req->pid), fd);
    mix_untrack_apk_fd(static_cast<pid_t>(req->pid), fd);
}

__attribute__((visibility("hidden")))
static bool mix_get_sanitized_proc_content(struct seccomp_notif *req,
                                           std::string *out_content) {
    int fd = static_cast<int>(req->data.args[0]);
    std::string proc_path;
    MixProcReadKind kind = MIX_PROC_READ_NONE;
    if (!mix_get_tracked_proc_read_fd(static_cast<pid_t>(req->pid), fd, &proc_path, &kind)
        && !mix_try_track_proc_read_fd_from_read(req, &proc_path, &kind)) {
        return false;
    }
    if (kind == MIX_PROC_READ_NONE) {
        return false;
    }

    std::string offset_key = mix_proc_read_offset_key(static_cast<pid_t>(req->pid), fd);
    pthread_mutex_lock(&mix_proc_read_lock);
    auto content_it = mix_proc_read_contents.find(offset_key);
    if (content_it != mix_proc_read_contents.end()) {
        *out_content = content_it->second;
        pthread_mutex_unlock(&mix_proc_read_lock);
        return true;
    }
    pthread_mutex_unlock(&mix_proc_read_lock);

    std::string built_content;
    if (!mix_build_sanitized_proc_read(proc_path, kind, &built_content)) {
        return false;
    }
    pthread_mutex_lock(&mix_proc_read_lock);
    mix_proc_read_contents[offset_key] = built_content;
    pthread_mutex_unlock(&mix_proc_read_lock);
    *out_content = built_content;
    return true;
}

__attribute__((visibility("hidden")))
static bool mix_handle_pread_proc_redirect(struct seccomp_notif *req) {
    std::string content;
    if (!mix_get_sanitized_proc_content(req, &content)) {
        return false;
    }
    auto remote_buffer = reinterpret_cast<void *>(req->data.args[1]);
    size_t request_size = static_cast<size_t>(req->data.args[2]);
    int64_t offset_arg = static_cast<int64_t>(req->data.args[3]);
    if (request_size == 0) {
        mix_send_syscall_result(req, 0, 0);
        return true;
    }
    if (offset_arg < 0) {
        mix_send_syscall_result(req, 0, -EINVAL);
        return true;
    }
    if (remote_buffer == nullptr) {
        mix_send_syscall_result(req, 0, -EFAULT);
        return true;
    }
    size_t offset = static_cast<size_t>(offset_arg);
    if (offset >= content.size()) {
        mix_send_syscall_result(req, 0, 0);
        return true;
    }
    size_t read_size = content.size() - offset;
    if (read_size > request_size) {
        read_size = request_size;
    }
    if (mix_process_write(static_cast<pid_t>(req->pid), remote_buffer,
                          content.data() + offset, read_size)
        != static_cast<ssize_t>(read_size)) {
        mix_send_syscall_result(req, 0, -EFAULT);
        return true;
    }
    mix_send_syscall_result(req, static_cast<int64_t>(read_size), 0);
    return true;
}

__attribute__((visibility("hidden")))
static bool mix_handle_readv_proc_redirect(struct seccomp_notif *req, bool has_offset) {
    std::string content;
    if (!mix_get_sanitized_proc_content(req, &content)) {
        return false;
    }

    int fd = static_cast<int>(req->data.args[0]);
    uintptr_t remote_iov_addr = static_cast<uintptr_t>(req->data.args[1]);
    int iovcnt = static_cast<int>(req->data.args[2]);
    if (iovcnt < 0 || iovcnt > 1024) {
        // 已确认是 /proc 敏感 fd，不能回退 CONTINUE 让壳读到未清洗内容。
        mix_send_syscall_result(req, 0, -EINVAL);
        return true;
    }
    if (iovcnt == 0) {
        mix_send_syscall_result(req, 0, 0);
        return true;
    }
    if (remote_iov_addr == 0) {
        mix_send_syscall_result(req, 0, -EFAULT);
        return true;
    }

    std::vector<struct iovec> iovs(static_cast<size_t>(iovcnt));
    size_t iov_bytes = iovs.size() * sizeof(struct iovec);
    if (mix_process_read(static_cast<pid_t>(req->pid), iovs.data(),
                         reinterpret_cast<void *>(remote_iov_addr), iov_bytes)
        != static_cast<ssize_t>(iov_bytes)) {
        mix_send_syscall_result(req, 0, -EFAULT);
        return true;
    }

    uint64_t offset = 0;
    if (has_offset) {
        int64_t offset_arg = static_cast<int64_t>(req->data.args[3]);
        if (offset_arg < 0) {
            mix_send_syscall_result(req, 0, -EINVAL);
            return true;
        }
        offset = static_cast<uint64_t>(offset_arg);
    } else {
        std::string offset_key = mix_proc_read_offset_key(static_cast<pid_t>(req->pid), fd);
        pthread_mutex_lock(&mix_proc_read_lock);
        auto offset_it = mix_proc_read_offsets.find(offset_key);
        if (offset_it != mix_proc_read_offsets.end()) {
            offset = offset_it->second;
        }
        pthread_mutex_unlock(&mix_proc_read_lock);
    }

    int64_t total_read = 0;
    for (const struct iovec &iov : iovs) {
        if (iov.iov_len == 0) {
            continue;
        }
        if (iov.iov_base == nullptr) {
            mix_send_syscall_result(req, 0, -EFAULT);
            return true;
        }
        if (offset >= content.size()) {
            break;
        }
        size_t read_size = content.size() - static_cast<size_t>(offset);
        if (read_size > iov.iov_len) {
            read_size = iov.iov_len;
        }
        if (mix_process_write(static_cast<pid_t>(req->pid), iov.iov_base,
                              content.data() + static_cast<size_t>(offset), read_size)
            != static_cast<ssize_t>(read_size)) {
            mix_send_syscall_result(req, 0, -EFAULT);
            return true;
        }
        total_read += static_cast<int64_t>(read_size);
        offset += read_size;
    }

    if (!has_offset) {
        std::string offset_key = mix_proc_read_offset_key(static_cast<pid_t>(req->pid), fd);
        pthread_mutex_lock(&mix_proc_read_lock);
        mix_proc_read_offsets[offset_key] = static_cast<size_t>(offset);
        pthread_mutex_unlock(&mix_proc_read_lock);
    }
    mix_send_syscall_result(req, total_read, 0);
    return true;
}

__attribute__((visibility("hidden")))
static bool mix_handle_prctl_redirect(struct seccomp_notif *req) {
    int option = static_cast<int>(req->data.args[0]);
    if (option == PR_GET_NO_NEW_PRIVS) {
        mix_send_syscall_result(req, 0, 0);
        return true;
    }
    if (option == PR_GET_SECCOMP) {
        mix_send_syscall_result(req, mix_baseline_seccomp_value, 0);
        return true;
    }
    return false;
}

__attribute__((visibility("hidden")))
static bool mix_write_remote_stat(struct seccomp_notif *req, const struct stat *stat_buf) {
    auto remote_stat = reinterpret_cast<void *>(req->data.args[2]);
    if (remote_stat == nullptr) {
        return false;
    }
    return mix_process_write(static_cast<pid_t>(req->pid), remote_stat, stat_buf, sizeof(*stat_buf))
           == static_cast<ssize_t>(sizeof(*stat_buf));
}

__attribute__((visibility("hidden")))
static bool mix_write_remote_fstat(struct seccomp_notif *req, const struct stat *stat_buf) {
    auto remote_stat = reinterpret_cast<void *>(req->data.args[1]);
    if (remote_stat == nullptr) {
        return false;
    }
    return mix_process_write(static_cast<pid_t>(req->pid), remote_stat, stat_buf, sizeof(*stat_buf))
           == static_cast<ssize_t>(sizeof(*stat_buf));
}

static bool mix_handle_statat_redirect(struct seccomp_notif *req) {
    int flags = static_cast<int>(req->data.args[3]);
    int dirfd = static_cast<int>(req->data.args[0]);
    char real_path[PATH_MAX] = {};
    bool has_path = mix_read_remote_path(req, real_path);
    if (!has_path && !(req->data.args[1] == 0 && (flags & AT_EMPTY_PATH) != 0)) {
        return false;
    }
    bool should_redirect = false;
    if ((!has_path || real_path[0] == '\0') && (flags & AT_EMPTY_PATH) != 0) {
        should_redirect = mix_is_tracked_apk_fd(static_cast<pid_t>(req->pid), dirfd);
    } else if (has_path) {
        char resolved_path[PATH_MAX] = {};
        const char *match_path = real_path;
        if (real_path[0] != '/') {
            if (!mix_resolve_remote_at_path(req, real_path, resolved_path)) {
                return false;
            }
            match_path = resolved_path;
        }
        int hidden_kind = mix_hidden_proc_kind(match_path);
        if (hidden_kind != 0) {
            mix_log_hidden_access("task_stat", match_path);
            mix_send_syscall_result(req, 0, -ENOENT);
            return true;
        }
        should_redirect = strcmp(match_path, mix_source) == 0
                          || mix_is_source_inode(match_path)
                          || mix_is_tracked_proc_fd_path(req, match_path);
    }
    if (!should_redirect) {
        return false;
    }

    struct stat target_stat = {};
    if (!mix_stat_path(mix_target, &target_stat)) {
        mix_send_syscall_result(req, 0, -errno);
        return true;
    }
    mix_apply_source_metadata(&target_stat);
    if (!mix_write_remote_stat(req, &target_stat)) {
        mix_send_syscall_result(req, 0, -EFAULT);
        return true;
    }

    mix_send_syscall_result(req, 0, 0);
    return true;
}

__attribute__((visibility("hidden")))
static bool mix_handle_fstat_redirect(struct seccomp_notif *req) {
    int fd = static_cast<int>(req->data.args[0]);
    if (!mix_is_tracked_apk_fd(static_cast<pid_t>(req->pid), fd)) {
        return false;
    }

    struct stat target_stat = {};
    if (!mix_stat_path(mix_target, &target_stat)) {
        mix_send_syscall_result(req, 0, -errno);
        return true;
    }
    mix_apply_source_metadata(&target_stat);
    if (!mix_write_remote_fstat(req, &target_stat)) {
        mix_send_syscall_result(req, 0, -EFAULT);
        return true;
    }

    mix_send_syscall_result(req, 0, 0);
    return true;
}

__attribute__((visibility("hidden")))
static bool mix_handle_fchmod_redirect(struct seccomp_notif *req) {
    int fd = static_cast<int>(req->data.args[0]);
    if (!mix_is_target_fd(req, fd)) {
        return false;
    }

    mode_t mode = static_cast<mode_t>(req->data.args[1]);
    int source_fd = mix_open_source_fd();
    if (source_fd < 0) {
        mix_send_syscall_result(req, 0, -errno);
        return true;
    }

    long result = syscall(__NR_fchmod, source_fd, mode, SECMAGIC);
    int saved_errno = errno;
    mix_close_fd(source_fd);
    if (result < 0) {
        mix_send_syscall_result(req, 0, -saved_errno);
        return true;
    }

    mix_send_syscall_result(req, result, 0);
    return true;
}

__attribute__((visibility("hidden")))
static bool mix_handle_fchmodat_redirect(struct seccomp_notif *req) {
    char real_path[PATH_MAX] = {};
    if (!mix_read_remote_path(req, real_path)) {
        return false;
    }

    int dirfd = static_cast<int>(req->data.args[0]);
    int flags = static_cast<int>(req->data.args[3]);
    bool fd_target = false;
    if (!mix_path_should_operate_source_fd(req, real_path, dirfd, flags, &fd_target)) {
        return false;
    }

    mode_t mode = static_cast<mode_t>(req->data.args[2]);
    long result;
    if (fd_target) {
        int source_fd = mix_open_source_fd();
        if (source_fd < 0) {
            mix_send_syscall_result(req, 0, -errno);
            return true;
        }
        result = syscall(__NR_fchmod, source_fd, mode, SECMAGIC);
        int saved_errno = errno;
        mix_close_fd(source_fd);
        errno = saved_errno;
    } else {
        result = syscall(__NR_fchmodat, AT_FDCWD, mix_source, mode, flags, SECMAGIC);
    }
    if (result < 0) {
        mix_send_syscall_result(req, 0, -errno);
        return true;
    }

    mix_send_syscall_result(req, result, 0);
    return true;
}

__attribute__((visibility("hidden")))
static bool mix_handle_faccessat_redirect(struct seccomp_notif *req, bool has_flags) {
    char real_path[PATH_MAX] = {};
    if (!mix_read_remote_path(req, real_path)) {
        return false;
    }

    int dirfd = static_cast<int>(req->data.args[0]);
    int flags = has_flags ? static_cast<int>(req->data.args[3]) : 0;
    if (mix_hidden_proc_kind(real_path) != 0) {
        mix_log_hidden_access("task_faccess", real_path);
        mix_send_syscall_result(req, 0, -ENOENT);
        return true;
    }
    bool fd_target = false;
    if (!mix_path_should_operate_source_fd(req, real_path, dirfd, flags, &fd_target)) {
        return false;
    }

    int mode = static_cast<int>(req->data.args[2]);
    long result;
    if (fd_target) {
        int source_fd = mix_open_source_fd();
        if (source_fd < 0) {
            mix_send_syscall_result(req, 0, -errno);
            return true;
        }
        result = mix_faccess_source_fd(source_fd, mode, flags, has_flags);
        int saved_errno = errno;
        mix_close_fd(source_fd);
        errno = saved_errno;
    } else if (has_flags) {
        result = syscall(__NR_faccessat2, AT_FDCWD, mix_source, mode, flags, SECMAGIC);
    } else {
        result = syscall(__NR_faccessat, AT_FDCWD, mix_source, mode, 0, SECMAGIC);
    }
    if (result < 0) {
        mix_send_syscall_result(req, 0, -errno);
        return true;
    }

    mix_send_syscall_result(req, result, 0);
    return true;
}

__attribute__((visibility("hidden")))
static bool mix_write_remote_statx(struct seccomp_notif *req, const struct statx *statx_buf) {
    auto remote_statx = reinterpret_cast<void *>(req->data.args[4]);
    if (remote_statx == nullptr) {
        return false;
    }
    return mix_process_write(static_cast<pid_t>(req->pid), remote_statx, statx_buf, sizeof(*statx_buf))
           == static_cast<ssize_t>(sizeof(*statx_buf));
}

__attribute__((visibility("hidden")))
static void mix_fill_statx_from_stat(struct statx *statx_buf, const struct stat *stat_buf) {
    memset(statx_buf, 0, sizeof(*statx_buf));
    statx_buf->stx_mask = STATX_BASIC_STATS;
    statx_buf->stx_blksize = static_cast<__u32>(stat_buf->st_blksize);
    statx_buf->stx_nlink = static_cast<__u32>(stat_buf->st_nlink);
    statx_buf->stx_uid = static_cast<__u32>(stat_buf->st_uid);
    statx_buf->stx_gid = static_cast<__u32>(stat_buf->st_gid);
    statx_buf->stx_mode = static_cast<__u16>(stat_buf->st_mode);
    statx_buf->stx_ino = static_cast<__u64>(stat_buf->st_ino);
    statx_buf->stx_size = static_cast<__u64>(stat_buf->st_size);
    statx_buf->stx_blocks = static_cast<__u64>(stat_buf->st_blocks);
    statx_buf->stx_atime.tv_sec = stat_buf->st_atim.tv_sec;
    statx_buf->stx_atime.tv_nsec = static_cast<__u32>(stat_buf->st_atim.tv_nsec);
    statx_buf->stx_mtime.tv_sec = stat_buf->st_mtim.tv_sec;
    statx_buf->stx_mtime.tv_nsec = static_cast<__u32>(stat_buf->st_mtim.tv_nsec);
    statx_buf->stx_ctime.tv_sec = stat_buf->st_ctim.tv_sec;
    statx_buf->stx_ctime.tv_nsec = static_cast<__u32>(stat_buf->st_ctim.tv_nsec);
    statx_buf->stx_rdev_major = major(stat_buf->st_rdev);
    statx_buf->stx_rdev_minor = minor(stat_buf->st_rdev);
    statx_buf->stx_dev_major = major(stat_buf->st_dev);
    statx_buf->stx_dev_minor = minor(stat_buf->st_dev);
}

__attribute__((visibility("hidden")))
static void mix_apply_source_mnt_id(struct statx *statx_buf, int flags, unsigned int mask) {
#ifdef STATX_MNT_ID
    struct statx source_statx = {};
    if (!mix_statx_path(mix_source, flags, mask | STATX_MNT_ID, &source_statx)) {
        return;
    }
    if ((source_statx.stx_mask & STATX_MNT_ID) == 0) {
        return;
    }

    statx_buf->stx_mnt_id = source_statx.stx_mnt_id;
    statx_buf->stx_mask |= STATX_MNT_ID;
#else
    (void) statx_buf;
    (void) flags;
    (void) mask;
#endif
}

__attribute__((visibility("hidden")))
static bool mix_handle_statx_redirect(struct seccomp_notif *req) {
    int flags = static_cast<int>(req->data.args[2]);
    unsigned int mask = static_cast<unsigned int>(req->data.args[3]);
    char real_path[PATH_MAX] = {};
    bool should_redirect = false;
    if (mix_read_remote_path(req, real_path)) {
        if (mix_hidden_proc_kind(real_path) != 0) {
            mix_log_hidden_access("task_statx", real_path);
            mix_send_syscall_result(req, 0, -ENOENT);
            return true;
        }
        if (real_path[0] == '\0' && (flags & AT_EMPTY_PATH) != 0) {
            should_redirect = mix_is_tracked_apk_fd(static_cast<pid_t>(req->pid),
                                                    static_cast<int>(req->data.args[0]));
        } else {
            char resolved_path[PATH_MAX] = {};
            const char *match_path = real_path;
            if (real_path[0] != '/') {
                if (mix_resolve_remote_at_path(req, real_path, resolved_path)) {
                    match_path = resolved_path;
                } else {
                    match_path = nullptr;
                }
            }
            if (match_path != nullptr) {
                should_redirect = strcmp(match_path, mix_source) == 0
                                  || mix_is_source_inode(match_path)
                                  || mix_is_tracked_proc_fd_path(req, match_path);
            }
        }
    } else if (req->data.args[1] == 0 && (flags & AT_EMPTY_PATH) != 0) {
        should_redirect = mix_is_tracked_apk_fd(static_cast<pid_t>(req->pid),
                                                static_cast<int>(req->data.args[0]));
    }

    if (!should_redirect) {
        return false;
    }

    unsigned int internal_mask = mask | STATX_BASIC_STATS;
#ifdef STATX_MNT_ID
    internal_mask |= STATX_MNT_ID;
#endif

    struct statx target_statx = {};
    if (!mix_statx_path(mix_target, flags, internal_mask, &target_statx)) {
        int statx_errno = errno;
        struct stat target_stat = {};
        if (!mix_stat_path(mix_target, &target_stat)) {
            mix_send_syscall_result(req, 0, -statx_errno);
            return true;
        }
        mix_apply_source_metadata(&target_stat);
        mix_fill_statx_from_stat(&target_statx, &target_stat);
    }

    mix_apply_source_metadata(&target_statx);
    mix_apply_source_mnt_id(&target_statx, flags, internal_mask);
    if (!mix_write_remote_statx(req, &target_statx)) {
        mix_send_syscall_result(req, 0, -EFAULT);
        return true;
    }

    mix_send_syscall_result(req, 0, 0);
    return true;
}

__attribute__((visibility("hidden")))
static bool mix_write_remote_readlink(struct seccomp_notif *req, const char *value) {
    auto remote_buffer = reinterpret_cast<void *>(req->data.args[2]);
    size_t buffer_size = static_cast<size_t>(req->data.args[3]);
    if (remote_buffer == nullptr) {
        mix_send_syscall_result(req, 0, -EFAULT);
        return true;
    }
    if (buffer_size == 0) {
        mix_send_syscall_result(req, 0, -EINVAL);
        return true;
    }

    size_t value_size = strlen(value);
    size_t write_size = value_size < buffer_size ? value_size : buffer_size;
    if (write_size > 0
        && mix_process_write(static_cast<pid_t>(req->pid), remote_buffer, value, write_size)
           != static_cast<ssize_t>(write_size)) {
        mix_send_syscall_result(req, 0, -EFAULT);
        return true;
    }

    mix_send_syscall_result(req, static_cast<int64_t>(write_size), 0);
    return true;
}

__attribute__((visibility("hidden")))
static bool mix_build_local_readlink_path(struct seccomp_notif *req, const char *remote_path,
                                          std::string *local_path) {
    if (remote_path[0] == '/') {
        const char proc_self[] = "/proc/self/";
        const char proc_self_root[] = "/proc/self";
        if (strncmp(remote_path, proc_self, sizeof(proc_self) - 1) == 0) {
            *local_path = "/proc/" + std::to_string(req->pid) + "/" + (remote_path + sizeof(proc_self) - 1);
        } else if (strcmp(remote_path, proc_self_root) == 0) {
            *local_path = "/proc/" + std::to_string(req->pid);
        } else {
            *local_path = remote_path;
        }
    } else {
        int dirfd = static_cast<int>(req->data.args[0]);
        if (dirfd == AT_FDCWD) {
            *local_path = "/proc/" + std::to_string(req->pid) + "/cwd";
        } else {
            *local_path = "/proc/" + std::to_string(req->pid) + "/fd/" + std::to_string(dirfd);
        }
        if (remote_path[0] != '\0') {
            *local_path += "/";
            *local_path += remote_path;
        }
    }

    return local_path->size() < PATH_MAX;
}

__attribute__((visibility("hidden")))
static bool mix_readlinkat_result_is_target_inode(struct seccomp_notif *req, const char *remote_path) {
    std::string local_path;
    if (!mix_build_local_readlink_path(req, remote_path, &local_path)) {
        return false;
    }

    char link_value[PATH_MAX] = {};
    ssize_t link_size = syscall(__NR_readlinkat, AT_FDCWD, local_path.c_str(),
                                link_value, sizeof(link_value) - 1, SECMAGIC);
    if (link_size < 0) {
        return false;
    }
    link_value[link_size] = '\0';

    struct stat link_stat = {};
    struct stat target_stat = {};
    if (!mix_stat_path(link_value, &link_stat)) {
        return false;
    }
    if (!mix_stat_path(mix_target, &target_stat)) {
        return false;
    }

    return link_stat.st_dev == target_stat.st_dev && link_stat.st_ino == target_stat.st_ino;
}

__attribute__((visibility("hidden")))
static bool mix_readlinkat_result_is_source_inode(struct seccomp_notif *req, const char *remote_path) {
    std::string local_path;
    if (!mix_build_local_readlink_path(req, remote_path, &local_path)) {
        return false;
    }

    char link_value[PATH_MAX] = {};
    ssize_t link_size = syscall(__NR_readlinkat, AT_FDCWD, local_path.c_str(),
                                link_value, sizeof(link_value) - 1, SECMAGIC);
    if (link_size < 0) {
        return false;
    }
    link_value[link_size] = '\0';

    struct stat link_stat = {};
    struct stat source_stat = {};
    if (!mix_stat_path(link_value, &link_stat)) {
        return false;
    }
    if (!mix_stat_path(mix_source, &source_stat)) {
        return false;
    }
    return link_stat.st_dev == source_stat.st_dev && link_stat.st_ino == source_stat.st_ino;
}

__attribute__((visibility("hidden")))
static bool mix_handle_readlinkat_redirect(struct seccomp_notif *req) {
    char real_path[PATH_MAX] = {};
    if (!mix_read_remote_path(req, real_path)) {
        return false;
    }
    int hidden_kind = mix_hidden_proc_kind(real_path);
    if (hidden_kind == 2 || hidden_kind == 3) {
        // 把 seccomp 通知 fd 伪装成普通 /dev/null，避免 readlink 暴露 anon_inode:seccomp notify。
        mix_log_hidden_access(hidden_kind == 2 ? "fd_readlink" : "fdinfo_readlink", real_path);
        return mix_write_remote_readlink(req, "/dev/null");
    }
    if (hidden_kind == 1) {
        mix_log_hidden_access("task_readlink", real_path);
        mix_send_syscall_result(req, 0, -ENOENT);
        return true;
    }
    if (mix_readlinkat_result_is_source_inode(req, real_path)) {
        return mix_write_remote_readlink(req, mix_target);
    }
    if (!mix_readlinkat_result_is_target_inode(req, real_path)) {
        return false;
    }

    return mix_write_remote_readlink(req, mix_source);
}

struct MixLinuxDirent64 {
    uint64_t d_ino;
    int64_t d_off;
    unsigned short d_reclen;
    unsigned char d_type;
    char d_name[1];
} __attribute__((packed));

static char mix_getdents_in_buf[65536];
static char mix_getdents_out_buf[65536];

__attribute__((visibility("hidden")))
static bool mix_is_self_proc_subdir(const char *path, const char *sub) {
    if (path == nullptr || sub == nullptr) {
        return false;
    }
    char prefixes[3][80] = {};
    snprintf(prefixes[0], sizeof(prefixes[0]), "/proc/%d/%s", static_cast<int>(getpid()), sub);
    snprintf(prefixes[1], sizeof(prefixes[1]), "/proc/self/%s", sub);
    snprintf(prefixes[2], sizeof(prefixes[2]), "/proc/thread-self/%s", sub);
    for (int i = 0; i < 3; i++) {
        size_t len = strlen(prefixes[i]);
        if (strncmp(path, prefixes[i], len) == 0
            && (path[len] == '\0' || path[len] == '/')) {
            return true;
        }
    }
    return false;
}

// 壳在启动后立刻读取 /proc/self/task/<监听线程>/comm，并枚举 /proc/self/fd。
// 监听线程代执行 getdents64：无论 readlink 是否识别出目录，都按名字过滤监听线程 tid
// 与 FPA 私有 fd，并记录 GetdentsDiag 证明通知路径确实被触发。
__attribute__((visibility("hidden")))
static bool mix_handle_getdents64_notify(struct seccomp_notif *req) {
    int fd = static_cast<int>(req->data.args[0]);
    auto remote_buf = reinterpret_cast<void *>(req->data.args[1]);
    size_t count = static_cast<size_t>(req->data.args[2]);
    if (remote_buf == nullptr) {
        mix_send_syscall_result(req, 0, -EFAULT);
        return true;
    }
    if (count == 0) {
        mix_send_syscall_result(req, 0, -EINVAL);
        return true;
    }

    char fd_link_path[64] = {};
    snprintf(fd_link_path, sizeof(fd_link_path), "/proc/%d/fd/%d",
             static_cast<int>(getpid()), fd);
    char link_target[PATH_MAX] = {};
    long link_len = syscall(__NR_readlinkat, AT_FDCWD, fd_link_path, link_target,
                            sizeof(link_target) - 1, static_cast<long>(SECMAGIC));
    bool task_dir = false;
    bool fd_dir = false;
    if (link_len > 0) {
        link_target[link_len] = '\0';
        task_dir = mix_is_self_proc_subdir(link_target, "task");
        fd_dir = mix_is_self_proc_subdir(link_target, "fd");
    }
    bool scan_dir = task_dir || fd_dir || link_len <= 0
                    || strncmp(link_target, "/proc/", 6) == 0;
    size_t cap = count < sizeof(mix_getdents_in_buf) ? count : sizeof(mix_getdents_in_buf);
    if (!scan_dir) {
        // 普通目录直接代执行，避免拖慢应用的文件遍历。
        long raw = syscall(__NR_getdents64, fd, mix_getdents_in_buf, cap,
                           static_cast<long>(SECMAGIC));
        if (raw < 0) {
            mix_send_syscall_result(req, 0, -errno);
            return true;
        }
        if (raw > 0
            && mix_process_write(static_cast<pid_t>(req->pid), remote_buf,
                                 mix_getdents_in_buf, static_cast<size_t>(raw))
               != raw) {
            mix_send_syscall_result(req, 0, -EFAULT);
            return true;
        }
        mix_send_syscall_result(req, raw, 0);
        return true;
    }

    size_t out_len = 0;
    int saved_errno = 0;
    int hidden_count = 0;
    int total_entries = 0;
    for (int round = 0; round < 32; round++) {
        long raw = syscall(__NR_getdents64, fd, mix_getdents_in_buf, cap,
                           static_cast<long>(SECMAGIC));
        if (raw < 0) {
            saved_errno = errno;
            break;
        }
        if (raw == 0) {
            break;
        }
        long pos = 0;
        while (pos + 20 <= raw) {
            auto *rec = reinterpret_cast<MixLinuxDirent64 *>(mix_getdents_in_buf + pos);
            unsigned short reclen = rec->d_reclen;
            if (reclen < 20 || pos + reclen > raw) {
                break;
            }
            total_entries++;
            const char *name = rec->d_name;
            bool hide = false;
            if (name[0] >= '0' && name[0] <= '9') {
                char *end = nullptr;
                long value = strtol(name, &end, 10);
                if (end != nullptr && *end == '\0') {
                    // 按名字无条件过滤：即使 readlink 识别目录失败，也能藏住监听线程与私有 fd。
                    if (mix_listener_tid > 0 && value == static_cast<long>(mix_listener_tid)) {
                        hide = true;
                    }
                    if ((mix_seccomp_fd > 0 && value == static_cast<long>(mix_seccomp_fd))
                        || (mix_proc_fd_apk_fd >= 0 && value == static_cast<long>(mix_proc_fd_apk_fd))) {
                        hide = true;
                    }
                    if (hide) {
                        hidden_count++;
                    }
                }
            }
            if (!hide) {
                memcpy(mix_getdents_out_buf + out_len, rec, reclen);
                out_len += reclen;
            }
            pos += reclen;
        }
        if (out_len > 0) {
            break;
        }
    }

    static int getdents_logs = 0;
    if (getdents_logs < 16) {
        getdents_logs++;
        char detail[256] = {};
        snprintf(detail, sizeof(detail),
                 "fd=%d task=%d fd_dir=%d entries=%d hidden=%d out=%zu link=%s tid=%d",
                 fd, task_dir ? 1 : 0, fd_dir ? 1 : 0, total_entries, hidden_count, out_len,
                 link_len > 0 ? link_target : "?", static_cast<int>(mix_listener_tid));
        mix_native_log_line("GetdentsDiag", detail);
    }
    if (hidden_count > 0) {
        static int hide_logs = 0;
        if (hide_logs < 16) {
            hide_logs++;
            char detail[192] = {};
            snprintf(detail, sizeof(detail),
                     "kind=%s hidden=%d entries=%d out=%zu pid=%d tid=%d listener=%d seccomp_fd=%d apk_fd=%d",
                     task_dir ? "task" : (fd_dir ? "fd" : "byname"),
                     hidden_count, total_entries, out_len,
                     static_cast<int>(getpid()), static_cast<int>(req->pid),
                     static_cast<int>(mix_listener_tid), mix_seccomp_fd, mix_proc_fd_apk_fd);
            mix_native_log_line("HideDiag", detail);
        }
    }
    if (out_len == 0 && saved_errno != 0) {
        mix_send_syscall_result(req, 0, -saved_errno);
        return true;
    }
    if (out_len > 0
        && mix_process_write(static_cast<pid_t>(req->pid), remote_buf,
                             mix_getdents_out_buf, out_len)
           != static_cast<ssize_t>(out_len)) {
        mix_send_syscall_result(req, 0, -EFAULT);
        return true;
    }
    mix_send_syscall_result(req, static_cast<int64_t>(out_len), 0);
    return true;
}

__attribute__((visibility("hidden")))
static void mix_seccomp_notify_handler(){
    struct seccomp_notif *req;
    struct seccomp_notif_resp *resp;
    struct seccomp_notif_sizes sizes;

    if (syscall(SYS_seccomp, SECCOMP_GET_NOTIF_SIZES, 0, &sizes) < 0) {
        __android_log_print(ANDROID_LOG_ERROR, "FunNative", "mix syscall SYS_seccomp SECCOMP_GET_NOTIF_SIZES %s", strerror(errno));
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
    if (ioctl(mix_seccomp_fd, SECCOMP_IOCTL_NOTIF_RECV, req) < 0) {
        // 失败分支（EINTR/ENOENT 等）必须释放，否则高频失败会持续泄漏缓冲。
        free(resp);
        free(req);
        return;
    }

    if (req->data.nr == __NR_openat || req->data.nr == __NR_openat2
        || req->data.nr == __NR_newfstatat || req->data.nr == __NR_faccessat
        || req->data.nr == __NR_faccessat2 || req->data.nr == __NR_readlinkat
        || req->data.nr == __NR_statx) {
        char trace_path[PATH_MAX] = {};
        if (mix_read_remote_path(req, trace_path)) {
            char trace_resolved[PATH_MAX] = {};
            const char *resolved = nullptr;
            if (trace_path[0] != '/' && trace_path[0] != '\0') {
                if (mix_resolve_remote_at_path(req, trace_path, trace_resolved)) {
                    resolved = trace_resolved;
                }
            }
            mix_trace_record(req->data.nr, static_cast<pid_t>(req->pid),
                             static_cast<long>(req->data.args[0]), trace_path, resolved);
        }
    }

    if (req->data.nr == __NR_openat) {
        char real_path[PATH_MAX] = {};
        if (mix_read_remote_path(req, real_path)) {
            fpa_svc_detector_on_syscall(req->data.instruction_pointer,
                                        static_cast<long>(req->data.nr),
                                        real_path, mix_source, mix_target);
            char resolved_path[PATH_MAX] = {};
            const char *match_path = real_path;
            if (real_path[0] != '/') {
                // 壳常用 openat(dirfd, "base.apk") 打开自身 APK：按调用方 dirfd 还原相对路径。
                match_path = mix_resolve_remote_at_path(req, real_path, resolved_path)
                        ? resolved_path : nullptr;
            }
            int hidden_kind = mix_hidden_proc_kind(match_path);
            if (hidden_kind != 0) {
                mix_log_hidden_access(hidden_kind == 1 ? "task_open"
                                      : (hidden_kind == 2 ? "fd_open" : "fdinfo_open"),
                                      match_path);
                mix_send_syscall_result(req, 0, -ENOENT);
                free(resp);
                free(req);
                return;
            }
            if (match_path != nullptr
                && (strcmp(match_path, mix_source) == 0 || mix_is_source_inode(match_path))) {
                if (mix_send_redirect_fd(req)) {
                    free(resp);
                    free(req);
                    return;
                }
                bool wrote = mix_can_rewrite_remote_path(real_path) && mix_write_remote_path(req);
                static int path_logs = 0;
                if (path_logs++ < 6) {
                    char detail[224];
                    snprintf(detail, sizeof(detail),
                             "stage=path wrote=%d relative=%d ip=0x%lx",
                             wrote ? 1 : 0, real_path[0] == '/' ? 0 : 1,
                             static_cast<unsigned long>(req->data.instruction_pointer));
                    fpa_diag_log("bypass", "mix_redirect_fd",
                                 wrote ? "ok" : "failed", detail);
                }
                if (!wrote) {
                    // 相对路径或缓冲区不足时不能盲写长绝对路径；失败关闭，避免把补丁包放给壳读。
                    mix_send_syscall_result(req, 0,
                                            mix_can_rewrite_remote_path(real_path) ? -EFAULT : -EACCES);
                    free(resp);
                    free(req);
                    return;
                }
            }
        }
    } else if (req->data.nr == __NR_openat2){
        // openat2 的 args[1] 仍是 pathname，args[2] 是 open_how；只改路径即可保留 how 语义。
        char real_path[PATH_MAX] = {};
        if (mix_read_remote_path(req, real_path)) {
            fpa_svc_detector_on_syscall(req->data.instruction_pointer,
                                        static_cast<long>(req->data.nr),
                                        real_path, mix_source, mix_target);
            char resolved_path[PATH_MAX] = {};
            const char *match_path = real_path;
            if (real_path[0] != '/') {
                match_path = mix_resolve_remote_at_path(req, real_path, resolved_path)
                        ? resolved_path : nullptr;
            }
            int hidden_kind = mix_hidden_proc_kind(match_path);
            if (hidden_kind != 0) {
                mix_log_hidden_access(hidden_kind == 1 ? "task_open2"
                                      : (hidden_kind == 2 ? "fd_open2" : "fdinfo_open2"),
                                      match_path);
                mix_send_syscall_result(req, 0, -ENOENT);
                free(resp);
                free(req);
                return;
            }
            if (match_path != nullptr
                && (strcmp(match_path, mix_source) == 0 || mix_is_source_inode(match_path))) {
                // 与 openat 一样优先用 ADDFD 换 fd：openat2 常配合相对路径/dirfd 使用，
                // 直接改写调用方缓冲区对短路径不安全，ADDFD 也避免丢失 open_how 语义。
                if (mix_send_redirect_fd_openat2(req)) {
                    free(resp);
                    free(req);
                    return;
                }
                bool can_rewrite = mix_can_rewrite_remote_path(real_path);
                bool wrote = can_rewrite && mix_write_remote_path(req);
                static int openat2_logs = 0;
                if (openat2_logs++ < 6) {
                    char detail[256];
                    snprintf(detail, sizeof(detail),
                             "stage=addfd_or_path wrote=%d relative=%d nr=%u ip=0x%lx",
                             wrote ? 1 : 0, real_path[0] == '/' ? 0 : 1,
                             static_cast<unsigned int>(req->data.nr),
                             static_cast<unsigned long>(req->data.instruction_pointer));
                    fpa_diag_log("bypass", "mix_openat2_redirect",
                                 wrote ? "ok" : "failed", detail);
                }
                if (!wrote) {
                    // 两种重定向都失败时绝不能把补丁包路径放给壳读；直接失败关闭。
                    mix_send_syscall_result(req, 0, can_rewrite ? -EFAULT : -EACCES);
                    free(resp);
                    free(req);
                    return;
                }
            }
        }
    } else if (req->data.nr == __NR_newfstatat) {
        if (mix_handle_statat_redirect(req)) {
            free(resp);
            free(req);
            return;
        }
    } else if (req->data.nr == __NR_fstat) {
        if (mix_handle_fstat_redirect(req)) {
            free(resp);
            free(req);
            return;
        }
    } else if (req->data.nr == __NR_fchmod) {
        if (mix_handle_fchmod_redirect(req)) {
            free(resp);
            free(req);
            return;
        }
    } else if (req->data.nr == __NR_fchmodat) {
        if (mix_handle_fchmodat_redirect(req)) {
            free(resp);
            free(req);
            return;
        }
    } else if (req->data.nr == __NR_faccessat) {
        if (mix_handle_faccessat_redirect(req, false)) {
            free(resp);
            free(req);
            return;
        }
    } else if (req->data.nr == __NR_faccessat2) {
        if (mix_handle_faccessat_redirect(req, true)) {
            free(resp);
            free(req);
            return;
        }
    } else if (req->data.nr == __NR_statx) {
        if (mix_handle_statx_redirect(req)) {
            free(resp);
            free(req);
            return;
        }
    } else if (req->data.nr == __NR_readlinkat) {
        if (mix_handle_readlinkat_redirect(req)) {
            free(resp);
            free(req);
            return;
        }
    } else if (req->data.nr == __NR_prctl) {
        if (mix_handle_prctl_redirect(req)) {
            free(resp);
            free(req);
            return;
        }
    } else if (req->data.nr == __NR_getdents64) {
        if (mix_handle_getdents64_notify(req)) {
            free(resp);
            free(req);
            return;
        }
    } else if (req->data.nr == __NR_read) {
        if (mix_handle_proc_read_redirect(req)) {
            free(resp);
            free(req);
            return;
        }
    } else if (req->data.nr == __NR_pread64) {
        if (mix_handle_pread_proc_redirect(req)) {
            free(resp);
            free(req);
            return;
        }
    } else if (req->data.nr == __NR_readv) {
        if (mix_handle_readv_proc_redirect(req, false)) {
            free(resp);
            free(req);
            return;
        }
    } else if (req->data.nr == __NR_preadv) {
        if (mix_handle_readv_proc_redirect(req, true)) {
            free(resp);
            free(req);
            return;
        }
    } else if (req->data.nr == __NR_preadv2) {
        if (mix_handle_readv_proc_redirect(req, true)) {
            free(resp);
            free(req);
            return;
        }
    } else if (req->data.nr == __NR_close) {
        mix_clear_proc_read_offset(req);
    } else if (req->data.nr == __NR_exit_group) {
        if (mix_shell_guard_enabled && mix_self_kill_seen && mix_crash_window_active()) {
            static int exit_block_logs = 0;
            if (exit_block_logs < 12) {
                exit_block_logs++;
                char ip_desc[320] = {};
                mix_describe_signal_ip(static_cast<unsigned long>(req->data.instruction_pointer),
                                       ip_desc, sizeof(ip_desc));
                char detail[420] = {};
                snprintf(detail, sizeof(detail), "nr=exit_group status=%ld pid=%d tid=%d %s",
                         static_cast<long>(static_cast<int>(req->data.args[0])),
                         static_cast<int>(getpid()), static_cast<int>(req->pid), ip_desc);
                mix_native_log_line("ExitBlockDiag", detail);
            }
            mix_send_syscall_result(req, 0, 0);
            free(resp);
            free(req);
            return;
        }
    } else if (req->data.nr == __NR_kill || req->data.nr == __NR_tgkill
               || req->data.nr == __NR_tkill || req->data.nr == __NR_rt_sigqueueinfo
               || req->data.nr == __NR_rt_tgsigqueueinfo
               || req->data.nr == __NR_pidfd_send_signal) {
        if (mix_handle_signal_notify(req)) {
            free(resp);
            free(req);
            return;
        }
    } else if (req->data.nr == __NR_rt_sigaction) {
        int sig = static_cast<int>(req->data.args[0]);
        bool trap_abort_sig = sig == SIGTRAP || sig == SIGABRT;
        bool fault_sig = sig == SIGSEGV || sig == SIGBUS || sig == SIGILL || sig == SIGFPE;
        bool protect = mix_shell_guard_enabled
                       && (trap_abort_sig || (fault_sig && mix_crash_window_active()));
        if (protect) {
            static int trap_sa_logs = 0;
            if (trap_sa_logs < 24) {
                trap_sa_logs++;
                unsigned long remote_handler = 0;
                if (req->data.args[1] != 0) {
                    unsigned long action_head[2] = {};
                    if (mix_process_read(static_cast<pid_t>(req->pid), action_head,
                                         reinterpret_cast<const void *>(req->data.args[1]),
                                         sizeof(action_head)) == static_cast<ssize_t>(sizeof(action_head))) {
                        remote_handler = action_head[0];
                    }
                }
                char detail[256] = {};
                snprintf(detail, sizeof(detail),
                         "nr=rt_sigaction sig=%d act=0x%lx oldact=0x%lx handler=0x%lx",
                         sig,
                         static_cast<unsigned long>(req->data.args[1]),
                         static_cast<unsigned long>(req->data.args[2]),
                         remote_handler);
                mix_native_log_line("SignalDiag", detail);
            }
            if (req->data.args[2] != 0) {
                // 查询旧处理函数时写回全零（SIG_DFL），隐藏 FPA 常驻 handler。
                unsigned long zero_action[4] = {};
                mix_process_write(static_cast<pid_t>(req->pid),
                                  reinterpret_cast<void *>(req->data.args[2]),
                                  zero_action, sizeof(zero_action));
            }
            if (req->data.args[1] != 0 || req->data.args[2] != 0) {
                // 改写 disposition 也同样伪成功但不真正下发，保持常驻 handler。
                mix_send_syscall_result(req, 0, 0);
                free(resp);
                free(req);
                return;
            }
        }
    }

    resp->id = req->id;
    resp->error = 0;
    resp->flags = SECCOMP_USER_NOTIF_FLAG_CONTINUE;

    ioctl(mix_seccomp_fd, SECCOMP_IOCTL_NOTIF_SEND, resp);

    free(resp);
    free(req);
}

__attribute__((visibility("hidden")))
[[noreturn]] void *mix_seccomp_notify_handler_thread(void *args) {
    mix_listener_tid = static_cast<pid_t>(syscall(SYS_gettid));
    char listener_diag[96] = {};
    snprintf(listener_diag, sizeof(listener_diag), "tid=%d pid=%d",
             static_cast<int>(mix_listener_tid), static_cast<int>(getpid()));
    mix_native_log_line("ListenerDiag", listener_diag);
    while (true){
        mix_seccomp_notify_handler();
    }
}

__attribute__((visibility("hidden")))
bool mix_containsPrivilegedProcess() {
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
static jboolean mix_io_redirect_impl(JNIEnv *env, jstring source_, jstring target_,
                                     bool with_binder) {
    if (mix_seccomp_fd > 0) {
        return true;
    }

    mix_source = env->GetStringUTFChars(source_, nullptr);
    mix_target = env->GetStringUTFChars(target_, nullptr);
    auto release_paths = [&]() {
        if (mix_source != nullptr) {
            env->ReleaseStringUTFChars(source_, mix_source);
            mix_source = nullptr;
        }
        if (mix_target != nullptr) {
            env->ReleaseStringUTFChars(target_, mix_target);
            mix_target = nullptr;
        }
    };
    if (mix_source == nullptr || mix_target == nullptr) {
        release_paths();
        return false;
    }

    if (strlen(mix_source) < strlen(mix_target)) {
        // openat 主路径用 ADDFD 换 fd，不依赖改写调用方缓冲区；只有 openat2/回退路径改写
        // 需要原绝对路径缓冲区容纳目标路径，长度不足时由 mix_can_rewrite_remote_path 失败关闭。
        __android_log_print(ANDROID_LOG_WARN, "FPANative",
                            "mix target path longer than source, path rewrite fallback disabled");
        fpa_diag_log("bypass", "mix_path_length", "degraded",
                     "mode=addfd_only");
    }

    if (mix_containsPrivilegedProcess()){
        __android_log_print(ANDROID_LOG_ERROR, "FPANative", "mix chrome privileged_process will disable some syscall, skip set hook");
        release_paths();
        return false;
    }

    if (!mix_prepare_target_mmap()) {
        release_paths();
        return false;
    }

    // binder GOT 改写与 seccomp 是两套独立机制。GOTBinder 引擎自带安全的 binder 实现，
    // 这里的旧实现会换掉 data.ptr.buffer 指针，因此由调用方决定是否装。
    if (with_binder) {
        mix_binder_pm_redirect_register(env);
    }
    mix_capture_status_baseline();
    mix_install_sigtrap_handler();
    mix_ensure_proc_fd_apk_fd();
    mix_io_redirect_register();
    fpa_diag_log("bypass", "seccomp_install", mix_seccomp_fd > 0 ? "ok" : "failed",
                 with_binder ? "engine=fpa type=mix" : "engine=binder_engine");
    if (mix_seccomp_fd <= 0){
        __android_log_print(ANDROID_LOG_ERROR, "FPANative", "mix seccomp_fd error");
        release_paths();
        return false;
    }
    pthread_t thread;
    int create_err = pthread_create(&thread, NULL, mix_seccomp_notify_handler_thread, NULL);
    if (create_err != 0) {
        __android_log_print(ANDROID_LOG_ERROR, "FPANative",
                            "failed to create mix seccomp monitor thread: %s",
                            strerror(create_err));
        // Closing the listener prevents matching syscalls from blocking forever without a handler.
        syscall(__NR_close, mix_seccomp_fd, 0);
        mix_seccomp_fd = -1;
        release_paths();
        char detail[96];
        snprintf(detail, sizeof(detail), "engine=fpa type=mix pthread_create_errno=%d", create_err);
        fpa_diag_log("bypass", "seccomp_listener", "failed", detail);
        return false;
    }
    pthread_detach(thread);
    // 壳会枚举 /proc/self/task/*/comm（6.2.1/6.2.2 日志 seq=0 读取了监听线程的 comm），
    // 除 getdents64 隐藏监听线程外，名称也按 Android Binder 线程池格式大写 Binder:。
    char mix_thread_name[32] = {};
    snprintf(mix_thread_name, sizeof(mix_thread_name), "Binder:%d_1", static_cast<int>(getpid()));
    pthread_setname_np(thread, mix_thread_name);
    return true;
}

__attribute__((visibility("hidden")))
void mix_set_shell_guard(JNIEnv *env, jclass clazz, jboolean enable) {
    (void) env;
    (void) clazz;
    mix_shell_guard_enabled = enable ? 1 : 0;
    char detail[64] = {};
    snprintf(detail, sizeof(detail), "enabled=%d", mix_shell_guard_enabled);
    mix_native_log_line("ShellGuardDiag", detail);
}

__attribute__((visibility("hidden")))
jboolean do_io_redirect_mix(JNIEnv *env, jclass clazz, jstring source_, jstring target_) {
    // mix 档保持原行为（含旧 binder 改写），避免改变 3.8 以来的既有路径。
    return mix_io_redirect_impl(env, source_, target_, true);
}

__attribute__((visibility("hidden")))
jboolean do_io_redirect_binder_engine(JNIEnv *env, jclass clazz, jstring source_,
                                      jstring target_) {
    // GOTBinder 引擎：同样的 seccomp 重定向，但不装会换指针的旧 binder 实现，
    // binder 层由 got_binder.cpp 自己用原地改写接管。
    return mix_io_redirect_impl(env, source_, target_, false);
}
