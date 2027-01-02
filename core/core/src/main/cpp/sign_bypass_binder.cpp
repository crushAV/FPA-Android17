#include "sign_bypass.h"

#include <android/log.h>
#include <cerrno>
#include <cinttypes>
#include <cstdio>
#include <cstring>
#include <fcntl.h>
#include <jni.h>
#include <link.h>
#include <map>
#include <mutex>
#include <string>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <unistd.h>
#include <utility>
#include <vector>

#define MIX_BINDER_LOG_TAG "FPANative"
#define MIX_BINDER_LOG_ENABLED 0
#define MIX_BINDER_WRITE_READ _IOWR('b', 1, struct mix_binder_write_read)
#define MIX_B_PACK_CHARS(c1, c2, c3, c4) \
    ((((c1) << 24)) | (((c2) << 16)) | (((c3) << 8)) | (c4))
#define MIX_B_TYPE_LARGE 0x85

using mix_binder_size_t = __u64;
using mix_binder_uintptr_t = __u64;

struct mix_binder_write_read {
    mix_binder_size_t write_size;
    mix_binder_size_t write_consumed;
    mix_binder_uintptr_t write_buffer;
    mix_binder_size_t read_size;
    mix_binder_size_t read_consumed;
    mix_binder_uintptr_t read_buffer;
};

struct mix_binder_transaction_data {
    union {
        __u32 handle;
        mix_binder_uintptr_t ptr;
    } target;
    mix_binder_uintptr_t cookie;
    __u32 code;
    __u32 flags;
    pid_t sender_pid;
    uid_t sender_euid;
    mix_binder_size_t data_size;
    mix_binder_size_t offsets_size;
    union {
        struct {
            mix_binder_uintptr_t buffer;
            mix_binder_uintptr_t offsets;
        } ptr;
        __u8 buf[8];
    } data;
};

struct mix_binder_transaction_data_secctx {
    mix_binder_transaction_data transaction_data;
    mix_binder_uintptr_t secctx;
};

struct mix_binder_transaction_data_sg {
    mix_binder_transaction_data transaction_data;
    mix_binder_size_t buffers_size;
};

struct mix_binder_ptr_cookie {
    mix_binder_uintptr_t ptr;
    mix_binder_uintptr_t cookie;
};

struct mix_binder_handle_cookie {
    __u32 handle;
    mix_binder_uintptr_t cookie;
} __attribute__((packed));

struct mix_binder_pri_desc {
    __s32 priority;
    __u32 desc;
};

struct mix_binder_pri_ptr_cookie {
    __s32 priority;
    mix_binder_uintptr_t ptr;
    mix_binder_uintptr_t cookie;
};

struct mix_binder_frozen_state_info {
    mix_binder_uintptr_t cookie;
    __u32 is_frozen;
    __u32 reserved;
};

enum {
    MIX_BR_OK = _IO('r', 1),
    MIX_BR_ERROR = _IOR('r', 0, __s32),
    MIX_BR_TRANSACTION_SEC_CTX = _IOR('r', 2, struct mix_binder_transaction_data_secctx),
    MIX_BR_TRANSACTION = _IOR('r', 2, struct mix_binder_transaction_data),
    MIX_BR_REPLY = _IOR('r', 3, struct mix_binder_transaction_data),
    MIX_BR_ACQUIRE_RESULT = _IOR('r', 4, __s32),
    MIX_BR_DEAD_REPLY = _IO('r', 5),
    MIX_BR_TRANSACTION_COMPLETE = _IO('r', 6),
    MIX_BR_INCREFS = _IOR('r', 7, struct mix_binder_ptr_cookie),
    MIX_BR_ACQUIRE = _IOR('r', 8, struct mix_binder_ptr_cookie),
    MIX_BR_RELEASE = _IOR('r', 9, struct mix_binder_ptr_cookie),
    MIX_BR_DECREFS = _IOR('r', 10, struct mix_binder_ptr_cookie),
    MIX_BR_ATTEMPT_ACQUIRE = _IOR('r', 11, struct mix_binder_pri_ptr_cookie),
    MIX_BR_NOOP = _IO('r', 12),
    MIX_BR_SPAWN_LOOPER = _IO('r', 13),
    MIX_BR_FINISHED = _IO('r', 14),
    MIX_BR_DEAD_BINDER = _IOR('r', 15, mix_binder_uintptr_t),
    MIX_BR_CLEAR_DEATH_NOTIFICATION_DONE = _IOR('r', 16, mix_binder_uintptr_t),
    MIX_BR_FAILED_REPLY = _IO('r', 17),
    MIX_BR_FROZEN_REPLY = _IO('r', 18),
    MIX_BR_ONEWAY_SPAM_SUSPECT = _IO('r', 19),
    MIX_BR_TRANSACTION_PENDING_FROZEN = _IO('r', 20),
    MIX_BR_FROZEN_BINDER = _IOR('r', 21, struct mix_binder_frozen_state_info),
    MIX_BR_CLEAR_FREEZE_NOTIFICATION_DONE = _IOR('r', 22, mix_binder_uintptr_t),
};

enum {
    MIX_BC_TRANSACTION = _IOW('c', 0, struct mix_binder_transaction_data),
    MIX_BC_REPLY = _IOW('c', 1, struct mix_binder_transaction_data),
    MIX_BC_ACQUIRE_RESULT = _IOW('c', 2, __s32),
    MIX_BC_FREE_BUFFER = _IOW('c', 3, mix_binder_uintptr_t),
    MIX_BC_INCREFS = _IOW('c', 4, __u32),
    MIX_BC_ACQUIRE = _IOW('c', 5, __u32),
    MIX_BC_RELEASE = _IOW('c', 6, __u32),
    MIX_BC_DECREFS = _IOW('c', 7, __u32),
    MIX_BC_INCREFS_DONE = _IOW('c', 8, struct mix_binder_ptr_cookie),
    MIX_BC_ACQUIRE_DONE = _IOW('c', 9, struct mix_binder_ptr_cookie),
    MIX_BC_ATTEMPT_ACQUIRE = _IOW('c', 10, struct mix_binder_pri_desc),
    MIX_BC_REGISTER_LOOPER = _IO('c', 11),
    MIX_BC_ENTER_LOOPER = _IO('c', 12),
    MIX_BC_EXIT_LOOPER = _IO('c', 13),
    MIX_BC_REQUEST_DEATH_NOTIFICATION = _IOW('c', 14, struct mix_binder_handle_cookie),
    MIX_BC_CLEAR_DEATH_NOTIFICATION = _IOW('c', 15, struct mix_binder_handle_cookie),
    MIX_BC_DEAD_BINDER_DONE = _IOW('c', 16, mix_binder_uintptr_t),
    MIX_BC_TRANSACTION_SG = _IOW('c', 17, struct mix_binder_transaction_data_sg),
    MIX_BC_REPLY_SG = _IOW('c', 18, struct mix_binder_transaction_data_sg),
    MIX_BC_REQUEST_FREEZE_NOTIFICATION = _IOW('c', 19, struct mix_binder_handle_cookie),
    MIX_BC_CLEAR_FREEZE_NOTIFICATION = _IOW('c', 20, struct mix_binder_handle_cookie),
    MIX_BC_FREEZE_NOTIFICATION_DONE = _IOW('c', 21, mix_binder_uintptr_t),
};

enum class MixPmMethod {
    None,
    GetPackageInfo,
    HasSigningCertificate,
    CheckSignatures,
};

enum class MixBinderHandleKind {
    Unknown,
    PackageManager,
    Other,
};

struct MixBinderTxnContext {
    MixPmMethod method = MixPmMethod::None;
    __u32 code = 0;
    bool one_way = false;
};

constexpr size_t MIX_CMD_SIZE_UNKNOWN = ~static_cast<size_t>(0);
constexpr size_t MIX_MAX_PENDING_TXN = 128;

