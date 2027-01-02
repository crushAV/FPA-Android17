/*
 * Binder 层过签：拦截 libbinder.so 的 ioctl，改写 PM 查询应答。
 *
 * 关键约束：只改应答缓冲区的内容，绝不替换 data.ptr.buffer、不改 data_size、
 * 不改 offsets_size。BR_REPLY 的数据位于应用自己 mmap 的 binder 缓冲区
 * （内核 binder.c: trd->data.ptr.buffer = t->buffer->user_data），
 * 框架与驱动都按这个指针归还 buffer；一旦换成自己 malloc 的地址，
 * BC_FREE_BUFFER 阶段驱动就找不到对应 buffer，直接崩。
 */

#include "sign_bypass.h"
#include "native_diag.h"
#include "native_guard.h"

#include <android/log.h>
#include <atomic>
#include <cerrno>
#include <cinttypes>
#include <cstdio>
#include <cstring>
#include <dlfcn.h>
#include <fcntl.h>
#include <link.h>
#include <map>
#include <mutex>
#include <string>
#include <vector>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <unistd.h>

namespace got_binder {

#define GOT_BINDER_TAG "FPAGotBinder"

// 诊断日志不设编译开关：上一版把日志编译掉了，出问题只能靠行为倒推。
#define GOT_BINDER_LOG(...) \
    do { \
        __android_log_print(ANDROID_LOG_WARN, GOT_BINDER_TAG, __VA_ARGS__); \
    } while (false)

#define GOT_BINDER_INFO(...) \
    do { \
        __android_log_print(ANDROID_LOG_INFO, GOT_BINDER_TAG, __VA_ARGS__); \
    } while (false)

// ---------- binder 协议结构（与 linux/android/binder.h 一致） ----------

using binder_size_t = __u64;
using binder_uintptr_t = __u64;

constexpr unsigned long kIoctlWriteRead = _IOWR('b', 1, int);

struct binder_write_read {
    binder_size_t write_size;
    binder_size_t write_consumed;
    binder_uintptr_t write_buffer;
    binder_size_t read_size;
    binder_size_t read_consumed;
    binder_uintptr_t read_buffer;
};

struct binder_transaction_data {
    union {
        __u32 handle;
        binder_uintptr_t ptr;
    } target;
    binder_uintptr_t cookie;
    __u32 code;
    __u32 flags;
    __s32 sender_pid;
    __u32 sender_euid;
    binder_size_t data_size;
    binder_size_t offsets_size;
    union {
        struct {
            binder_uintptr_t buffer;
            binder_uintptr_t offsets;
        } ptr;
        __u8 buf[8];
    } data;
};

struct binder_transaction_data_sg {
    binder_transaction_data transaction_data;
    binder_size_t buffers_size;
};

struct binder_transaction_data_secctx {
    binder_transaction_data transaction_data;
    binder_uintptr_t secctx;
};

struct binder_pri_desc {
    __s32 priority;
    __u32 desc;
};

struct binder_pri_ptr_cookie {
    __s32 priority;
    binder_uintptr_t ptr;
    binder_uintptr_t cookie;
};

struct binder_frozen_state_info {
    binder_uintptr_t cookie;
    __u32 is_frozen;
    __u32 reserved;
};

// ioctl 命令号依赖上面结构体的 sizeof
static constexpr unsigned long kBrReply = _IOR('r', 3, binder_transaction_data);
static constexpr unsigned long kBrDeadReply = _IO('r', 5);
static constexpr unsigned long kBrTransactionComplete = _IO('r', 6);
static constexpr unsigned long kBrFailedReply = _IO('r', 17);
static constexpr unsigned long kBrFrozenReply = _IO('r', 18);
static constexpr unsigned long kBrTransactionSecCtx = _IOR('r', 2, binder_transaction_data_secctx);
static constexpr unsigned long kBcTransaction = _IOW('c', 0, binder_transaction_data);
static constexpr unsigned long kBcTransactionSg = _IOW('c', 17, binder_transaction_data_sg);

constexpr __u32 kTfOneWay = 0x01;

// -128 / -127：异常头，此时第二个 int32 是 header 长度而不是返回值。
constexpr __s32 kExHasReplyHeader = -128;
constexpr __s32 kExHasNotedAppOpsReplyHeader = -127;

enum class PmMethod : __u8 {
    None = 0,
    GetPackageInfo = 1,
    HasSigningCertificate = 2,
    CheckSignatures = 3,
};

struct PendingTxn {
    __u32 code;
    PmMethod method;
    bool one_way;
};

// ---------- 模块映射与 GOT 定位 ----------

struct ModuleSpan {
    uintptr_t lo;
    uintptr_t hi;
};

// 由 dl_iterate_phdr 给出的权威视图；不用自解析 /proc/self/maps，
// 后者取到的第一条映射行不一定是加载基址。
struct ModuleDyn {
    uintptr_t base;
    const ElfW(Dyn) *dyn;
    ModuleSpan span;
};

bool in_span(const ModuleSpan &span, uintptr_t addr, size_t len) {
    if (len == 0) {
        return false;
    }
    uintptr_t end = addr + len;
    if (end < addr) {
        return false;
    }
    return addr >= span.lo && end <= span.hi;
}

void *span_ptr(const ModuleSpan &span, uintptr_t addr, size_t len) {
    return in_span(span, addr, len) ? reinterpret_cast<void *>(addr) : nullptr;
}

bool compute_span(struct dl_phdr_info *info, ModuleSpan *out) {
    uintptr_t lo = 0;
    uintptr_t hi = 0;
    for (int i = 0; i < info->dlpi_phnum; i++) {
        const ElfW(Phdr) &ph = info->dlpi_phdr[i];
        if (ph.p_type != PT_LOAD) {
            continue;
        }
        uintptr_t start = static_cast<uintptr_t>(info->dlpi_addr) + ph.p_vaddr;
        uintptr_t end = start + ph.p_memsz;
        if (end < start) {
            continue;
        }
        if (lo == 0 || start < lo) {
            lo = start;
        }
        if (end > hi) {
            hi = end;
        }
    }
    if (lo == 0 || hi <= lo) {
        return false;
    }
    out->lo = lo;
    out->hi = hi;
    return true;
}

struct FindDynCtx {
    const char *name;
    ModuleDyn result;
    bool found;
};

bool leaf_name_matches(const char *full, const char *want) {
    if (full == nullptr || full[0] == '\0') {
        return false;
    }
    const char *leaf = strrchr(full, '/');
    leaf = leaf == nullptr ? full : leaf + 1;
    return strcmp(leaf, want) == 0;
}

int find_dyn_callback(struct dl_phdr_info *info, size_t, void *data) {
    auto *ctx = static_cast<FindDynCtx *>(data);
    if (!leaf_name_matches(info->dlpi_name, ctx->name)) {
        return 0;
    }
    ModuleSpan span{};
    if (!compute_span(info, &span)) {
        return 0;
    }
    uintptr_t dyn_addr = 0;
    for (int i = 0; i < info->dlpi_phnum; i++) {
        if (info->dlpi_phdr[i].p_type == PT_DYNAMIC) {
            dyn_addr = static_cast<uintptr_t>(info->dlpi_addr) + info->dlpi_phdr[i].p_vaddr;
            break;
        }
    }
    if (dyn_addr == 0 || span_ptr(span, dyn_addr, sizeof(ElfW(Dyn))) == nullptr) {
        return 0;
    }
    ctx->result.base = static_cast<uintptr_t>(info->dlpi_addr);
    ctx->result.dyn = reinterpret_cast<const ElfW(Dyn) *>(dyn_addr);
    ctx->result.span = span;
    ctx->found = true;
    return 1;
}

bool find_module_dyn(const char *name, ModuleDyn *out) {
    FindDynCtx ctx{name, {}, false};
    dl_iterate_phdr(find_dyn_callback, &ctx);
    if (!ctx.found) {
        return false;
    }
    *out = ctx.result;
    return true;
}

// DT_NULL 之前最多这么多项；超出说明动态段不可信。
constexpr int kMaxDynamicEntries = 512;

uintptr_t dyn_value(const ModuleDyn &mod, int64_t tag) {
    for (int i = 0; i < kMaxDynamicEntries; i++) {
        uintptr_t at = reinterpret_cast<uintptr_t>(mod.dyn) + static_cast<size_t>(i) * sizeof(ElfW(Dyn));
        if (span_ptr(mod.span, at, sizeof(ElfW(Dyn))) == nullptr) {
            return 0;
        }
        const ElfW(Dyn) &entry = mod.dyn[i];
        if (entry.d_tag == DT_NULL) {
            return 0;
        }
        if (entry.d_tag == tag) {
            return static_cast<uintptr_t>(entry.d_un.d_ptr);
        }
    }
    return 0;
}

// 动态段的 d_ptr 加载后是绝对地址，但个别实现会写成相对基址的偏移。
uintptr_t fix_elf_ptr(const ModuleDyn &mod, uintptr_t value) {
    if (value == 0) {
        return 0;
    }
    if (in_span(mod.span, value, 1)) {
        return value;
    }
    if (in_span(mod.span, mod.base + value, 1)) {
        return mod.base + value;
    }
    return 0;
}

// 在重定位表里找 symbol 对应的槽位；任何一步越界都放弃。
uintptr_t find_symbol_slot(const ModuleDyn &mod, uintptr_t table, size_t size,
                           int plt_type, const char *symbol) {
    if (table == 0 || size == 0) {
        return 0;
    }
    if (span_ptr(mod.span, table, size) == nullptr) {
        return 0;
    }
    uintptr_t symtab = fix_elf_ptr(mod, dyn_value(mod, DT_SYMTAB));
    uintptr_t strtab = fix_elf_ptr(mod, dyn_value(mod, DT_STRTAB));
    if (symtab == 0 || strtab == 0) {
        return 0;
    }

    size_t entry_size = (plt_type == DT_REL) ? sizeof(ElfW(Rel)) : sizeof(ElfW(Rela));
    size_t count = size / entry_size;
    for (size_t i = 0; i < count; i++) {
        uintptr_t at = table + i * entry_size;
        if (span_ptr(mod.span, at, entry_size) == nullptr) {
            return 0;
        }
        uintptr_t r_info = 0;
        uintptr_t r_offset = 0;
        if (plt_type == DT_REL) {
            const ElfW(Rel) *rel = reinterpret_cast<const ElfW(Rel) *>(at);
            r_info = rel->r_info;
            r_offset = rel->r_offset;
        } else {
            const ElfW(Rela) *rela = reinterpret_cast<const ElfW(Rela) *>(at);
            r_info = rela->r_info;
            r_offset = rela->r_offset;
        }

        uint32_t idx = ELF64_R_SYM(r_info);
        uintptr_t sym_at = symtab + static_cast<size_t>(idx) * sizeof(ElfW(Sym));
        if (span_ptr(mod.span, sym_at, sizeof(ElfW(Sym))) == nullptr) {
            continue;
        }
        const ElfW(Sym) *sym = reinterpret_cast<const ElfW(Sym) *>(sym_at);
        uintptr_t name_at = strtab + sym->st_name;
        size_t need = strlen(symbol) + 1;
        if (span_ptr(mod.span, name_at, need) == nullptr) {
            continue;
        }
        if (strcmp(reinterpret_cast<const char *>(name_at), symbol) != 0) {
            continue;
        }
        uintptr_t slot = mod.base + r_offset;
        if (span_ptr(mod.span, slot, sizeof(void *)) == nullptr) {
            GOT_BINDER_LOG("slot for %s outside mapping (%p)", symbol,
                           reinterpret_cast<void *>(slot));
            return 0;
        }
        return slot;
    }
    return 0;
}

uintptr_t find_got_entry(const char *libname, const char *symbol) {
    ModuleDyn mod{};
    if (!find_module_dyn(libname, &mod)) {
        GOT_BINDER_LOG("%s not mapped", libname);
        return 0;
    }

    int plt_type = static_cast<int>(dyn_value(mod, DT_PLTREL));
    if (plt_type != DT_REL && plt_type != DT_RELA) {
        plt_type = DT_RELA;
    }

    uintptr_t jmprel = fix_elf_ptr(mod, dyn_value(mod, DT_JMPREL));
    size_t pltrelsz = dyn_value(mod, DT_PLTRELSZ);
    uintptr_t rela = fix_elf_ptr(mod, dyn_value(mod, DT_RELA));
    size_t relasz = dyn_value(mod, DT_RELASZ);
    uintptr_t rel = fix_elf_ptr(mod, dyn_value(mod, DT_REL));
    size_t relsz = dyn_value(mod, DT_RELSZ);

    uintptr_t slot = find_symbol_slot(mod, jmprel, pltrelsz, plt_type, symbol);
    if (slot == 0) {
        slot = find_symbol_slot(mod, rela, relasz, DT_RELA, symbol);
    }
    if (slot == 0) {
        slot = find_symbol_slot(mod, rel, relsz, DT_REL, symbol);
    }
    if (slot == 0) {
        GOT_BINDER_LOG("%s symbol %s not present in relocation tables", libname, symbol);
    }
    return slot;
}

// 从 /proc/self/maps 取该地址所在段的权限位，供 mprotect 还原。
int page_protection(uintptr_t addr) {
    FILE *fp = fopen("/proc/self/maps", "r");
    if (fp == nullptr) {
        return -1;
    }
    char line[512];
    int prot = -1;
    while (fgets(line, sizeof(line), fp) != nullptr) {
        unsigned long start = 0;
        unsigned long end = 0;
        char perms[8] = {};
        if (sscanf(line, "%lx-%lx %7s", &start, &end, perms) != 3) {
            continue;
        }
        if (addr < static_cast<uintptr_t>(start) || addr >= static_cast<uintptr_t>(end)) {
            continue;
        }
        prot = 0;
        if (perms[0] == 'r') prot |= PROT_READ;
        if (perms[1] == 'w') prot |= PROT_WRITE;
        if (perms[2] == 'x') prot |= PROT_EXEC;
        break;
    }
    fclose(fp);
    return prot;
}

// 只改 GOT 槽位本身。还原页权限用原权限位，
// 统一改回 PROT_READ 会把可执行页降级。
bool patch_got(uintptr_t slot, void *replace, void **origin) {
    if (slot == 0) {
        return false;
    }
    // 防御性校验：槽位必须按指针宽度对齐、落在可读映射内且原值可读。
    if ((slot % sizeof(void *)) != 0 || !fpa_validate_pointer_range(slot, sizeof(void *), false)) {
        GOT_BINDER_LOG("patch_got rejected invalid slot %p", reinterpret_cast<void *>(slot));
        fpa_diag_log("gotbinder", "got_patch", "failed", "invalid_slot_or_alignment");
        return false;
    }
    long page_size = sysconf(_SC_PAGESIZE);
    if (page_size <= 0) {
        return false;
    }
    uintptr_t page = slot & ~(static_cast<uintptr_t>(page_size) - 1);
    int saved = page_protection(page);
    if (saved < 0 || (saved & PROT_READ) == 0) {
        GOT_BINDER_LOG("page %p not found or unreadable in maps", reinterpret_cast<void *>(page));
        fpa_diag_log("gotbinder", "got_patch", "failed", "page_mapping_unreadable");
        return false;
    }
    if (mprotect(reinterpret_cast<void *>(page), static_cast<size_t>(page_size),
                 saved | PROT_WRITE) != 0) {
        GOT_BINDER_LOG("mprotect rw failed: %s", strerror(errno));
        fpa_diag_log("gotbinder", "got_patch", "failed", "mprotect_rw_failed");
        return false;
    }
    auto **cell = reinterpret_cast<void **>(slot);
    void *old = *cell;
    if (old == nullptr || old == replace) {
        mprotect(reinterpret_cast<void *>(page), static_cast<size_t>(page_size), saved);
        GOT_BINDER_LOG("patch_got unexpected old=%p", old);
        fpa_diag_log("gotbinder", "got_patch", "failed", "old_pointer_invalid");
        return false;
    }
    *cell = replace;
    __builtin___clear_cache(reinterpret_cast<char *>(page),
                            reinterpret_cast<char *>(page + static_cast<uintptr_t>(page_size)));
    // 影子校验：写入后重新读取入口指针，确认内存中的值确实是替换函数。
    void *shadow = *cell;
    bool write_ok = (shadow == replace);
    int restore_rc = mprotect(reinterpret_cast<void *>(page), static_cast<size_t>(page_size), saved);
    int restored_prot = page_protection(page);
    bool restore_ok = restore_rc == 0 && restored_prot == saved;
    if (!write_ok || !restore_ok) {
        GOT_BINDER_LOG("patch_got shadow verify failed write_ok=%d restore_ok=%d got=%p expect=%p",
                       write_ok ? 1 : 0, restore_ok ? 1 : 0, shadow, replace);
        fpa_diag_log("gotbinder", "got_patch", "failed",
                     !write_ok ? "shadow_verify_write_mismatch" : "page_protect_restore_failed");
        // 尽量回滚为原值，避免留下半改写状态。
        if (!write_ok) {
            if (mprotect(reinterpret_cast<void *>(page), static_cast<size_t>(page_size),
                         saved | PROT_WRITE) == 0) {
                *cell = old;
                __builtin___clear_cache(reinterpret_cast<char *>(page),
                                        reinterpret_cast<char *>(page + static_cast<uintptr_t>(page_size)));
                mprotect(reinterpret_cast<void *>(page), static_cast<size_t>(page_size), saved);
            }
        }
        return false;
    }
    if (origin != nullptr) {
        *origin = old;
    }
    fpa_diag_log("gotbinder", "got_patch", "ok", "shadow_verify_ok prot_restored=true");
    return true;
}

// ---------- 状态 ----------

std::mutex g_lock;
bool g_installed = false;
int (*g_original_ioctl)(int, unsigned long, void *) = nullptr;

// Binder 同步调用在同线程内按 LIFO 配对；BC_TRANSACTION 的 cookie 通常是 0，
// 不能依赖 cookie 区分事务。这里记录该线程所有同步请求（含非 PM 请求），
// 这样 BR_REPLY 到达时能按栈顶准确对应，不会把 PM 请求提前清掉或错配。
thread_local std::vector<PendingTxn> g_pending_stack;
constexpr size_t kMaxPendingStack = 64;

std::string g_target_package;
int g_has_signing_certificate_code = -1;
int g_has_uid_signing_certificate_code = -1;
int g_check_signatures_code = -1;
int g_get_package_info_code = -1;
int g_get_package_info_versioned_code = -1;
int g_check_uid_signatures_code = -1;
int g_self_uid = -1;
int g_level = 1;
JavaVM *g_jvm = nullptr;
jclass g_pm_sign_bypass_class = nullptr;
jmethodID g_patch_package_info_reply_method = nullptr;
std::atomic<uint32_t> g_match_log_count{0};
std::atomic<uint32_t> g_patch_log_count{0};

// ---------- 缓冲区访问 ----------

bool range_accessible(uintptr_t addr, size_t len, bool need_write) {
    if (addr == 0 || len == 0 || addr + len < addr) {
        return false;
    }
    FILE *fp = fopen("/proc/self/maps", "r");
    if (fp == nullptr) {
        return false;
    }
    char line[512];
    uintptr_t want_end = addr + len;
    bool ok = false;
    while (fgets(line, sizeof(line), fp) != nullptr) {
        uintptr_t start = 0;
        uintptr_t end = 0;
        char perms[8] = {};
        if (sscanf(line, "%" SCNxPTR "-%" SCNxPTR " %7s", &start, &end, perms) != 3) {
            continue;
        }
        if (addr >= start && want_end <= end && perms[0] == 'r'
                && (!need_write || perms[1] == 'w')) {
            ok = true;
            break;
        }
    }
    fclose(fp);
    return ok;
}

bool range_readable(uintptr_t addr, size_t len) {
    return range_accessible(addr, len, false);
}

bool range_writable(uintptr_t addr, size_t len) {
    return range_accessible(addr, len, true);
}

// ---------- 事务识别 ----------

// transaction data 开头是 interface descriptor（String16），以此确认是 IPackageManager；
// 同时输出第一个参数相对 data buffer 的偏移（AIDL descriptor 后的参数区）。
bool pm_request_arg_offset(const binder_transaction_data *txn, size_t *arg_offset) {
    if (txn == nullptr || txn->data.ptr.buffer == 0) {
        return false;
    }
    uintptr_t buf = static_cast<uintptr_t>(txn->data.ptr.buffer);
    size_t size = static_cast<size_t>(txn->data_size);
    if (size < 12 || !range_readable(buf, size)) {
        return false;
    }
    const auto *data = reinterpret_cast<const uint8_t *>(buf);
    // String16: int32 字符数（不含结尾），随后 UTF-16 内容 + 2 字节结尾 0，按 4 字节对齐。
    int32_t chars = 0;
    memcpy(&chars, data, sizeof(chars));
    if (chars <= 0) {
        return false;
    }
    size_t iface_len = sizeof("android.content.pm.IPackageManager") - 1;
    if (static_cast<size_t>(chars) != iface_len) {
        return false;
    }
    size_t content_bytes = static_cast<size_t>(chars) * 2;
    size_t raw_header = 4 + content_bytes + 2;
    if (raw_header > size) {
        return false;
    }
    static const char kIface[] = "android.content.pm.IPackageManager";
    if (!range_readable(buf + 4, content_bytes)) {
        return false;
    }
    const auto *utf16 = reinterpret_cast<const char16_t *>(data + 4);
    for (size_t i = 0; i < iface_len; i++) {
        if (utf16[i] != static_cast<char16_t>(kIface[i])) {
            return false;
        }
    }
    size_t header = (raw_header + 3) & ~static_cast<size_t>(3);
    if (header > size) {
        return false;
    }
    if (arg_offset != nullptr) {
        *arg_offset = header;
    }
    return true;
}

bool data_has_interface(const binder_transaction_data *txn) {
    return pm_request_arg_offset(txn, nullptr);
}

// request data 里是否含目标包名的 UTF-16 串，用来确认是针对本应用。
bool data_contains_package(const binder_transaction_data *txn) {
    if (g_target_package.empty()) {
        return false;
    }
    uintptr_t buf = static_cast<uintptr_t>(txn->data.ptr.buffer);
    size_t size = static_cast<size_t>(txn->data_size);
    if (buf == 0 || size < 8 || !range_readable(buf, size)) {
        return false;
    }
    const auto *data = reinterpret_cast<const uint8_t *>(buf);
    size_t pkg_len = g_target_package.size();
    if (size < pkg_len * 2) {
        return false;
    }
    for (size_t off = 0; off + pkg_len * 2 <= size; off += 2) {
        const auto *utf16 = reinterpret_cast<const char16_t *>(data + off);
        bool same = true;
        for (size_t i = 0; i < pkg_len; i++) {
            if (utf16[i] != static_cast<char16_t>(g_target_package[i])) {
                same = false;
                break;
            }
        }
        if (same) {
            return true;
        }
    }
    return false;
}

// 无包名的 UID 查询（checkUidSignatures / hasUidSigningCertificate）：
// 第一个 int32 是请求 UID；checkUidSignatures 第二个 int32 是另一个 UID。
bool data_request_has_self_uid(const binder_transaction_data *txn, bool check_second) {
    if (g_self_uid < 0 || txn == nullptr) {
        return false;
    }
    size_t off = 0;
    if (!pm_request_arg_offset(txn, &off)) {
        return false;
    }
    uintptr_t buf = static_cast<uintptr_t>(txn->data.ptr.buffer);
    size_t size = static_cast<size_t>(txn->data_size);
    if (off + sizeof(int32_t) > size
            || !range_readable(buf + off, sizeof(int32_t))) {
        return false;
    }
    int32_t uid = 0;
    memcpy(&uid, reinterpret_cast<const void *>(buf + off), sizeof(uid));
    if (uid == g_self_uid) {
        return true;
    }
    if (!check_second || off + sizeof(int32_t) * 2 > size
            || !range_readable(buf + off + sizeof(int32_t), sizeof(int32_t))) {
        return false;
    }
    memcpy(&uid, reinterpret_cast<const void *>(buf + off + sizeof(int32_t)), sizeof(uid));
    return uid == g_self_uid;
}

bool code_matches(int configured, uint32_t code) {
    return configured > 0 && code == static_cast<uint32_t>(configured);
}

PmMethod classify(const binder_transaction_data *txn) {
    if (txn == nullptr || txn->data_size == 0 || txn->data.ptr.buffer == 0) {
        return PmMethod::None;
    }
    uint32_t code = txn->code;
    // 先做纯数值 code 过滤，避免给所有普通 binder 事务增加 /proc/self/maps 扫描开销。
    bool is_pm_code = code_matches(g_has_signing_certificate_code, code)
                      || code_matches(g_has_uid_signing_certificate_code, code)
                      || code_matches(g_check_signatures_code, code)
                      || code_matches(g_get_package_info_code, code)
                      || code_matches(g_get_package_info_versioned_code, code)
                      || code_matches(g_check_uid_signatures_code, code);
    if (!is_pm_code) {
        return PmMethod::None;
    }
    if (!data_has_interface(txn)) {
        return PmMethod::None;
    }
    // 带包名的查询：request 中直接包含目标包名（String 或 VersionedPackage）。
    if (code_matches(g_has_signing_certificate_code, code)) {
        return data_contains_package(txn) ? PmMethod::HasSigningCertificate : PmMethod::None;
    }
    if (code_matches(g_check_signatures_code, code)) {
        return data_contains_package(txn) ? PmMethod::CheckSignatures : PmMethod::None;
    }
    if (code_matches(g_get_package_info_code, code)
            || code_matches(g_get_package_info_versioned_code, code)) {
        return data_contains_package(txn) ? PmMethod::GetPackageInfo : PmMethod::None;
    }
    // 无包名的 UID 查询：解析 AIDL 参数区里的 uid，只拦截涉及本进程 UID 的请求。
    if (code_matches(g_has_uid_signing_certificate_code, code)) {
        return data_request_has_self_uid(txn, false)
               ? PmMethod::HasSigningCertificate : PmMethod::None;
    }
    if (code_matches(g_check_uid_signatures_code, code)) {
        return data_request_has_self_uid(txn, true)
               ? PmMethod::CheckSignatures : PmMethod::None;
    }
    return PmMethod::None;
}

// ---------- 命令扫描 ----------

size_t cmd_data_size(uint32_t cmd, bool is_read) {
    if (is_read) {
        switch (cmd) {
            case kBrReply:
                return sizeof(binder_transaction_data);
            default:
                return 0;
        }
    }
    switch (cmd) {
        case kBcTransaction:
            return sizeof(binder_transaction_data);
        case kBcTransactionSg:
            return sizeof(binder_transaction_data_sg);
        default:
            // 其余命令不关心；返回 0 会让调用方停在这条，避免误判后续字节。
            return 0;
    }
}

struct binder_uintptr_t_box {
    binder_uintptr_t value;
};

struct binder_ptr_cookie {
    binder_uintptr_t ptr;
    binder_uintptr_t cookie;
};

struct binder_handle_cookie {
    __u32 handle;
    binder_uintptr_t cookie;
} __attribute__((__packed__));

// 写入方向各命令的数据长度；无法确定的返回 SIZE_MAX 表示停止扫描。
size_t write_cmd_len(uint32_t cmd) {
    switch (cmd) {
        case kBcTransaction:
            return sizeof(binder_transaction_data);
        case kBcTransactionSg:
            return sizeof(binder_transaction_data_sg);
        case _IOW('c', 1, binder_transaction_data):
            return sizeof(binder_transaction_data);          // BC_REPLY
        case _IOW('c', 18, binder_transaction_data_sg):
            return sizeof(binder_transaction_data_sg);       // BC_REPLY_SG
        case _IOW('c', 2, __s32):
            return sizeof(__s32);                            // BC_ACQUIRE_RESULT
        case _IOW('c', 3, binder_uintptr_t):
            return sizeof(binder_uintptr_t);                 // BC_FREE_BUFFER
        case _IOW('c', 4, __u32):
        case _IOW('c', 5, __u32):
        case _IOW('c', 6, __u32):
        case _IOW('c', 7, __u32):
            return sizeof(__u32);                            // INCREFS/ACQUIRE/RELEASE/DECREFS
        case _IOW('c', 8, binder_ptr_cookie):
        case _IOW('c', 9, binder_ptr_cookie):
            return sizeof(binder_ptr_cookie);
        case _IOW('c', 10, binder_pri_desc):
            return sizeof(binder_pri_desc);                  // BC_ATTEMPT_ACQUIRE
        case _IO('c', 11):
        case _IO('c', 12):
        case _IO('c', 13):
            return 0;                                        // REGISTER/ENTER/EXIT_LOOPER
        case _IOW('c', 14, binder_handle_cookie):
        case _IOW('c', 15, binder_handle_cookie):
            return sizeof(binder_handle_cookie);
        case _IOW('c', 16, binder_uintptr_t):
            return sizeof(binder_uintptr_t);                 // BC_DEAD_BINDER_DONE
        case _IOW('c', 19, binder_handle_cookie):
        case _IOW('c', 20, binder_handle_cookie):
            return sizeof(binder_handle_cookie);
        case _IOW('c', 21, binder_uintptr_t):
            return sizeof(binder_uintptr_t);                 // BC_FREEZE_NOTIFICATION_DONE
        default:
            return SIZE_MAX;
    }
}

bool scan_write_commands(binder_write_read *bwr) {
    if (bwr == nullptr || bwr->write_buffer == 0 || bwr->write_size == 0
            || bwr->write_size > 1024 * 1024) {
        return true;
    }
    uintptr_t base = static_cast<uintptr_t>(bwr->write_buffer);
    size_t remaining = static_cast<size_t>(bwr->write_size);
    if (!range_readable(base, remaining)) {
        return true;
    }

    size_t off = 0;
    while (off + sizeof(uint32_t) <= remaining) {
        uint32_t cmd = 0;
        memcpy(&cmd, reinterpret_cast<const void *>(base + off), sizeof(cmd));
        size_t need = write_cmd_len(cmd);
        if (need == SIZE_MAX) {
            // 未知命令，无法安全跨过：停止本次扫描。
            // 这是可恢复的，下一轮 ioctl 会重新扫描。
            return false;
        }
        if (off + sizeof(uint32_t) + need > remaining) {
            return true;
        }
        if (cmd == kBcTransaction || cmd == kBcTransactionSg) {
            uintptr_t txn_at = base + off + sizeof(uint32_t);
            const auto *txn = reinterpret_cast<const binder_transaction_data *>(txn_at);
            // SG 变体的 transaction_data 就在结构体开头，两者偏移一致。
            bool one_way = (txn->flags & kTfOneWay) != 0;
            // 单向调用没有 BR_REPLY，但同样入栈并在 BR_TRANSACTION_COMPLETE 时弹出，
            // 这样后续 BR_REPLY 始终能和栈顶同步请求准确对应。
            PmMethod method = one_way ? PmMethod::None : classify(txn);
            if (g_pending_stack.size() >= kMaxPendingStack) {
                g_pending_stack.erase(g_pending_stack.begin());
            }
            g_pending_stack.push_back({txn->code, method, one_way});
            if (method != PmMethod::None) {
                uint32_t log_index = g_match_log_count.fetch_add(1);
                if (log_index < 8) {
                    char detail[192];
                    snprintf(detail, sizeof(detail),
                             "code=%u method=%d cookie=%" PRIu64,
                             txn->code, static_cast<int>(method),
                             static_cast<uint64_t>(txn->cookie));
                    fpa_diag_log("gotbinder", "got_binder_match", "ok", detail);
                }
            }
        }
        off += sizeof(uint32_t) + need;
    }
    return true;
}

// 原地改 int32 应答：不分配、不换指针、不改长度。
bool patch_int32_reply(const binder_transaction_data *txn, int32_t value) {
    if (txn->data_size < sizeof(int32_t) * 2) {
        return false;
    }
    if (txn->offsets_size != 0) {
        // 含 binder 对象引用，保守跳过
        return false;
    }
    uintptr_t buf = static_cast<uintptr_t>(txn->data.ptr.buffer);
    if (buf == 0 || !range_readable(buf, sizeof(int32_t) * 2)
            || !range_writable(buf, sizeof(int32_t) * 2)) {
        return false;
    }
    auto *ints = reinterpret_cast<int32_t *>(buf);
    int32_t exception = ints[0];
    if (exception == kExHasReplyHeader || exception == kExHasNotedAppOpsReplyHeader) {
        // 此时 ints[1] 是 header 长度，不是方法返回值
        return false;
    }
    if (exception != 0) {
        // 有异常，不应伪装成功
        return false;
    }
    ints[1] = value;
    return true;
}

// getPackageInfo 的应答是变长 Parcel。复用 Java 侧 patchPackageInfoReply 重新序列化，
// 只有结果不超过原 buffer 且不含 binder 对象时才原位回写，绝不替换 data.ptr.buffer。
bool patch_package_info_reply_inplace(binder_transaction_data *txn) {
    if (txn == nullptr || txn->data.ptr.buffer == 0 || txn->data_size == 0
            || txn->data_size > 1024 * 1024 || txn->offsets_size != 0
            || g_jvm == nullptr || g_pm_sign_bypass_class == nullptr
            || g_patch_package_info_reply_method == nullptr) {
        return false;
    }
    uintptr_t buf = static_cast<uintptr_t>(txn->data.ptr.buffer);
    size_t size = static_cast<size_t>(txn->data_size);
    if (!range_readable(buf, size) || !range_writable(buf, size)) {
        return false;
    }

    JNIEnv *env = nullptr;
    bool need_detach = false;
    if (g_jvm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) {
        if (g_jvm->AttachCurrentThread(&env, nullptr) != JNI_OK) {
            return false;
        }
        need_detach = true;
    }

    jbyteArray input = env->NewByteArray(static_cast<jsize>(size));
    if (input == nullptr) {
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
        }
        if (need_detach) {
            g_jvm->DetachCurrentThread();
        }
        return false;
    }
    env->SetByteArrayRegion(input, 0, static_cast<jsize>(size),
                            reinterpret_cast<const jbyte *>(buf));
    auto output = static_cast<jbyteArray>(env->CallStaticObjectMethod(
            g_pm_sign_bypass_class, g_patch_package_info_reply_method, input));
    env->DeleteLocalRef(input);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        if (output != nullptr) {
            env->DeleteLocalRef(output);
        }
        if (need_detach) {
            g_jvm->DetachCurrentThread();
        }
        return false;
    }
    if (output == nullptr) {
        if (need_detach) {
            g_jvm->DetachCurrentThread();
        }
        return false;
    }

    jsize output_size = env->GetArrayLength(output);
    bool result = false;
    if (output_size > 0 && static_cast<size_t>(output_size) <= size) {
        env->GetByteArrayRegion(output, 0, output_size,
                                reinterpret_cast<jbyte *>(buf));
        if (!env->ExceptionCheck()) {
            txn->data_size = static_cast<binder_size_t>(output_size);
            result = true;
        } else {
            env->ExceptionClear();
        }
    }
    env->DeleteLocalRef(output);
    if (need_detach) {
        g_jvm->DetachCurrentThread();
    }
    return result;
}