static std::mutex mix_binder_hook_lock;
static bool mix_binder_hook_installed = false;
static int (*mix_original_ioctl)(int, unsigned long, void *) = nullptr;
static thread_local std::vector<MixBinderTxnContext> mix_pm_txn_stack;
static std::mutex mix_binder_handle_cache_lock;
static std::map<__u32, MixBinderHandleKind> mix_binder_handle_cache;
static std::mutex mix_binder_buffer_map_lock;
static std::map<mix_binder_uintptr_t, mix_binder_uintptr_t> mix_binder_replaced_buffers;
static JavaVM *mix_binder_jvm = nullptr;
static jclass mix_pm_sign_bypass_class = nullptr;
static jmethodID mix_patch_package_info_reply_method = nullptr;
static int mix_pm_code_get_package_info = -1;
static int mix_pm_code_get_package_info_versioned = -1;
static int mix_pm_code_has_signing_certificate = -1;
static int mix_pm_code_has_uid_signing_certificate = -1;
static int mix_pm_code_check_signatures = -1;
static int mix_pm_code_check_uid_signatures = -1;
static int mix_self_uid = -1;
static uint32_t mix_binder_candidate_log_count = 0;
static uint32_t mix_binder_package_skip_log_count = 0;
static std::string mix_binder_target_package;

#define MIX_BINDER_LOG(priority, ...) \
    do { \
        if (MIX_BINDER_LOG_ENABLED) { \
            __android_log_print((priority), MIX_BINDER_LOG_TAG, __VA_ARGS__); \
        } \
    } while (false)

// 地址定位失败必须留下痕迹，否则“GOT hook 没生效”只能靠后续行为倒推。
#define MIX_BINDER_WARN(...) \
    do { \
        __android_log_print(ANDROID_LOG_WARN, MIX_BINDER_LOG_TAG, __VA_ARGS__); \
    } while (false)

// ELF 解析必须落在真实映射内才能解引用：地址算错时直接读会 SIGSEGV，
// 而不是像“匹配不到符号”那样安静地失败。
struct MixMapRange {
    uintptr_t start;
    uintptr_t end;
};

struct MixModuleMaps {
    uintptr_t start;
    uintptr_t end;
    std::vector<MixMapRange> ranges;
};

// 模块的映射起点不一定是 vaddr 意义上的基址：maps 里第一行可能是 r--p 段。
// 取所有命中行的最小起始地址，并按行精确匹配文件名，避免 libbinder_ndk.so
// 因为 strstr 子串命中而被当成 libbinder.so。
static bool mix_read_module_maps(const char *libname, MixModuleMaps *out) {
    if (out == nullptr) {
        return false;
    }
    out->start = 0;
    out->end = 0;
    out->ranges.clear();

    FILE *fp = fopen("/proc/self/maps", "r");
    if (fp == nullptr) {
        return false;
    }

    char line[512];
    while (fgets(line, sizeof(line), fp) != nullptr) {
        char *path = strchr(line, '/');
        if (path == nullptr) {
            continue;
        }
        size_t path_len = strlen(path);
        while (path_len > 0 && (path[path_len - 1] == '\n' || path[path_len - 1] == '\r')) {
            path[--path_len] = '\0';
        }
        const char *leaf = strrchr(path, '/');
        leaf = leaf == nullptr ? path : leaf + 1;
        if (strcmp(leaf, libname) != 0) {
            continue;
        }

        unsigned long start = 0;
        unsigned long end = 0;
        if (sscanf(line, "%lx-%lx", &start, &end) != 2 || end <= start) {
            continue;
        }
        if (out->start == 0 || start < out->start) {
            out->start = static_cast<uintptr_t>(start);
        }
        if (end > out->end) {
            out->end = static_cast<uintptr_t>(end);
        }
        out->ranges.push_back({static_cast<uintptr_t>(start), static_cast<uintptr_t>(end)});
    }
    fclose(fp);
    return !out->ranges.empty();
}

// [addr, addr+len) 必须完整落在模块的某一段映射内。
static bool mix_module_ptr(const MixModuleMaps &maps, uintptr_t addr, size_t len) {
    if (len == 0) {
        return false;
    }
    uintptr_t end_addr = addr + len;
    if (end_addr < addr) {
        return false;
    }
    if (addr < maps.start || end_addr > maps.end) {
        return false;
    }
    for (const MixMapRange &range : maps.ranges) {
        if (addr >= range.start && end_addr <= range.end) {
            return true;
        }
    }
    return false;
}

// 动态段的 d_ptr 在加载后是绝对地址，但部分实现会写成相对基址的偏移。
// 两种都尝试一次，最终仍要求落在映射内，否则视为定位失败。
static uintptr_t mix_fix_elf_ptr(const MixModuleMaps &maps, uintptr_t base, uintptr_t value) {
    if (value == 0) {
        return 0;
    }
    if (mix_module_ptr(maps, value, 1)) {
        return value;
    }
    // DT_* 表里若存的是相对偏移，应相对 ELF 加载基址计算；
    // 首个 PT_LOAD 的 p_vaddr 非 0 时 maps.start 并不等于 base。
    uintptr_t candidate = (base != 0 ? base : maps.start) + value;
    if (mix_module_ptr(maps, candidate, 1)) {
        return candidate;
    }
    return 0;
}

// 从 maps 里读出该地址所在段的权限位，供 mprotect 还原使用。
static int mix_page_protection(uintptr_t addr) {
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

static bool mix_is_loaded_pm_code(int loaded_code, __u32 txn_code) {
    return loaded_code >= 0 && static_cast<__u32>(loaded_code) == txn_code;
}

static bool mix_is_observed_pm_code(__u32 txn_code) {
    return mix_is_loaded_pm_code(mix_pm_code_get_package_info, txn_code)
           || mix_is_loaded_pm_code(mix_pm_code_get_package_info_versioned, txn_code)
           || mix_is_loaded_pm_code(mix_pm_code_has_signing_certificate, txn_code)
           || mix_is_loaded_pm_code(mix_pm_code_has_uid_signing_certificate, txn_code)
           || mix_is_loaded_pm_code(mix_pm_code_check_signatures, txn_code)
           || mix_is_loaded_pm_code(mix_pm_code_check_uid_signatures, txn_code);
}

static MixBinderHandleKind mix_get_cached_handle_kind(__u32 handle) {
    std::lock_guard<std::mutex> lock(mix_binder_handle_cache_lock);
    auto it = mix_binder_handle_cache.find(handle);
    if (it == mix_binder_handle_cache.end()) {
        return MixBinderHandleKind::Unknown;
    }
    return it->second;
}

static void mix_set_cached_handle_kind(__u32 handle, MixBinderHandleKind kind) {
    std::lock_guard<std::mutex> lock(mix_binder_handle_cache_lock);
    mix_binder_handle_cache[handle] = kind;
}

static void mix_track_replaced_buffer(mix_binder_uintptr_t replacement,
                                      mix_binder_uintptr_t original) {
    std::lock_guard<std::mutex> lock(mix_binder_buffer_map_lock);
    mix_binder_replaced_buffers[replacement] = original;
}

static mix_binder_uintptr_t mix_restore_replaced_buffer(mix_binder_uintptr_t replacement) {
    std::lock_guard<std::mutex> lock(mix_binder_buffer_map_lock);
    auto it = mix_binder_replaced_buffers.find(replacement);
    if (it == mix_binder_replaced_buffers.end()) {
        return 0;
    }
    mix_binder_uintptr_t original = it->second;
    free(reinterpret_cast<void *>(static_cast<uintptr_t>(replacement)));
    mix_binder_replaced_buffers.erase(it);
    return original;
}

static bool mix_binder_replace_reply_data(mix_binder_transaction_data *txn,
                                          const uint8_t *data, size_t size) {
    if (txn == nullptr || data == nullptr || size == 0 || size > 1024 * 1024) {
        return false;
    }
    auto *new_data = static_cast<uint8_t *>(malloc(size));
    if (new_data == nullptr) {
        return false;
    }
    memcpy(new_data, data, size);

    mix_binder_uintptr_t original = txn->data.ptr.buffer;
    txn->data.ptr.buffer = static_cast<mix_binder_uintptr_t>(
            reinterpret_cast<uintptr_t>(new_data));
    txn->data_size = static_cast<mix_binder_size_t>(size);
    txn->data.ptr.offsets = 0;
    txn->offsets_size = 0;
    mix_track_replaced_buffer(txn->data.ptr.buffer, original);
    return true;
}

static bool mix_is_memory_range_mapped(uintptr_t addr, size_t size, bool need_write) {
    if (addr == 0 || size == 0 || addr + size < addr) {
        return false;
    }

    FILE *fp = fopen("/proc/self/maps", "r");
    if (fp == nullptr) {
        return false;
    }

    char line[512];
    uintptr_t end = addr + size;
    bool mapped = false;
    while (fgets(line, sizeof(line), fp) != nullptr) {
        uintptr_t start = 0;
        uintptr_t stop = 0;
        char perms[5] = {};
        if (sscanf(line, "%" SCNxPTR "-%" SCNxPTR " %4s", &start, &stop, perms) != 3) {
            continue;
        }
        if (addr >= start && end <= stop && perms[0] == 'r' && (!need_write || perms[1] == 'w')) {
            mapped = true;
            break;
        }
    }
    fclose(fp);
    return mapped;
}

static size_t mix_cmd_data_size(uint32_t cmd, bool is_read) {
    if (is_read) {
        switch (cmd) {
            case MIX_BR_ERROR:
            case MIX_BR_ACQUIRE_RESULT:
                return sizeof(__s32);
            case MIX_BR_TRANSACTION:
            case MIX_BR_REPLY:
                return sizeof(mix_binder_transaction_data);
            case MIX_BR_TRANSACTION_SEC_CTX:
                return sizeof(mix_binder_transaction_data_secctx);
            case MIX_BR_INCREFS:
            case MIX_BR_ACQUIRE:
            case MIX_BR_RELEASE:
            case MIX_BR_DECREFS:
                return sizeof(mix_binder_ptr_cookie);
            case MIX_BR_ATTEMPT_ACQUIRE:
                return sizeof(mix_binder_pri_ptr_cookie);
            case MIX_BR_DEAD_BINDER:
            case MIX_BR_CLEAR_DEATH_NOTIFICATION_DONE:
            case MIX_BR_CLEAR_FREEZE_NOTIFICATION_DONE:
                return sizeof(mix_binder_uintptr_t);
            case MIX_BR_FROZEN_BINDER:
                return sizeof(mix_binder_frozen_state_info);
            case MIX_BR_OK:
            case MIX_BR_DEAD_REPLY:
            case MIX_BR_TRANSACTION_COMPLETE:
            case MIX_BR_NOOP:
            case MIX_BR_SPAWN_LOOPER:
            case MIX_BR_FINISHED:
            case MIX_BR_FAILED_REPLY:
            case MIX_BR_FROZEN_REPLY:
            case MIX_BR_ONEWAY_SPAM_SUSPECT:
            case MIX_BR_TRANSACTION_PENDING_FROZEN:
                return 0;
            default:
                return MIX_CMD_SIZE_UNKNOWN;
        }
    }

    switch (cmd) {
        case MIX_BC_TRANSACTION:
        case MIX_BC_REPLY:
            return sizeof(mix_binder_transaction_data);
        case MIX_BC_ACQUIRE_RESULT:
            return sizeof(__s32);
        case MIX_BC_TRANSACTION_SG:
        case MIX_BC_REPLY_SG:
            return sizeof(mix_binder_transaction_data_sg);
        case MIX_BC_FREE_BUFFER:
        case MIX_BC_DEAD_BINDER_DONE:
        case MIX_BC_FREEZE_NOTIFICATION_DONE:
            return sizeof(mix_binder_uintptr_t);
        case MIX_BC_INCREFS:
        case MIX_BC_ACQUIRE:
        case MIX_BC_RELEASE:
        case MIX_BC_DECREFS:
            return sizeof(__u32);
        case MIX_BC_INCREFS_DONE:
        case MIX_BC_ACQUIRE_DONE:
            return sizeof(mix_binder_ptr_cookie);
        case MIX_BC_ATTEMPT_ACQUIRE:
            return sizeof(mix_binder_pri_desc);
        case MIX_BC_REQUEST_DEATH_NOTIFICATION:
        case MIX_BC_CLEAR_DEATH_NOTIFICATION:
        case MIX_BC_REQUEST_FREEZE_NOTIFICATION:
        case MIX_BC_CLEAR_FREEZE_NOTIFICATION:
            return sizeof(mix_binder_handle_cookie);
        case MIX_BC_REGISTER_LOOPER:
        case MIX_BC_ENTER_LOOPER:
        case MIX_BC_EXIT_LOOPER:
            return 0;
        default:
            return MIX_CMD_SIZE_UNKNOWN;
    }
}

static bool mix_read_utf16_ascii(const uint8_t *data, size_t size, size_t offset,
                                 int32_t *out_len, std::string *out) {
    if (offset + sizeof(int32_t) > size) {
        return false;
    }
    int32_t len = *reinterpret_cast<const int32_t *>(data + offset);
    if (len <= 0 || len > 512) {
        return false;
    }
    size_t chars_offset = offset + sizeof(int32_t);
    size_t bytes = static_cast<size_t>(len) * sizeof(uint16_t);
    if (chars_offset + bytes > size) {
        return false;
    }

    std::string value;
    value.reserve(static_cast<size_t>(len));
    auto chars = reinterpret_cast<const uint16_t *>(data + chars_offset);
    for (int32_t i = 0; i < len; i++) {
        uint16_t ch = chars[i];
        if ((ch & 0xff00) != 0) {
            return false;
        }
        char c = static_cast<char>(ch & 0xff);
        if (c < 0x20 || c > 0x7e) {
            return false;
        }
        value.push_back(c);
    }
    if (out_len != nullptr) {
        *out_len = len;
    }
    if (out != nullptr) {
        *out = value;
    }
    return true;
}

static bool mix_binder_contains_ascii(const uint8_t *data, size_t size, const char *needle) {
    size_t needle_len = strlen(needle);
    if (needle_len == 0 || size < needle_len) {
        return false;
    }
    for (size_t i = 0; i + needle_len <= size; i++) {
        if (memcmp(data + i, needle, needle_len) == 0) {
            return true;
        }
    }
    return false;
}

static bool mix_binder_contains_utf16_string(const uint8_t *data, size_t size,
                                             const std::string &needle) {
    if (needle.empty()) {
        return false;
    }
    for (size_t off = 0; off + sizeof(int32_t) + needle.size() * sizeof(uint16_t) <= size; off += 4) {
        std::string value;
        if (!mix_read_utf16_ascii(data, size, off, nullptr, &value)) {
            continue;
        }
        if (value == needle) {
            return true;
        }
    }
    return false;
}

static bool mix_binder_read_nth_utf16_string(const uint8_t *data, size_t size, int wanted_index,
                                             std::string *out, size_t *out_offset = nullptr,
                                             int32_t *out_len = nullptr) {
    if (wanted_index < 0) {
        return false;
    }
    int current_index = 0;
    for (size_t off = 0; off + sizeof(int32_t) + 8 <= size; off += 4) {
        std::string value;
        int32_t len = 0;
        if (!mix_read_utf16_ascii(data, size, off, &len, &value)) {
            continue;
        }
        if (!(value.rfind("android.", 0) == 0 || value.rfind("com.", 0) == 0
              || value.rfind("cc.", 0) == 0 || value.rfind("org.", 0) == 0
              || value.rfind("net.", 0) == 0)) {
            continue;
        }
        if (current_index == wanted_index) {
            if (out != nullptr) {
                *out = value;
            }
            if (out_offset != nullptr) {
                *out_offset = off;
            }
            if (out_len != nullptr) {
                *out_len = len;
            }
            return true;
        }
        current_index++;
    }
    return false;
}

static size_t mix_binder_align4(size_t value) {
    return (value + 3u) & ~static_cast<size_t>(3u);
}

static size_t mix_binder_after_utf16_string(size_t offset, int32_t len) {
    return mix_binder_align4(offset + sizeof(int32_t)
                             + (static_cast<size_t>(len) + 1u) * sizeof(uint16_t));
}

static bool mix_binder_find_utf16_string(const uint8_t *data, size_t size,
                                         const std::string &needle,
                                         size_t *out_offset, int32_t *out_len) {
    if (needle.empty()) {
        return false;
    }
    for (size_t off = 0; off + sizeof(int32_t) + needle.size() * sizeof(uint16_t) <= size; off += 4) {
        std::string value;
        int32_t len = 0;
        if (!mix_read_utf16_ascii(data, size, off, &len, &value)) {
            continue;
        }
        if (value == needle) {
            if (out_offset != nullptr) {
                *out_offset = off;
            }
            if (out_len != nullptr) {
                *out_len = len;
            }
            return true;
        }
    }
    return false;
}

static bool mix_binder_read_utf16_at(const uint8_t *data, size_t size, size_t offset,
                                     std::string *out, int32_t *out_len = nullptr) {
    std::string value;
    int32_t len = 0;
    if (!mix_read_utf16_ascii(data, size, offset, &len, &value)) {
        return false;
    }
    if (out != nullptr) {
        *out = value;
    }
    if (out_len != nullptr) {
        *out_len = len;
    }
    return true;
}

static bool mix_binder_read_i32_unaligned(const uint8_t *data, size_t size,
                                          size_t offset, int32_t *out) {
    if (out == nullptr || offset + sizeof(int32_t) > size) {
        return false;
    }
    int32_t value = 0;
    memcpy(&value, data + offset, sizeof(value));
    *out = value;
    return true;
}

static uint64_t mix_read_u64_unaligned(const uint8_t *data) {
    uint64_t value = 0;
    memcpy(&value, data, sizeof(value));
    return value;
}

static bool mix_binder_extract_pm_request_package(const uint8_t *data, size_t size, __u32 code,
                                                  std::string *out_package,
                                                  size_t *out_package_offset = nullptr,
                                                  int32_t *out_package_len = nullptr,
                                                  size_t *out_flags_offset = nullptr) {
    size_t token_offset = 0;
    int32_t token_len = 0;
    if (!mix_binder_find_utf16_string(data, size, "android.content.pm.IPackageManager",
                                      &token_offset, &token_len)) {
        return false;
    }

    size_t cursor = mix_binder_after_utf16_string(token_offset, token_len);
    std::string first_package;
    int32_t first_len = 0;
    size_t first_offset = cursor;

    if (mix_is_loaded_pm_code(mix_pm_code_get_package_info_versioned, code)) {
        int32_t present = 0;
        if (!mix_binder_read_i32_unaligned(data, size, cursor, &present) || present == 0) {
            return false;
        }
        cursor += sizeof(int32_t);
        first_offset = cursor;
    }

    if (!mix_binder_read_utf16_at(data, size, first_offset, &first_package, &first_len)) {
        return false;
    }

    size_t after_first = mix_binder_after_utf16_string(first_offset, first_len);
    if (out_package != nullptr) {
        *out_package = first_package;
    }
    if (out_package_offset != nullptr) {
        *out_package_offset = first_offset;
    }
    if (out_package_len != nullptr) {
        *out_package_len = first_len;
    }

    if (out_flags_offset != nullptr) {
        if (mix_is_loaded_pm_code(mix_pm_code_get_package_info, code)) {
            *out_flags_offset = after_first;
        } else if (mix_is_loaded_pm_code(mix_pm_code_get_package_info_versioned, code)) {
            *out_flags_offset = after_first + sizeof(int64_t);
        } else {
            *out_flags_offset = 0;
        }
    }

    if (mix_is_loaded_pm_code(mix_pm_code_check_signatures, code)) {
        std::string second_package;
        int32_t second_len = 0;
        size_t second_offset = after_first;
        if (mix_binder_read_utf16_at(data, size, second_offset, &second_package, &second_len)
            && second_package == mix_binder_target_package) {
            if (out_package != nullptr) {
                *out_package = second_package;
            }
            if (out_package_offset != nullptr) {
                *out_package_offset = second_offset;
            }
            if (out_package_len != nullptr) {
                *out_package_len = second_len;
            }
        }
    }

    return true;
}

static bool mix_binder_contains_signature_flag_near_package(const uint8_t *data, size_t size,
                                                            const std::string &package_name,
                                                            __u32 code) {
    if (package_name.empty()) {
        return false;
    }
    constexpr uint64_t get_signatures = 0x40;
    constexpr uint64_t get_signing_certificates = 0x08000000;

    std::string request_package;
    size_t flags_offset = 0;
    if (!mix_binder_extract_pm_request_package(data, size, code, &request_package,
                                               nullptr, nullptr, &flags_offset)
        || request_package != package_name || flags_offset == 0) {
        return false;
    }

    size_t scan_begin = flags_offset;
    size_t scan_end = scan_begin + 16;
    if (scan_end > size) {
        scan_end = size;
    }
    for (size_t pos = scan_begin; pos + sizeof(uint64_t) <= scan_end; pos += 4) {
        uint64_t flags = mix_read_u64_unaligned(data + pos);
        if ((flags & get_signatures) != 0 || (flags & get_signing_certificates) != 0) {
            return true;
        }
    }
    return false;
}

static std::string mix_binder_collect_flag_candidates_near_package(const uint8_t *data, size_t size,
                                                                   const std::string &package_name,
                                                                   __u32 code) {
    if (package_name.empty()) {
        return {};
    }

    std::string request_package;
    size_t flags_offset = 0;
    if (!mix_binder_extract_pm_request_package(data, size, code, &request_package,
                                               nullptr, nullptr, &flags_offset)
        || request_package != package_name || flags_offset == 0) {
        return {};
    }

    std::string result;
    size_t scan_begin = flags_offset;
    size_t scan_end = scan_begin + 64;
    if (scan_end > size) {
        scan_end = size;
    }
    int count = 0;
    for (size_t pos = scan_begin; pos + sizeof(uint64_t) <= scan_end && count < 16; pos += 4, count++) {
        uint64_t flags = mix_read_u64_unaligned(data + pos);
        if (!result.empty()) {
            result += ",";
        }
        char item[48] = {};
        snprintf(item, sizeof(item), "+%zu=0x%llx", pos - scan_begin,
                 static_cast<unsigned long long>(flags));
        result += item;
    }
    return result;
}

static std::string mix_binder_extract_interface(const mix_binder_transaction_data *txn) {
    if (txn == nullptr || txn->data.ptr.buffer == 0 || txn->data_size < 8 || txn->data_size > 1024 * 1024) {
        return {};
    }

    const auto *data = reinterpret_cast<const uint8_t *>(
            static_cast<uintptr_t>(txn->data.ptr.buffer));
    size_t size = static_cast<size_t>(txn->data_size);
    for (size_t off = 0; off + sizeof(int32_t) + 8 <= size; off += 4) {
        std::string value;
        if (!mix_read_utf16_ascii(data, size, off, nullptr, &value)) {
            continue;
        }
        if (value.rfind("android.", 0) == 0 || value.rfind("com.android.", 0) == 0) {
            return value;
        }
    }
    return {};
}

static bool mix_binder_request_has_self_uid(const uint8_t *data, size_t size, bool check_second) {
    if (mix_self_uid < 0 || data == nullptr) {
        return false;
    }
    size_t token_offset = 0;
    int32_t token_len = 0;
    if (!mix_binder_find_utf16_string(data, size, "android.content.pm.IPackageManager",
                                      &token_offset, &token_len)) {
        return false;
    }
    size_t cursor = mix_binder_after_utf16_string(token_offset, token_len);
    int32_t uid = 0;
    if (!mix_binder_read_i32_unaligned(data, size, cursor, &uid)) {
        return false;
    }
    if (uid == mix_self_uid) {
        return true;
    }
    if (!check_second) {
        return false;
    }
    if (!mix_binder_read_i32_unaligned(data, size, cursor + sizeof(int32_t), &uid)) {
        return false;
    }
    return uid == mix_self_uid;
}

static MixPmMethod mix_classify_pm_transaction(const mix_binder_transaction_data *txn) {
    if (txn == nullptr || txn->data.ptr.buffer == 0 || txn->data_size == 0) {
        return MixPmMethod::None;
    }
    if (!mix_is_observed_pm_code(txn->code)) {
        return MixPmMethod::None;
    }

    MixBinderHandleKind handle_kind = mix_get_cached_handle_kind(txn->target.handle);
    if (handle_kind == MixBinderHandleKind::Other) {
        return MixPmMethod::None;
    }
    if (handle_kind == MixBinderHandleKind::Unknown) {
        std::string iface = mix_binder_extract_interface(txn);
        if (iface != "android.content.pm.IPackageManager") {
            mix_set_cached_handle_kind(txn->target.handle, MixBinderHandleKind::Other);
            if (mix_binder_candidate_log_count < 8) {
                mix_binder_candidate_log_count++;
                MIX_BINDER_LOG(ANDROID_LOG_INFO,
                               "mix binder candidate handle=%u code=%u ignored iface=%s size=%" PRIu64,
                               txn->target.handle, txn->code, iface.c_str(),
                               static_cast<uint64_t>(txn->data_size));
            }
            return MixPmMethod::None;
        }
        mix_set_cached_handle_kind(txn->target.handle, MixBinderHandleKind::PackageManager);
        MIX_BINDER_LOG(ANDROID_LOG_INFO,
                       "mix binder package manager handle=%u", txn->target.handle);
    }
    if (mix_binder_target_package.empty()) {
        return MixPmMethod::None;
    }

    const auto *data = reinterpret_cast<const uint8_t *>(
            static_cast<uintptr_t>(txn->data.ptr.buffer));
    size_t size = static_cast<size_t>(txn->data_size);
    if (mix_is_loaded_pm_code(mix_pm_code_has_signing_certificate, txn->code)) {
        if (!mix_binder_contains_utf16_string(data, size, mix_binder_target_package)) {
            return MixPmMethod::None;
        }
        return MixPmMethod::HasSigningCertificate;
    }
    if (mix_is_loaded_pm_code(mix_pm_code_has_uid_signing_certificate, txn->code)) {
        return mix_binder_request_has_self_uid(data, size, false)
               ? MixPmMethod::HasSigningCertificate : MixPmMethod::None;
    }
    if (mix_is_loaded_pm_code(mix_pm_code_check_signatures, txn->code)) {
        if (!mix_binder_contains_utf16_string(data, size, mix_binder_target_package)) {
            return MixPmMethod::None;
        }
        return MixPmMethod::CheckSignatures;
    }
    if (mix_is_loaded_pm_code(mix_pm_code_check_uid_signatures, txn->code)) {
        return mix_binder_request_has_self_uid(data, size, true)
               ? MixPmMethod::CheckSignatures : MixPmMethod::None;
    }
    if (mix_is_loaded_pm_code(mix_pm_code_get_package_info, txn->code)
        || mix_is_loaded_pm_code(mix_pm_code_get_package_info_versioned, txn->code)) {
        std::string request_package;
        if (!mix_binder_extract_pm_request_package(data, size, txn->code, &request_package)
            || request_package != mix_binder_target_package) {
            if (mix_binder_package_skip_log_count < 8) {
                mix_binder_package_skip_log_count++;
                MIX_BINDER_LOG(ANDROID_LOG_INFO,
                               "mix binder pm transaction code=%u skipped by package filter request=%s target=%s",
                               txn->code, request_package.c_str(),
                               mix_binder_target_package.c_str());
            }
            return MixPmMethod::None;
        }
        if (!mix_binder_contains_signature_flag_near_package(data, size, mix_binder_target_package,
                                                             txn->code)) {
            if (mix_binder_package_skip_log_count < 8) {
                mix_binder_package_skip_log_count++;
                std::string candidates = mix_binder_collect_flag_candidates_near_package(
                        data, size, mix_binder_target_package, txn->code);
                MIX_BINDER_LOG(ANDROID_LOG_INFO,
                               "mix binder getPackageInfo code=%u skipped by flags candidates=%s",
                               txn->code, candidates.c_str());
            }
            return MixPmMethod::None;
        }
        return MixPmMethod::GetPackageInfo;
    }

    return MixPmMethod::None;
}

static bool mix_binder_write_int_reply(mix_binder_transaction_data *txn, int32_t value) {
    if (txn == nullptr || txn->data.ptr.buffer == 0
        || txn->data_size < sizeof(int32_t) * 2 || txn->data_size > 4096
        || txn->offsets_size != 0) {
        return false;
    }

    auto *data = reinterpret_cast<const uint8_t *>(static_cast<uintptr_t>(txn->data.ptr.buffer));
    size_t size = static_cast<size_t>(txn->data_size);
    if (!mix_is_memory_range_mapped(reinterpret_cast<uintptr_t>(data), size, false)) {
        return false;
    }

    auto *new_data = static_cast<uint8_t *>(malloc(size));
    if (new_data == nullptr) {
        return false;
    }
    memcpy(new_data, data, size);
    auto *ints = reinterpret_cast<int32_t *>(new_data);

    // Framework replies start with exception code 0 followed by the method result.
    // Non-zero exception (including -127/-128 header exceptions) must not be faked into success.
    if (ints[0] != 0) {
        free(new_data);
        return false;
    }
    ints[1] = value;

    bool replaced = mix_binder_replace_reply_data(txn, new_data, size);
    free(new_data);
    return replaced;
}

static bool mix_binder_patch_package_info_reply(mix_binder_transaction_data *txn) {
    if (txn == nullptr || txn->data.ptr.buffer == 0 || txn->data_size == 0
        || txn->data_size > 1024 * 1024 || txn->offsets_size != 0
        || mix_binder_jvm == nullptr || mix_pm_sign_bypass_class == nullptr
        || mix_patch_package_info_reply_method == nullptr) {
        return false;
    }

    auto *data = reinterpret_cast<const uint8_t *>(static_cast<uintptr_t>(txn->data.ptr.buffer));
    size_t size = static_cast<size_t>(txn->data_size);
    if (!mix_is_memory_range_mapped(reinterpret_cast<uintptr_t>(data), size, false)) {
        return false;
    }

    JNIEnv *env = nullptr;
    bool need_detach = false;
    if (mix_binder_jvm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) {
        if (mix_binder_jvm->AttachCurrentThread(&env, nullptr) != JNI_OK) {
            return false;
        }
        need_detach = true;
    }

    jbyteArray input = env->NewByteArray(static_cast<jsize>(size));
    if (input == nullptr) {
        if (need_detach) {
            mix_binder_jvm->DetachCurrentThread();
        }
        return false;
    }
    env->SetByteArrayRegion(input, 0, static_cast<jsize>(size),
                            reinterpret_cast<const jbyte *>(data));
    auto output = static_cast<jbyteArray>(env->CallStaticObjectMethod(
            mix_pm_sign_bypass_class, mix_patch_package_info_reply_method, input));
    env->DeleteLocalRef(input);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        if (output != nullptr) {
            env->DeleteLocalRef(output);
        }
        if (need_detach) {
            mix_binder_jvm->DetachCurrentThread();
        }
        return false;
    }
    if (output == nullptr) {
        if (need_detach) {
            mix_binder_jvm->DetachCurrentThread();
        }
        return false;
    }

    jsize output_size = env->GetArrayLength(output);
    bool result = false;
    if (output_size > 0) {
        auto *output_data = static_cast<uint8_t *>(malloc(static_cast<size_t>(output_size)));
        if (output_data != nullptr) {
            env->GetByteArrayRegion(output, 0, output_size, reinterpret_cast<jbyte *>(output_data));
            result = mix_binder_replace_reply_data(txn, output_data, static_cast<size_t>(output_size));
            free(output_data);
        }
    }
    env->DeleteLocalRef(output);
    if (need_detach) {
        mix_binder_jvm->DetachCurrentThread();
    }
    return result;
}