// 读取方向各命令的数据长度；SIZE_MAX 表示未知，停止扫描。
size_t read_cmd_len(uint32_t cmd) {
    switch (cmd) {
        case kBrReply:
            return sizeof(binder_transaction_data);
        case _IO('r', 1):                                // BR_OK
        case kBrDeadReply:                               // BR_DEAD_REPLY
        case kBrTransactionComplete:                     // BR_TRANSACTION_COMPLETE
        case _IO('r', 12):                               // BR_NOOP
        case _IO('r', 13):                               // BR_SPAWN_LOOPER
        case _IO('r', 14):                               // BR_FINISHED
        case kBrFailedReply:                             // BR_FAILED_REPLY
        case kBrFrozenReply:                             // BR_FROZEN_REPLY
        case _IO('r', 19):                               // BR_ONEWAY_SPAM_SUSPECT
        case _IO('r', 20):                               // BR_TRANSACTION_PENDING_FROZEN
            return 0;
        case _IOR('r', 0, __s32):
        case _IOR('r', 4, __s32):
            return sizeof(__s32);                        // BR_ERROR / BR_ACQUIRE_RESULT
        case kBrTransactionSecCtx:
            return sizeof(binder_transaction_data_secctx);
        case _IOR('r', 2, binder_transaction_data):
            return sizeof(binder_transaction_data);      // BR_TRANSACTION
        case _IOR('r', 7, binder_ptr_cookie):
        case _IOR('r', 8, binder_ptr_cookie):
        case _IOR('r', 9, binder_ptr_cookie):
        case _IOR('r', 10, binder_ptr_cookie):
            return sizeof(binder_ptr_cookie);
        case _IOR('r', 11, binder_pri_ptr_cookie):
            return sizeof(binder_pri_ptr_cookie);        // BR_ATTEMPT_ACQUIRE
        case _IOR('r', 15, binder_uintptr_t):
        case _IOR('r', 16, binder_uintptr_t):
        case _IOR('r', 22, binder_uintptr_t):
            return sizeof(binder_uintptr_t);
        case _IOR('r', 21, binder_frozen_state_info):
            return sizeof(binder_frozen_state_info);     // BR_FROZEN_BINDER
        default:
            return SIZE_MAX;
    }
}