static void mix_process_write_commands(mix_binder_write_read *bwr) {
    if (bwr == nullptr || bwr->write_buffer == 0 || bwr->write_size == 0
        || bwr->write_size > 1024 * 1024) {
        return;
    }

    auto *ptr = reinterpret_cast<uint8_t *>(static_cast<uintptr_t>(bwr->write_buffer));
    size_t remaining = static_cast<size_t>(bwr->write_size);
    while (remaining >= sizeof(uint32_t)) {
        uint32_t cmd = *reinterpret_cast<uint32_t *>(ptr);
        size_t data_len = mix_cmd_data_size(cmd, false);
        if (data_len == MIX_CMD_SIZE_UNKNOWN) {
            break;
        }
        if (data_len > remaining - sizeof(uint32_t)) {
            break;
        }

        auto *data_ptr = ptr + sizeof(uint32_t);
        mix_binder_transaction_data *txn = nullptr;
        if (cmd == MIX_BC_TRANSACTION || cmd == MIX_BC_REPLY) {
            txn = reinterpret_cast<mix_binder_transaction_data *>(data_ptr);
        } else if (cmd == MIX_BC_TRANSACTION_SG || cmd == MIX_BC_REPLY_SG) {
            txn = &reinterpret_cast<mix_binder_transaction_data_sg *>(data_ptr)->transaction_data;
        } else if (cmd == MIX_BC_FREE_BUFFER) {
            auto *addr = reinterpret_cast<mix_binder_uintptr_t *>(data_ptr);
            mix_binder_uintptr_t original = mix_restore_replaced_buffer(*addr);
            if (original != 0) {
                MIX_BINDER_LOG(ANDROID_LOG_INFO, "mix binder restored free buffer");
                *addr = original;
            }
        }

        if (txn != nullptr && (cmd == MIX_BC_TRANSACTION || cmd == MIX_BC_TRANSACTION_SG)) {
            bool one_way = (txn->flags & 0x01) != 0;
            MixPmMethod method = one_way ? MixPmMethod::None : mix_classify_pm_transaction(txn);
            if (mix_pm_txn_stack.size() >= MIX_MAX_PENDING_TXN) {
                mix_pm_txn_stack.erase(mix_pm_txn_stack.begin());
            }
            mix_pm_txn_stack.push_back({method, txn->code, one_way});
            if (method != MixPmMethod::None) {
                MIX_BINDER_LOG(ANDROID_LOG_INFO,
                               "mix binder pm transaction code=%u method=%d",
                               txn->code, static_cast<int>(method));
            }
        }

        size_t step = sizeof(uint32_t) + data_len;
        ptr += step;
        remaining -= step;
    }
}

static void mix_process_read_commands(mix_binder_write_read *bwr) {
    if (bwr == nullptr || bwr->read_buffer == 0 || bwr->read_consumed == 0
        || bwr->read_consumed > bwr->read_size || bwr->read_consumed > 1024 * 1024) {
        return;
    }

    auto *ptr = reinterpret_cast<uint8_t *>(static_cast<uintptr_t>(bwr->read_buffer));
    size_t remaining = static_cast<size_t>(bwr->read_consumed);
    while (remaining >= sizeof(uint32_t)) {
        uint32_t cmd = *reinterpret_cast<uint32_t *>(ptr);
        size_t data_len = mix_cmd_data_size(cmd, true);
        if (data_len == MIX_CMD_SIZE_UNKNOWN) {
            break;
        }
        if (data_len > remaining - sizeof(uint32_t)) {
            break;
        }

        auto *data_ptr = ptr + sizeof(uint32_t);
        if (cmd == MIX_BR_TRANSACTION_COMPLETE && !mix_pm_txn_stack.empty()
            && mix_pm_txn_stack.back().one_way) {
            mix_pm_txn_stack.pop_back();
        } else if ((cmd == MIX_BR_DEAD_REPLY || cmd == MIX_BR_FAILED_REPLY
                    || cmd == MIX_BR_FROZEN_REPLY) && !mix_pm_txn_stack.empty()) {
            mix_pm_txn_stack.pop_back();
        }
        mix_binder_transaction_data *txn = nullptr;
        if (cmd == MIX_BR_REPLY) {
            txn = reinterpret_cast<mix_binder_transaction_data *>(data_ptr);
        }

        MixBinderTxnContext ctx;
        bool has_pending = false;
        if (txn != nullptr && !mix_pm_txn_stack.empty()) {
            ctx = mix_pm_txn_stack.back();
            mix_pm_txn_stack.pop_back();
            has_pending = true;
        }
        if (has_pending) {
            if (ctx.method == MixPmMethod::HasSigningCertificate) {
                if (mix_binder_write_int_reply(txn, 1)) {
                    MIX_BINDER_LOG(ANDROID_LOG_INFO,
                                   "mix binder patched hasSigningCertificate reply size=%" PRIu64,
                                   static_cast<uint64_t>(txn->data_size));
                } else {
                    MIX_BINDER_LOG(ANDROID_LOG_INFO,
                                   "mix binder observed hasSigningCertificate reply size=%" PRIu64,
                                   static_cast<uint64_t>(txn->data_size));
                }
            } else if (ctx.method == MixPmMethod::CheckSignatures) {
                if (mix_binder_write_int_reply(txn, 0)) {
                    MIX_BINDER_LOG(ANDROID_LOG_INFO,
                                   "mix binder patched checkSignatures reply size=%" PRIu64,
                                   static_cast<uint64_t>(txn->data_size));
                } else {
                    MIX_BINDER_LOG(ANDROID_LOG_INFO,
                                   "mix binder observed checkSignatures reply size=%" PRIu64,
                                   static_cast<uint64_t>(txn->data_size));
                }
            } else if (ctx.method == MixPmMethod::GetPackageInfo) {
                if (mix_binder_patch_package_info_reply(txn)) {
                    MIX_BINDER_LOG(ANDROID_LOG_INFO,
                                   "mix binder patched getPackageInfo reply size=%" PRIu64,
                                   static_cast<uint64_t>(txn->data_size));
                } else {
                    MIX_BINDER_LOG(ANDROID_LOG_INFO,
                                   "mix binder observed getPackageInfo reply size=%" PRIu64,
                                   static_cast<uint64_t>(txn->data_size));
                }
            }
        }

        size_t step = sizeof(uint32_t) + data_len;
        ptr += step;
        remaining -= step;
    }
}