void scan_read_commands(binder_write_read *bwr) {
    if (bwr == nullptr || bwr->read_buffer == 0 || bwr->read_consumed == 0
            || bwr->read_consumed > bwr->read_size || bwr->read_consumed > 1024 * 1024) {
        return;
    }
    uintptr_t base = static_cast<uintptr_t>(bwr->read_buffer);
    size_t remaining = static_cast<size_t>(bwr->read_consumed);
    if (!range_readable(base, remaining)) {
        return;
    }

    size_t off = 0;
    while (off + sizeof(uint32_t) <= remaining) {
        uint32_t cmd = 0;
        memcpy(&cmd, reinterpret_cast<const void *>(base + off), sizeof(cmd));
        size_t need = read_cmd_len(cmd);
        if (need == SIZE_MAX) {
            return;
        }
        if (off + sizeof(uint32_t) + need > remaining) {
            return;
        }

        if (cmd == kBrTransactionComplete) {
            // 单向事务在这里结束；同步事务的 COMPLETE 之后还会有 BR_REPLY，不能出栈。
            if (!g_pending_stack.empty() && g_pending_stack.back().one_way) {
                g_pending_stack.pop_back();
            }
            off += sizeof(uint32_t);
            continue;
        }
        if (cmd == kBrDeadReply || cmd == kBrFailedReply || cmd == kBrFrozenReply) {
            // 真正失败/死亡/冻结的 reply 才会终止栈顶事务。
            if (!g_pending_stack.empty()) {
                g_pending_stack.pop_back();
            }
            off += sizeof(uint32_t);
            continue;
        }

        if (cmd == kBrReply) {
            uintptr_t txn_at = base + off + sizeof(uint32_t);
            auto *txn = reinterpret_cast<binder_transaction_data *>(txn_at);

            PendingTxn pending{0, PmMethod::None, false};
            bool has_pending = false;
            if (!g_pending_stack.empty()) {
                pending = g_pending_stack.back();
                g_pending_stack.pop_back();
                has_pending = true;
            }
            if (has_pending && pending.method != PmMethod::None) {
                PmMethod method = pending.method;
                bool patched = false;
                const char *method_name = "unknown";
                if (method == PmMethod::HasSigningCertificate && g_level >= 1) {
                    method_name = "hasCert";
                    patched = patch_int32_reply(txn, 1);
                    if (patched) {
                        GOT_BINDER_INFO("hasSigningCertificate reply patched to 1");
                    } else {
                        GOT_BINDER_INFO("hasSigningCertificate reply not patched (size=%" PRIu64 ")",
                                        static_cast<uint64_t>(txn->data_size));
                    }
                } else if (method == PmMethod::CheckSignatures && g_level >= 1) {
                    method_name = "checkSigs";
                    patched = patch_int32_reply(txn, 0);
                    if (patched) {
                        GOT_BINDER_INFO("checkSignatures reply patched to 0");
                    }
                } else if (method == PmMethod::GetPackageInfo) {
                    method_name = "getInfo";
                    patched = patch_package_info_reply_inplace(txn);
                    if (patched) {
                        GOT_BINDER_INFO("getPackageInfo reply patched in place");
                    } else {
                        GOT_BINDER_INFO("getPackageInfo reply skipped (size=%" PRIu64
                                        " offsets=%" PRIu64 ")",
                                        static_cast<uint64_t>(txn->data_size),
                                        static_cast<uint64_t>(txn->offsets_size));
                    }
                }
                uint32_t log_index = g_patch_log_count.fetch_add(1);
                if (log_index < 8 && method != PmMethod::None) {
                    char detail[192];
                    snprintf(detail, sizeof(detail),
                             "method=%s status=%s dataSize=%" PRIu64 " offsets=%" PRIu64,
                             method_name, patched ? "ok" : "skipped",
                             static_cast<uint64_t>(txn->data_size),
                             static_cast<uint64_t>(txn->offsets_size));
                    fpa_diag_log("gotbinder", "got_binder_patch",
                                 patched ? "ok" : "skipped", detail);
                }
            }
        }
        off += sizeof(uint32_t) + need;
    }
}

int ioctl_proxy(int fd, unsigned long request, void *args) {
    if (request != kIoctlWriteRead || args == nullptr || g_original_ioctl == nullptr) {
        return g_original_ioctl(fd, request, args);
    }

    auto *bwr = static_cast<binder_write_read *>(args);
    size_t pending_before = g_pending_stack.size();
    scan_write_commands(bwr);
    int ret = g_original_ioctl(fd, request, args);
    if (ret < 0) {
        if (g_pending_stack.size() > pending_before) {
            g_pending_stack.resize(pending_before);
        }
        return ret;
    }
    scan_read_commands(bwr);
    return ret;
}

static int resolve_pm_transaction_code_jni(JNIEnv *env, const char *field_name) {
    if (env == nullptr || field_name == nullptr) {
        return -1;
    }
    jclass stub = env->FindClass("android/content/pm/IPackageManager$Stub");
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return -1;
    }
    if (stub == nullptr) {
        return -1;
    }
    jfieldID field = env->GetStaticFieldID(stub, field_name, "I");
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        env->DeleteLocalRef(stub);
        return -1;
    }
    if (field == nullptr) {
        env->DeleteLocalRef(stub);
        return -1;
    }
    jint value = env->GetStaticIntField(stub, field);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        env->DeleteLocalRef(stub);
        return -1;
    }
    env->DeleteLocalRef(stub);
    return value > 0 ? static_cast<int>(value) : -1;
}