static int mix_ioctl_proxy(int fd, unsigned long request, void *args) {
    if (request != MIX_BINDER_WRITE_READ || mix_original_ioctl == nullptr) {
        return ioctl(fd, request, args);
    }

    auto *bwr = reinterpret_cast<mix_binder_write_read *>(args);
    mix_process_write_commands(bwr);
    int ret = mix_original_ioctl(fd, request, args);
    if (ret >= 0) {
        mix_process_read_commands(bwr);
    }
    return ret;
}

// 从模块映射里定位动态段，同时回传真正的加载基址。
// maps 的最小起点未必是 ELF 头：首个段可能不从 vaddr 0 开始，
// 这时真实基址是「含 ELF 头的段起点 - 该段 p_vaddr」。
static const ElfW(Dyn) *mix_find_dynamic_segment(const MixModuleMaps &maps, uintptr_t *base_out) {
    if (base_out == nullptr) {
        return nullptr;
    }
    *base_out = 0;
    for (const MixMapRange &range : maps.ranges) {
        uintptr_t candidate = range.start;
        if (!mix_module_ptr(maps, candidate, sizeof(ElfW(Ehdr)))) {
            continue;
        }
        auto *ehdr = reinterpret_cast<const ElfW(Ehdr) *>(candidate);
        if (memcmp(ehdr->e_ident, ELFMAG, SELFMAG) != 0) {
            continue;
        }
        if (ehdr->e_phoff == 0 || ehdr->e_phnum == 0) {
            continue;
        }
        uintptr_t phdr_addr = candidate + ehdr->e_phoff;
        size_t phdr_size = static_cast<size_t>(ehdr->e_phnum) * sizeof(ElfW(Phdr));
        if (!mix_module_ptr(maps, phdr_addr, phdr_size)) {
            continue;
        }
        auto *phdr = reinterpret_cast<const ElfW(Phdr) *>(phdr_addr);
        for (int i = 0; i < ehdr->e_phnum; i++) {
            if (phdr[i].p_type != PT_DYNAMIC) {
                continue;
            }
            // p_vaddr 是相对加载基址的偏移，而不是相对当前段起点。
            uintptr_t base = candidate - phdr[i].p_vaddr;
            if (base > candidate) {
                base = candidate;
            }
            uintptr_t dyn_addr = base + phdr[i].p_vaddr;
            if (!mix_module_ptr(maps, dyn_addr, sizeof(ElfW(Dyn)))) {
                continue;
            }
            *base_out = base;
            return reinterpret_cast<const ElfW(Dyn) *>(dyn_addr);
        }
    }
    return nullptr;
}

// DT_NULL 之前最多这么多项；超出就说明动态段不可信，不再继续读。
static constexpr int kMixMaxDynamicEntries = 512;