static void load_java_helpers(JNIEnv *env) {
    if (env == nullptr || g_pm_sign_bypass_class != nullptr) {
        return;
    }
    env->GetJavaVM(&g_jvm);
    jclass local_class = env->FindClass("fpa/core/signbypass/PMSignBypass");
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return;
    }
    if (local_class == nullptr) {
        return;
    }
    g_pm_sign_bypass_class = static_cast<jclass>(env->NewGlobalRef(local_class));
    env->DeleteLocalRef(local_class);
    if (g_pm_sign_bypass_class == nullptr) {
        return;
    }
    g_patch_package_info_reply_method = env->GetStaticMethodID(
            g_pm_sign_bypass_class, "patchPackageInfoReply", "([B)[B");
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        g_patch_package_info_reply_method = nullptr;
    }
    GOT_BINDER_INFO("java getPackageInfo reply helper ready=%d",
                    g_patch_package_info_reply_method != nullptr);
}

bool install(JNIEnv *env, const std::string &target_package, int has_cert_code,
             int check_sigs_code, int get_info_code, int get_info_versioned_code,
             int check_uid_signatures_code, int has_uid_cert_code, int level) {
    std::lock_guard<std::mutex> guard(g_lock);
    g_target_package = target_package;
    g_has_signing_certificate_code = has_cert_code;
    g_has_uid_signing_certificate_code = has_uid_cert_code;
    g_check_signatures_code = check_sigs_code;
    g_get_package_info_code = get_info_code;
    g_get_package_info_versioned_code = get_info_versioned_code;
    g_check_uid_signatures_code = check_uid_signatures_code;
    g_self_uid = static_cast<int>(getuid());
    g_level = level;
    load_java_helpers(env);

    if (g_installed) {
        return true;
    }

    g_original_ioctl = reinterpret_cast<int (*)(int, unsigned long, void *)>(
            dlsym(RTLD_DEFAULT, "ioctl"));
    if (g_original_ioctl == nullptr) {
        GOT_BINDER_LOG("ioctl symbol missing");
        return false;
    }

    uintptr_t slot = find_got_entry("libbinder.so", "ioctl");
    if (slot == 0) {
        GOT_BINDER_LOG("libbinder.so ioctl GOT entry not found");
        return false;
    }

    void *old = nullptr;
    if (!patch_got(slot, reinterpret_cast<void *>(ioctl_proxy), &old)) {
        GOT_BINDER_LOG("GOT patch failed");
        return false;
    }
    g_installed = true;
    GOT_BINDER_LOG("got binder installed slot=%p target=%s level=%d",
                   reinterpret_cast<void *>(slot), g_target_package.c_str(), g_level);
    char install_detail[224];
    snprintf(install_detail, sizeof(install_detail),
             "shadow_verify_ok ioctl_got_patched=true hasCert=%d hasUidCert=%d "
             "checkSigs=%d getInfo=%d getInfoVersioned=%d checkUidSigs=%d uid=%d level=%d",
             has_cert_code, has_uid_cert_code, check_sigs_code, get_info_code,
             get_info_versioned_code, check_uid_signatures_code, g_self_uid, level);
    fpa_diag_log("gotbinder", "hook_install", "ok", install_detail);
    return true;
}

}  // namespace got_binder