static uintptr_t mix_dynamic_value(const ElfW(Dyn) *dyn, const MixModuleMaps &maps, int64_t tag) {
    for (int i = 0; i < kMixMaxDynamicEntries; i++) {
        uintptr_t addr = reinterpret_cast<uintptr_t>(dyn) + static_cast<size_t>(i) * sizeof(ElfW(Dyn));
        if (!mix_module_ptr(maps, addr, sizeof(ElfW(Dyn)))) {
            return 0;
        }
        const ElfW(Dyn) *entry = dyn + i;
        if (entry->d_tag == DT_NULL) {
            return 0;
        }
        if (entry->d_tag == tag) {
            return static_cast<uintptr_t>(entry->d_un.d_ptr);
        }
    }
    return 0;
}

struct MixPhdrLookupCtx {
    const char *libname;
    MixModuleMaps maps;
    uintptr_t base;
    const ElfW(Dyn) *dyn;
};

// Android 17 上 libbinder 仍可被 dl_iterate_phdr 枚举，但直接解析
// /proc/self/maps 得到的段范围可能拿不到有效的动态表指针。这里直接用
// linker 提供的加载基址和 PT_LOAD 范围，避免依赖 maps 的文本格式。
static int mix_phdr_lookup_cb(struct dl_phdr_info *info, size_t, void *data) {
    auto *ctx = static_cast<MixPhdrLookupCtx *>(data);
    if (ctx == nullptr || info == nullptr || info->dlpi_name == nullptr
        || info->dlpi_name[0] == '\0') {
        return 0;
    }
    const char *leaf = strrchr(info->dlpi_name, '/');
    leaf = leaf == nullptr ? info->dlpi_name : leaf + 1;
    if (strcmp(leaf, ctx->libname) != 0) {
        return 0;
    }

    MixModuleMaps maps = {};
    uintptr_t base = static_cast<uintptr_t>(info->dlpi_addr);
    const ElfW(Phdr) *dyn_phdr = nullptr;
    for (int i = 0; i < info->dlpi_phnum; i++) {
        const ElfW(Phdr) &ph = info->dlpi_phdr[i];
        if (ph.p_type == PT_DYNAMIC) {
            dyn_phdr = &ph;
            continue;
        }
        if (ph.p_type != PT_LOAD || ph.p_memsz == 0) {
            continue;
        }
        uintptr_t start = base + static_cast<uintptr_t>(ph.p_vaddr);
        uintptr_t end = start + static_cast<uintptr_t>(ph.p_memsz);
        if (end <= start) {
            continue;
        }
        maps.ranges.push_back({start, end});
        if (maps.start == 0 || start < maps.start) {
            maps.start = start;
        }
        if (end > maps.end) {
            maps.end = end;
        }
    }
    if (dyn_phdr == nullptr || maps.ranges.empty()) {
        return 0;
    }
    uintptr_t dyn_addr = base + static_cast<uintptr_t>(dyn_phdr->p_vaddr);
    if (!mix_module_ptr(maps, dyn_addr, sizeof(ElfW(Dyn)))) {
        return 0;
    }
    ctx->maps = std::move(maps);
    ctx->base = base;
    ctx->dyn = reinterpret_cast<const ElfW(Dyn) *>(dyn_addr);
    return 1;
}

// 定位 GOT 槽位。优先用 dl_iterate_phdr 的 PT_LOAD 范围；失败再回退到
// /proc/self/maps 解析，兼容旧设备和特殊加载路径。
static uintptr_t mix_find_got_entry(const char *libname, const char *symbol) {
    MixModuleMaps maps = {};
    uintptr_t base = 0;
    const ElfW(Dyn) *dyn = nullptr;

    MixPhdrLookupCtx ctx = {};
    ctx.libname = libname;
    if (dl_iterate_phdr(mix_phdr_lookup_cb, &ctx) != 0 && ctx.dyn != nullptr) {
        maps = std::move(ctx.maps);
        base = ctx.base;
        dyn = ctx.dyn;
    } else {
        if (!mix_read_module_maps(libname, &maps)) {
            MIX_BINDER_WARN("mix got lookup: %s not mapped", libname);
            return 0;
        }
        dyn = mix_find_dynamic_segment(maps, &base);
        if (dyn == nullptr) {
            MIX_BINDER_WARN("mix got lookup: %s dynamic segment not found (start=%p)",
                            libname, reinterpret_cast<void *>(maps.start));
            return 0;
        }
    }

    uintptr_t symtab = mix_fix_elf_ptr(maps, base, mix_dynamic_value(dyn, maps, DT_SYMTAB));
    uintptr_t strtab = mix_fix_elf_ptr(maps, base, mix_dynamic_value(dyn, maps, DT_STRTAB));
    uintptr_t jmprel = mix_fix_elf_ptr(maps, base, mix_dynamic_value(dyn, maps, DT_JMPREL));
    size_t pltrelsz = mix_dynamic_value(dyn, maps, DT_PLTRELSZ);
    uintptr_t rel = mix_fix_elf_ptr(maps, base, mix_dynamic_value(dyn, maps, DT_REL));
    size_t relsz = mix_dynamic_value(dyn, maps, DT_RELSZ);
    uintptr_t rela = mix_fix_elf_ptr(maps, base, mix_dynamic_value(dyn, maps, DT_RELA));
    size_t relasz = mix_dynamic_value(dyn, maps, DT_RELASZ);
    int plt_type = static_cast<int>(mix_dynamic_value(dyn, maps, DT_PLTREL));
    if (symtab == 0 || strtab == 0) {
        MIX_BINDER_WARN("mix got lookup: %s symtab/strtab outside mapping", libname);
        return 0;
    }

    auto find_in_rela = [&](uintptr_t table, size_t size) -> uintptr_t {
        if (table == 0 || size == 0) {
            return 0;
        }
        if (!mix_module_ptr(maps, table, size)) {
            MIX_BINDER_WARN("mix got lookup: rela table outside mapping (%p, %zu)",
                            reinterpret_cast<void *>(table), size);
            return 0;
        }
        size_t count = size / sizeof(ElfW(Rela));
        auto *entries = reinterpret_cast<const ElfW(Rela) *>(table);
        auto *syms = reinterpret_cast<const ElfW(Sym) *>(symtab);
        auto *strings = reinterpret_cast<const char *>(strtab);
        for (size_t i = 0; i < count; i++) {
            uint32_t idx = ELF64_R_SYM(entries[i].r_info);
            size_t sym_off = static_cast<size_t>(idx) * sizeof(ElfW(Sym));
            if (!mix_module_ptr(maps, symtab + sym_off, sizeof(ElfW(Sym)))) {
                continue;
            }
            const char *name = strings + syms[idx].st_name;
            if (!mix_module_ptr(maps, reinterpret_cast<uintptr_t>(name), strlen(symbol) + 1)) {
                continue;
            }
            if (strcmp(name, symbol) == 0) {
                uintptr_t slot = base + entries[i].r_offset;
                if (!mix_module_ptr(maps, slot, sizeof(void *))) {
                    MIX_BINDER_WARN("mix got lookup: slot for %s outside mapping (%p)",
                                    symbol, reinterpret_cast<void *>(slot));
                    return 0;
                }
                return slot;
            }
        }
        return 0;
    };

    auto find_in_rel = [&](uintptr_t table, size_t size) -> uintptr_t {
        if (table == 0 || size == 0) {
            return 0;
        }
        if (!mix_module_ptr(maps, table, size)) {
            MIX_BINDER_WARN("mix got lookup: rel table outside mapping (%p, %zu)",
                            reinterpret_cast<void *>(table), size);
            return 0;
        }
        size_t count = size / sizeof(ElfW(Rel));
        auto *entries = reinterpret_cast<const ElfW(Rel) *>(table);
        auto *syms = reinterpret_cast<const ElfW(Sym) *>(symtab);
        auto *strings = reinterpret_cast<const char *>(strtab);
        for (size_t i = 0; i < count; i++) {
            uint32_t idx = ELF64_R_SYM(entries[i].r_info);
            size_t sym_off = static_cast<size_t>(idx) * sizeof(ElfW(Sym));
            if (!mix_module_ptr(maps, symtab + sym_off, sizeof(ElfW(Sym)))) {
                continue;
            }
            const char *name = strings + syms[idx].st_name;
            if (!mix_module_ptr(maps, reinterpret_cast<uintptr_t>(name), strlen(symbol) + 1)) {
                continue;
            }
            if (strcmp(name, symbol) == 0) {
                uintptr_t slot = base + entries[i].r_offset;
                if (!mix_module_ptr(maps, slot, sizeof(void *))) {
                    MIX_BINDER_WARN("mix got lookup: slot for %s outside mapping (%p)",
                                    symbol, reinterpret_cast<void *>(slot));
                    return 0;
                }
                return slot;
            }
        }
        return 0;
    };

    uintptr_t got = 0;
    if (plt_type == DT_RELA) {
        got = find_in_rela(jmprel, pltrelsz);
    } else if (plt_type == DT_REL) {
        got = find_in_rel(jmprel, pltrelsz);
    }
    if (got == 0) {
        got = find_in_rela(rela, relasz);
    }
    if (got == 0) {
        got = find_in_rel(rel, relsz);
    }
    if (got == 0) {
        // 表都读到了却没命中，说明重定位表里确实没有这个符号。
        MIX_BINDER_WARN("mix got lookup: %s symbol %s not present in relocation tables",
                        libname, symbol);
    }
    return got;
}