extern "C" __attribute__((used, visibility("default"))) jint
fpa_read_pm_transaction_code(JNIEnv *env, jclass, jstring field_name) {
    if (env == nullptr || field_name == nullptr) {
        return -1;
    }
    const char *chars = env->GetStringUTFChars(field_name, nullptr);
    if (chars == nullptr) {
        return -1;
    }
    int value = got_binder::resolve_pm_transaction_code_jni(env, chars);
    env->ReleaseStringUTFChars(field_name, chars);
    return value;
}

extern "C" __attribute__((used, visibility("default"))) jboolean
fpa_got_binder_enable(JNIEnv *env, jclass, jstring target, jint has_cert_code,
                      jint check_sigs_code, jint get_info_code,
                      jint get_info_versioned_code, jint check_uid_signatures_code,
                      jint has_uid_cert_code, jint level) {
    if (target == nullptr) {
        return JNI_FALSE;
    }
    const char *chars = env->GetStringUTFChars(target, nullptr);
    std::string package = chars == nullptr ? "" : chars;
    if (chars != nullptr) {
        env->ReleaseStringUTFChars(target, chars);
    }
    // Java 侧解析失败时由 JNI 直接读 IPackageManager$Stub 静态字段兜底。
    if (has_cert_code <= 0) {
        has_cert_code = got_binder::resolve_pm_transaction_code_jni(
                env, "TRANSACTION_hasSigningCertificate");
    }
    if (has_uid_cert_code <= 0) {
        has_uid_cert_code = got_binder::resolve_pm_transaction_code_jni(
                env, "TRANSACTION_hasUidSigningCertificate");
    }
    if (check_sigs_code <= 0) {
        check_sigs_code = got_binder::resolve_pm_transaction_code_jni(
                env, "TRANSACTION_checkSignatures");
    }
    if (get_info_code <= 0) {
        get_info_code = got_binder::resolve_pm_transaction_code_jni(
                env, "TRANSACTION_getPackageInfo");
    }
    if (get_info_versioned_code <= 0) {
        get_info_versioned_code = got_binder::resolve_pm_transaction_code_jni(
                env, "TRANSACTION_getPackageInfoVersioned");
    }
    if (check_uid_signatures_code <= 0) {
        check_uid_signatures_code = got_binder::resolve_pm_transaction_code_jni(
                env, "TRANSACTION_checkUidSignatures");
    }
    bool ok = got_binder::install(env, package, has_cert_code, check_sigs_code,
                                  get_info_code, get_info_versioned_code,
                                  check_uid_signatures_code, has_uid_cert_code,
                                  level);
    return ok ? JNI_TRUE : JNI_FALSE;
}