// 改写 GOT 槽位。还原页权限时要用原来的权限位，
// 统一改回 PROT_READ 会把可执行页降级成不可执行。
static bool mix_patch_got(uintptr_t got_addr, void *replace, void **origin) {
    if (got_addr == 0) {
        return false;
    }
    long page_size = sysconf(_SC_PAGESIZE);
    if (page_size <= 0) {
        return false;
    }
    uintptr_t page = got_addr & ~(static_cast<uintptr_t>(page_size) - 1);
    int saved_prot = mix_page_protection(page);
    if (saved_prot < 0) {
        MIX_BINDER_WARN("mix got patch: page %p not found in maps",
                        reinterpret_cast<void *>(page));
        return false;
    }
    if (mprotect(reinterpret_cast<void *>(page), static_cast<size_t>(page_size),
                 saved_prot | PROT_WRITE) != 0) {
        MIX_BINDER_WARN("mix got patch: mprotect rw failed: %s", strerror(errno));
        return false;
    }
    auto **slot = reinterpret_cast<void **>(got_addr);
    void *old = *slot;
    *slot = replace;
    __builtin___clear_cache(reinterpret_cast<char *>(page),
                            reinterpret_cast<char *>(page + static_cast<uintptr_t>(page_size)));
    if (mprotect(reinterpret_cast<void *>(page), static_cast<size_t>(page_size), saved_prot) != 0) {
        MIX_BINDER_WARN("mix got patch: restore prot failed: %s", strerror(errno));
    }
    if (origin != nullptr) {
        *origin = old;
    }
    return true;
}

static int mix_get_pm_stub_transaction_code(JNIEnv *env, jclass stub_class, const char *name) {
    if (env == nullptr || stub_class == nullptr) {
        return -1;
    }
    jfieldID field = env->GetStaticFieldID(stub_class, name, "I");
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return -1;
    }
    if (field == nullptr) {
        return -1;
    }
    return env->GetStaticIntField(stub_class, field);
}

static void mix_load_pm_transaction_codes(JNIEnv *env) {
    if (env == nullptr) {
        return;
    }
    jclass stub_class = env->FindClass("android/content/pm/IPackageManager$Stub");
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return;
    }
    if (stub_class == nullptr) {
        return;
    }

    mix_pm_code_get_package_info = mix_get_pm_stub_transaction_code(
            env, stub_class, "TRANSACTION_getPackageInfo");
    mix_pm_code_get_package_info_versioned = mix_get_pm_stub_transaction_code(
            env, stub_class, "TRANSACTION_getPackageInfoVersioned");
    mix_pm_code_has_signing_certificate = mix_get_pm_stub_transaction_code(
            env, stub_class, "TRANSACTION_hasSigningCertificate");
    mix_pm_code_has_uid_signing_certificate = mix_get_pm_stub_transaction_code(
            env, stub_class, "TRANSACTION_hasUidSigningCertificate");
    mix_pm_code_check_signatures = mix_get_pm_stub_transaction_code(
            env, stub_class, "TRANSACTION_checkSignatures");
    mix_pm_code_check_uid_signatures = mix_get_pm_stub_transaction_code(
            env, stub_class, "TRANSACTION_checkUidSignatures");

    env->DeleteLocalRef(stub_class);
    MIX_BINDER_LOG(ANDROID_LOG_INFO,
                   "mix binder pm codes get=%d getVersioned=%d hasCert=%d hasUidCert=%d check=%d checkUid=%d",
                   mix_pm_code_get_package_info,
                   mix_pm_code_get_package_info_versioned,
                   mix_pm_code_has_signing_certificate,
                   mix_pm_code_has_uid_signing_certificate,
                   mix_pm_code_check_signatures,
                   mix_pm_code_check_uid_signatures);
}

static void mix_load_target_package(JNIEnv *env) {
    if (env == nullptr) {
        return;
    }
    jclass app_env_class = env->FindClass("fpa/hook/AppEnv");
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return;
    }
    if (app_env_class == nullptr) {
        return;
    }

    jfieldID package_field = env->GetStaticFieldID(app_env_class, "packageName", "Ljava/lang/String;");
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        env->DeleteLocalRef(app_env_class);
        return;
    }
    auto package_name = static_cast<jstring>(env->GetStaticObjectField(app_env_class, package_field));
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        env->DeleteLocalRef(app_env_class);
        return;
    }
    if (package_name != nullptr) {
        const char *chars = env->GetStringUTFChars(package_name, nullptr);
        if (chars != nullptr) {
            mix_binder_target_package = chars;
            env->ReleaseStringUTFChars(package_name, chars);
        }
        env->DeleteLocalRef(package_name);
    }
    env->DeleteLocalRef(app_env_class);

    MIX_BINDER_LOG(ANDROID_LOG_INFO,
                   "mix binder target package=%s", mix_binder_target_package.c_str());
}

static void mix_load_java_helpers(JNIEnv *env) {
    if (env == nullptr) {
        return;
    }
    env->GetJavaVM(&mix_binder_jvm);
    jclass local_class = env->FindClass("fpa/core/signbypass/PMSignBypass");
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        return;
    }
    if (local_class == nullptr) {
        return;
    }
    mix_pm_sign_bypass_class = static_cast<jclass>(env->NewGlobalRef(local_class));
    env->DeleteLocalRef(local_class);
    if (mix_pm_sign_bypass_class == nullptr) {
        return;
    }
    mix_patch_package_info_reply_method = env->GetStaticMethodID(
            mix_pm_sign_bypass_class, "patchPackageInfoReply", "([B)[B");
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        mix_patch_package_info_reply_method = nullptr;
    }
    MIX_BINDER_LOG(ANDROID_LOG_INFO,
                   "mix binder java helper ready=%d",
                   mix_patch_package_info_reply_method != nullptr);
}

__attribute__((visibility("hidden")))
void mix_binder_pm_redirect_register(JNIEnv *env) {
    std::lock_guard<std::mutex> lock(mix_binder_hook_lock);
    if (mix_binder_hook_installed) {
        return;
    }

    mix_self_uid = static_cast<int>(getuid());
    mix_load_pm_transaction_codes(env);
    mix_load_target_package(env);
    mix_load_java_helpers(env);

    uintptr_t got = mix_find_got_entry("libbinder.so", "ioctl");
    if (got == 0) {
        MIX_BINDER_WARN("mix binder ioctl GOT entry not found, binder redirect skipped");
        return;
    }
    if (!mix_patch_got(got, reinterpret_cast<void *>(mix_ioctl_proxy),
                       reinterpret_cast<void **>(&mix_original_ioctl))) {
        MIX_BINDER_WARN("mix binder ioctl GOT hook failed: %s, binder redirect skipped",
                        strerror(errno));
        return;
    }

    mix_binder_hook_installed = true;
    MIX_BINDER_WARN("mix binder pm redirect registered at %p",
                    reinterpret_cast<void *>(got));
}
