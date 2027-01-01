#include <jni.h>
#include <android/log.h>
#include "native_diag.h"
#include <atomic>
#include "native_guard.h"
#include <sys/system_properties.h>
#include <android/dlext.h>
#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <link.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <sys/mman.h>
#include <elf.h>
#include <mutex>
#include <string>
#include <unordered_map>
#include <unordered_set>
#include <vector>

#include "bypass_state.h"
#include "dobby.h"

namespace {

constexpr const char *kTag = "FPAPlt";

void logp(const char *fmt, ...) {
    va_list ap;
    va_start(ap, fmt);
    __android_log_vprint(ANDROID_LOG_INFO, kTag, fmt, ap);
    va_end(ap);
}

using open_t = int (*)(const char *, int, ...);
using openat_t = int (*)(int, const char *, int, ...);
using fopen_t = FILE *(*)(const char *, const char *);

enum HookKind : int {
    KIND_NONE = 0,
    KIND_OPEN = 1,
    KIND_OPENAT = 2,
    KIND_FOPEN = 3,
};

struct PltSlot {
    uintptr_t *got = nullptr;
    int kind = KIND_NONE;
    int prot = PROT_READ;
};

std::recursive_mutex g_lock;
bool g_installed = false;
bool g_hooks_installed = false;
std::unordered_set<uintptr_t> g_patched;
open_t g_open_raw = nullptr;
openat_t g_openat_raw = nullptr;
fopen_t g_fopen_raw = nullptr;
pthread_t g_thread;
bool g_thread_started = false;
thread_local bool g_in_refresh = false;
uintptr_t g_last_scanned_modules = 0;
uintptr_t g_last_scan_failures = 0;
uintptr_t g_own_base = 0;

int g_hit_count = 0;
bool g_miss_logged = false;

int open_hook(const char *path, int flags, ...) {
    mode_t mode = 0;
    if ((flags & O_CREAT) != 0) {
        va_list ap;
        va_start(ap, flags);
        mode = static_cast<mode_t>(va_arg(ap, int));
        va_end(ap);
    }
    open_t raw = g_open_raw;
    if (raw == nullptr) {
        errno = ENOSYS;
        return -1;
    }
    return raw(fpa_bypass::redirect(path), flags, mode);
}

int openat_hook(int dirfd, const char *path, int flags, ...) {
    mode_t mode = 0;
    if ((flags & O_CREAT) != 0) {
        va_list ap;
        va_start(ap, flags);
        mode = static_cast<mode_t>(va_arg(ap, int));
        va_end(ap);
    }
    openat_t raw = g_openat_raw;
    if (raw == nullptr) {
        errno = ENOSYS;
        return -1;
    }
    const char *next = fpa_bypass::redirect(path);
    if (next != path) {
        return raw(AT_FDCWD, next, flags, mode);
    }
    return raw(dirfd, path, flags, mode);
}

FILE *fopen_hook(const char *path, const char *mode) {
    fopen_t raw = g_fopen_raw;
    if (raw == nullptr) {
        errno = ENOSYS;
        return nullptr;
    }
    return raw(fpa_bypass::redirect(path), mode);
}

int prot_of_segment(struct dl_phdr_info *info, uintptr_t addr) {
    for (int i = 0; i < info->dlpi_phnum; i++) {
        const ElfW(Phdr) &ph = info->dlpi_phdr[i];
        if (ph.p_type != PT_LOAD) continue;
        uintptr_t start = static_cast<uintptr_t>(info->dlpi_addr) + ph.p_vaddr;
        uintptr_t end = start + ph.p_memsz;
        if (addr >= start && addr < end) {
            int prot = 0;
            if ((ph.p_flags & PF_R) != 0) prot |= PROT_READ;
            if ((ph.p_flags & PF_W) != 0) prot |= PROT_WRITE;
            if ((ph.p_flags & PF_X) != 0) prot |= PROT_EXEC;
            return prot == 0 ? PROT_READ : prot;
        }
    }
    return PROT_READ;
}

bool in_module(struct dl_phdr_info *info, uintptr_t addr) {
    for (int i = 0; i < info->dlpi_phnum; i++) {
        const ElfW(Phdr) &ph = info->dlpi_phdr[i];
        if (ph.p_type != PT_LOAD) continue;
        uintptr_t start = static_cast<uintptr_t>(info->dlpi_addr) + ph.p_vaddr;
        uintptr_t end = start + ph.p_memsz;
        if (addr >= start && addr < end) return true;
    }
    return false;
}

struct AnyModuleCtx {
    uintptr_t addr;
    bool found;
};

bool address_in_exec_segment(uintptr_t addr) {
    if (addr == 0) return false;
    struct Ctx {
        uintptr_t addr;
        bool found;
    } ctx{addr, false};
    dl_iterate_phdr(
        [](struct dl_phdr_info *info, size_t, void *data) -> int {
            auto *c = static_cast<Ctx *>(data);
            for (int i = 0; i < info->dlpi_phnum; i++) {
                const ElfW(Phdr) &ph = info->dlpi_phdr[i];
                if (ph.p_type != PT_LOAD || (ph.p_flags & PF_X) == 0) continue;
                uintptr_t start = static_cast<uintptr_t>(info->dlpi_addr) + ph.p_vaddr;
                uintptr_t end = start + ph.p_memsz;
                if (c->addr >= start && c->addr < end) {
                    c->found = true;
                    return 1;
                }
            }
            return 0;
        },
        &ctx);
    return ctx.found;
}

uintptr_t fix_ptr(struct dl_phdr_info *info, uintptr_t value) {
    if (value == 0) return 0;
    if (in_module(info, value)) return value;
    uintptr_t candidate = static_cast<uintptr_t>(info->dlpi_addr) + value;
    if (in_module(info, candidate)) return candidate;
    return 0;
}

bool module_span(struct dl_phdr_info *info, uintptr_t *lo, uintptr_t *hi) {
    uintptr_t start = static_cast<uintptr_t>(-1);
    uintptr_t end = 0;
    for (int i = 0; i < info->dlpi_phnum; i++) {
        const ElfW(Phdr) &ph = info->dlpi_phdr[i];
        if (ph.p_type != PT_LOAD) continue;
        uintptr_t seg = static_cast<uintptr_t>(info->dlpi_addr) + ph.p_vaddr;
        if (seg < start) start = seg;
        if (seg + ph.p_memsz > end) end = seg + ph.p_memsz;
    }
    if (end <= start) return false;
    *lo = start;
    *hi = end;
    return true;
}

const void *module_ptr(uintptr_t lo, uintptr_t hi, uintptr_t value, size_t need) {
    if (value == 0 || need == 0) return nullptr;
    if (value < lo || value > hi) return nullptr;
    if (need > hi - value) return nullptr;
    return reinterpret_cast<const void *>(value);
}

size_t dynsym_count_from_hash(struct dl_phdr_info *info, const ElfW(Dyn) *dyn, uintptr_t lo,
                              uintptr_t hi, bool *ok) {
    *ok = false;
    uintptr_t gnuHashRaw = 0;
    uintptr_t sysvHashRaw = 0;
    for (int guard = 0; guard < 512; guard++) {
        uintptr_t dynAddr = reinterpret_cast<uintptr_t>(dyn + guard);
        if (module_ptr(lo, hi, dynAddr, sizeof(ElfW(Dyn))) == nullptr) return 0;
        if (dyn[guard].d_tag == DT_NULL) break;
        if (dyn[guard].d_tag == DT_GNU_HASH) {
            gnuHashRaw = static_cast<uintptr_t>(dyn[guard].d_un.d_ptr);
        } else if (dyn[guard].d_tag == DT_HASH) {
            sysvHashRaw = static_cast<uintptr_t>(dyn[guard].d_un.d_ptr);
        }
    }
    uintptr_t gnuFixed = fix_ptr(info, gnuHashRaw);
    uintptr_t sysvFixed = fix_ptr(info, sysvHashRaw);
    const uint32_t *gnuHash = static_cast<const uint32_t *>(
        module_ptr(lo, hi, gnuFixed, 3 * sizeof(uint32_t)));
    if (gnuHash != nullptr) {
        uint32_t nbuckets = gnuHash[0];
        uint32_t symoffset = gnuHash[1];
        uint32_t bloomSize = gnuHash[2];
        if (nbuckets == 0 || nbuckets > (1u << 20) || bloomSize > (1u << 16)) return 0;
        size_t headWords = 4 + static_cast<size_t>(bloomSize) * (sizeof(uintptr_t) / 4);
        const uint32_t *buckets = static_cast<const uint32_t *>(
            module_ptr(lo, hi, gnuFixed + headWords * sizeof(uint32_t),
                       static_cast<size_t>(nbuckets) * sizeof(uint32_t)));
        if (buckets == nullptr) return 0;
        uint32_t maxBucket = 0;
        for (uint32_t i = 0; i < nbuckets; i++) {
            if (buckets[i] > maxBucket) maxBucket = buckets[i];
        }
        if (maxBucket < symoffset) {
            *ok = true;
            return symoffset;
        }
        uint32_t index = maxBucket;
        uint32_t guard = 0;
        while (guard++ < (1u << 22)) {
            uintptr_t chainAddr = gnuFixed + headWords * sizeof(uint32_t)
                    + (static_cast<size_t>(nbuckets) + (index - symoffset)) * sizeof(uint32_t);
            const uint32_t *slot = static_cast<const uint32_t *>(
                module_ptr(lo, hi, chainAddr, sizeof(uint32_t)));
            if (slot == nullptr) return 0;
            if ((*slot & 1u) != 0) {
                *ok = true;
                return static_cast<size_t>(index) + 1;
            }
            index++;
        }
        return 0;
    }
    const uint32_t *sysvHash = static_cast<const uint32_t *>(
        module_ptr(lo, hi, sysvFixed, 2 * sizeof(uint32_t)));
    if (sysvHash != nullptr) {
        uint32_t count = sysvHash[1];
        if (count == 0 || count > (1u << 22)) return 0;
        *ok = true;
        return count;
    }
    return 0;
}

bool read_phdr_e_machine(struct dl_phdr_info *info, uintptr_t lo, uintptr_t hi, uint16_t *out) {
    const ElfW(Ehdr) *eh = static_cast<const ElfW(Ehdr) *>(
        module_ptr(lo, hi, static_cast<uintptr_t>(info->dlpi_addr), sizeof(ElfW(Ehdr))));
    if (eh == nullptr) return false;
    const unsigned char *ident = reinterpret_cast<const unsigned char *>(eh);
    if (ident[EI_MAG0] != ELFMAG0 || ident[EI_MAG1] != ELFMAG1 ||
        ident[EI_MAG2] != ELFMAG2 || ident[EI_MAG3] != ELFMAG3) {
        return false;
    }
    *out = eh->e_machine;
    return true;
}

#if defined(__aarch64__)
constexpr uint16_t kNativeMachine = EM_AARCH64;
constexpr uint32_t kJumpSlot = R_AARCH64_JUMP_SLOT;
constexpr uint32_t kGlobDat = R_AARCH64_GLOB_DAT;
#elif defined(__x86_64__)
constexpr uint16_t kNativeMachine = EM_X86_64;
constexpr uint32_t kJumpSlot = R_X86_64_JUMP_SLOT;
constexpr uint32_t kGlobDat = R_X86_64_GLOB_DAT;
#else
constexpr uint16_t kNativeMachine = 0;
constexpr uint32_t kJumpSlot = 0;
constexpr uint32_t kGlobDat = 0;
#endif

bool is_requested_symbol(const char *name, int *kind) {
    if (strcmp(name, "open") == 0) { *kind = KIND_OPEN; return true; }
    if (strcmp(name, "openat") == 0) { *kind = KIND_OPENAT; return true; }
    if (strcmp(name, "fopen") == 0) { *kind = KIND_FOPEN; return true; }
    return false;
}

bool scannable_module(struct dl_phdr_info *info) {
    if (info->dlpi_name == nullptr || info->dlpi_name[0] == '\0') return false;
    if (info->dlpi_addr == 0) return false;
    if (static_cast<uintptr_t>(info->dlpi_addr) == g_own_base) return false;
    if (strstr(info->dlpi_name, "libfpacore") != nullptr) return false;
    static const char *kRoots[] = {
        "/data/",
        "/mnt/expand/",
        "/mnt/asec/",
        "/mnt/user/",
    };
    for (const char *root : kRoots) {
        if (strncmp(info->dlpi_name, root, strlen(root)) == 0) return true;
    }
    return false;
}

void consider_relocation(struct dl_phdr_info *info, const Elf64_Rela &r, uint32_t wantedType,
                         uint32_t machine, const Elf64_Sym *syms, const char *strs,
                         size_t symCount, size_t strsz,
                         std::vector<PltSlot> *out, uintptr_t *failures) {
    uint32_t type = ELF64_R_TYPE(r.r_info);
    if (type != wantedType) return;
    if (machine != kNativeMachine) return;
    size_t symIndex = ELF64_R_SYM(r.r_info);
    if (symIndex >= symCount) {
        (*failures)++;
        return;
    }
    const Elf64_Sym *sym = syms + symIndex;
    if (sym->st_name == 0) return;
    if (strsz > 0 && static_cast<size_t>(sym->st_name) >= strsz) {
        (*failures)++;
        return;
    }
    uintptr_t nameAddr = reinterpret_cast<uintptr_t>(strs) + sym->st_name;
    const char *name = strs + sym->st_name;
    size_t limit = strsz > 0 ? strsz - sym->st_name : 512;
    if (limit > 512) limit = 512;
    size_t len = 0;
    for (; len < limit; len++) {
        if (!in_module(info, nameAddr + len)) {
            (*failures)++;
            return;
        }
        if (name[len] == '\0') break;
    }
    if (len == 0 || len == limit) return;
    int kind = KIND_NONE;
    if (!is_requested_symbol(name, &kind)) return;
    uintptr_t slotAddr = static_cast<uintptr_t>(info->dlpi_addr) + r.r_offset;
    if ((slotAddr & (alignof(uintptr_t) - 1)) != 0 ||
        !in_module(info, slotAddr) || !in_module(info, slotAddr + sizeof(uintptr_t) - 1)) return;
    uintptr_t current = *reinterpret_cast<uintptr_t *>(slotAddr);
    if (!address_in_exec_segment(current)) return;
    PltSlot slot;
    slot.got = reinterpret_cast<uintptr_t *>(slotAddr);
    slot.kind = kind;
    slot.prot = prot_of_segment(info, slotAddr);
    out->push_back(slot);
}

int scan_module(struct dl_phdr_info *info, size_t, void *data) {
    auto *ctx = static_cast<std::vector<PltSlot> *>(data);
    if (!scannable_module(info)) return 0;
    g_last_scanned_modules++;
    uintptr_t lo = 0;
    uintptr_t hi = 0;
    if (!module_span(info, &lo, &hi)) return 0;
    uintptr_t dynRaw = 0;
    for (int i = 0; i < info->dlpi_phnum; i++) {
        if (info->dlpi_phdr[i].p_type == PT_DYNAMIC) {
            dynRaw = static_cast<uintptr_t>(info->dlpi_addr) + info->dlpi_phdr[i].p_vaddr;
            break;
        }
    }
    const ElfW(Dyn) *dyn = static_cast<const ElfW(Dyn) *>(
        module_ptr(lo, hi, dynRaw, sizeof(ElfW(Dyn))));
    if (dyn == nullptr) return 0;
    uintptr_t symtabRaw = 0;
    uintptr_t strtabRaw = 0;
    uintptr_t jmprelRaw = 0;
    uintptr_t relaRaw = 0;
    size_t jmprel_sz = 0;
    size_t rela_sz = 0;
    size_t strsz = 0;
    for (int guard = 0; guard < 512; guard++) {
        uintptr_t at = reinterpret_cast<uintptr_t>(dyn + guard);
        if (module_ptr(lo, hi, at, sizeof(ElfW(Dyn))) == nullptr) return 0;
        const ElfW(Dyn) &d = dyn[guard];
        if (d.d_tag == DT_NULL) break;
        switch (d.d_tag) {
            case DT_SYMTAB: symtabRaw = static_cast<uintptr_t>(d.d_un.d_ptr); break;
            case DT_STRTAB: strtabRaw = static_cast<uintptr_t>(d.d_un.d_ptr); break;
            case DT_STRSZ: strsz = static_cast<size_t>(d.d_un.d_val); break;
            case DT_JMPREL: jmprelRaw = static_cast<uintptr_t>(d.d_un.d_ptr); break;
            case DT_PLTRELSZ: jmprel_sz = static_cast<size_t>(d.d_un.d_val); break;
            case DT_RELA: relaRaw = static_cast<uintptr_t>(d.d_un.d_ptr); break;
            case DT_RELASZ: rela_sz = static_cast<size_t>(d.d_un.d_val); break;
            default: break;
        }
    }
    if (symtabRaw == 0 || strtabRaw == 0) return 0;
    bool hashOk = false;
    size_t symCount = dynsym_count_from_hash(info, dyn, lo, hi, &hashOk);
    if (!hashOk || symCount == 0) return 0;
    uintptr_t symtabFixed = fix_ptr(info, symtabRaw);
    uintptr_t strtabFixed = fix_ptr(info, strtabRaw);
    if (symtabFixed == 0 || strtabFixed == 0) return 0;
    size_t symBytes = symCount * sizeof(Elf64_Sym);
    if (module_ptr(lo, hi, symtabFixed, symBytes) == nullptr) return 0;
    if (module_ptr(lo, hi, strtabFixed, 1) == nullptr) return 0;
    const Elf64_Sym *syms = reinterpret_cast<const Elf64_Sym *>(symtabFixed);
    const char *strs = reinterpret_cast<const char *>(strtabFixed);
    uint16_t machine = kNativeMachine;
    uint16_t headerMachine = 0;
    if (read_phdr_e_machine(info, lo, hi, &headerMachine)) {
        machine = headerMachine;
    }
    uintptr_t failures = 0;
    if (jmprelRaw != 0 && jmprel_sz > 0) {
        uintptr_t fixed = fix_ptr(info, jmprelRaw);
        if (fixed != 0 && module_ptr(lo, hi, fixed, jmprel_sz) != nullptr) {
            const Elf64_Rela *rels = reinterpret_cast<const Elf64_Rela *>(fixed);
            size_t count = jmprel_sz / sizeof(Elf64_Rela);
            for (size_t i = 0; i < count; i++) {
                consider_relocation(info, rels[i], kJumpSlot, machine, syms, strs,
                                    symCount, strsz, ctx, &failures);
            }
        } else {
            failures++;
        }
    }
    if (relaRaw != 0 && rela_sz > 0) {
        uintptr_t fixed = fix_ptr(info, relaRaw);
        if (fixed != 0 && module_ptr(lo, hi, fixed, rela_sz) != nullptr) {
            const Elf64_Rela *rels = reinterpret_cast<const Elf64_Rela *>(fixed);
            size_t count = rela_sz / sizeof(Elf64_Rela);
            for (size_t i = 0; i < count; i++) {
                consider_relocation(info, rels[i], kGlobDat, machine, syms, strs,
                                    symCount, strsz, ctx, &failures);
            }
        } else {
            failures++;
        }
    }
    if (failures > 0) {
        g_last_scan_failures += failures;
    }
    return 0;
}

bool patch_got(uintptr_t *slot, uintptr_t value, int restoreProt) {
    long page = sysconf(_SC_PAGESIZE);
    if (page < 4096) page = 4096;
    uintptr_t addr = reinterpret_cast<uintptr_t>(slot);
    // 防御性校验：槽位对齐 + 可读映射 + 恢复后的原保护位一致。
    if (addr == 0 || (addr % sizeof(uintptr_t)) != 0 || value == 0
            || !fpa_validate_pointer_range(addr, sizeof(uintptr_t), false)
            || fpa_mapping_protection(addr, sizeof(uintptr_t)) != (restoreProt | PROT_READ)) {
        logp("patch_got rejected invalid slot addr=0x%lx restoreProt=0x%x", addr, restoreProt);
        fpa_diag_log("bypass", "plt_got_patch", "failed", "invalid_slot_or_protection");
        return false;
    }
    uintptr_t first = addr & ~(static_cast<uintptr_t>(page) - 1);
    uintptr_t last = (addr + sizeof(uintptr_t) - 1) & ~(static_cast<uintptr_t>(page) - 1);
    size_t span = static_cast<size_t>(last - first) + static_cast<size_t>(page);
    void *page_start = reinterpret_cast<void *>(first);
    int writeProt = restoreProt | PROT_READ | PROT_WRITE;
    if (mprotect(page_start, span, writeProt) != 0) {
        logp("patch_got mprotect(rw) failed addr=0x%lx span=%zu errno=%d",
             first, span, errno);
        fpa_diag_log("bypass", "plt_got_patch", "failed", "mprotect_rw_failed");
        return false;
    }
    *slot = value;
    __builtin___clear_cache(reinterpret_cast<char *>(slot),
                            reinterpret_cast<char *>(slot) + sizeof(uintptr_t));
    // 影子校验：写后回读确认替换值落地，并确认页权限恢复。
    uintptr_t shadow = *slot;
    bool write_ok = shadow == value;
    int restore_rc = mprotect(page_start, span, static_cast<int>(restoreProt));
    int restored = fpa_mapping_protection(addr, sizeof(uintptr_t));
    bool restore_ok = restore_rc == 0 && restored == restoreProt;
    if (!write_ok || !restore_ok) {
        logp("patch_got shadow verify failed write_ok=%d restore_ok=%d got=0x%lx expect=0x%lx",
             write_ok ? 1 : 0, restore_ok ? 1 : 0, static_cast<unsigned long>(shadow),
             static_cast<unsigned long>(value));
        fpa_diag_log("bypass", "plt_got_patch", "failed",
                     !write_ok ? "shadow_verify_write_mismatch" : "page_protect_restore_failed");
        if (restore_rc != 0) {
            logp("patch_got mprotect(restore 0x%x) failed addr=0x%lx span=%zu errno=%d",
                 restoreProt, first, span, errno);
        }
        return false;
    }
    static std::atomic<int> g_plt_patch_count{0};
    int patched = g_plt_patch_count.fetch_add(1);
    if (patched < 8) {
        fpa_diag_log("bypass", "plt_got_patch", "ok", "shadow_verify_ok prot_restored=true");
    }
    return true;
}

uintptr_t target_of(int kind) {
    switch (kind) {
        case KIND_OPEN: return reinterpret_cast<uintptr_t>(&open_hook);
        case KIND_OPENAT: return reinterpret_cast<uintptr_t>(&openat_hook);
        case KIND_FOPEN: return reinterpret_cast<uintptr_t>(&fopen_hook);
        default: return 0;
    }
}

size_t patched_count() {
    std::lock_guard<std::recursive_mutex> guard(g_lock);
    return g_patched.size();
}

int apply_slots(const std::vector<PltSlot> &slots) {
    int patched = 0;
    for (const auto &slot : slots) {
        uintptr_t target = target_of(slot.kind);
        if (target == 0) continue;
        if (g_patched.find(reinterpret_cast<uintptr_t>(slot.got)) != g_patched.end()) continue;
        if (patch_got(slot.got, target, slot.prot)) {
            g_patched.insert(reinterpret_cast<uintptr_t>(slot.got));
            patched++;
        }
    }
    return patched;
}

void refresh() {
    if (g_in_refresh) return;
    g_in_refresh = true;
    std::vector<PltSlot> found;
    dl_iterate_phdr(scan_module, &found);
    int patched = 0;
    {
        std::lock_guard<std::recursive_mutex> guard(g_lock);
        patched = apply_slots(found);
    }
    if (patched > 0) {
        logp("plt refresh patched=%d total=%d", patched, static_cast<int>(patched_count()));
    }
    g_in_refresh = false;
}

void *poll_thread(void *) {
    int idle = 0;
    for (int i = 0; i < 600; i++) {
        int before = static_cast<int>(patched_count());
        refresh();
        if (static_cast<int>(patched_count()) == before) {
            idle++;
        } else {
            idle = 0;
        }
        int delay_ms = idle > 20 ? 500 : (idle > 5 ? 200 : 100);
        usleep(delay_ms * 1000);
        if (idle > 200) break;
    }
    logp("plt poll finished total=%d scan_failures=%lu",
         static_cast<int>(patched_count()),
         static_cast<unsigned long>(g_last_scan_failures));
    return nullptr;
}

bool poll_enabled() {
    char value[PROP_VALUE_MAX] = {0};
    __system_property_get("debug.fpa.plt.poll", value);
    if (value[0] == '0') return false;
    return true;
}

bool install_hooks() {
    if (g_hooks_installed) return true;
    if (!poll_enabled()) {
        logp("plt poll disabled (debug.fpa.plt.poll != 0)");
        g_hooks_installed = true;
        return true;
    }
    if (!g_thread_started) {
        g_thread_started = true;
        if (pthread_create(&g_thread, nullptr, poll_thread, nullptr) == 0) {
            pthread_detach(g_thread);
            logp("plt poll started");
        } else {
            logp("plt poll create failed errno=%d", errno);
        }
    }
    g_hooks_installed = true;
    return true;
}

bool install(const std::string &self, const std::string &source) {
    std::lock_guard<std::recursive_mutex> guard(g_lock);
    fpa_bypass::set_paths(self.c_str(), source.c_str());
    if (g_installed) {
        return !g_patched.empty();
    }
    Dl_info own{};
    if (dladdr(reinterpret_cast<const void *>(&install), &own) != 0) {
        g_own_base = reinterpret_cast<uintptr_t>(own.dli_fbase);
    }
    g_open_raw = reinterpret_cast<open_t>(dlsym(RTLD_DEFAULT, "open"));
    g_openat_raw = reinterpret_cast<openat_t>(dlsym(RTLD_DEFAULT, "openat"));
    g_fopen_raw = reinterpret_cast<fopen_t>(dlsym(RTLD_DEFAULT, "fopen"));
    if (g_open_raw == nullptr || g_openat_raw == nullptr || g_fopen_raw == nullptr) {
        logp("plt redirect: libc symbols missing open=%p openat=%p fopen=%p",
             reinterpret_cast<void *>(g_open_raw),
             reinterpret_cast<void *>(g_openat_raw),
             reinterpret_cast<void *>(g_fopen_raw));
        return false;
    }
    std::vector<PltSlot> found;
    dl_iterate_phdr(scan_module, &found);
    int patched = apply_slots(found);
    g_installed = true;
    logp("plt redirect initial modules=%lu candidates=%d patched=%d scan_failures=%lu",
         static_cast<unsigned long>(g_last_scanned_modules), static_cast<int>(found.size()), patched,
         static_cast<unsigned long>(g_last_scan_failures));
    install_hooks();
    fpa_diag_log("bypass", "plt_install", patched > 0 ? "ok" : "degraded",
                 patched > 0 ? "initial_slots_patched" : "no_initial_slots_polling");
    if (patched == 0) {
        logp("plt redirect: 初始 0 覆盖（目标库尚未加载），轮询=%d 后续补齐",
             g_thread_started ? 1 : 0);
        return g_thread_started;
    }
    return true;
}

}  // namespace

extern "C" __attribute__((used, visibility("default"))) jboolean
fpa_enable_io_redirect_plt(JNIEnv *env, jclass, jstring self, jstring source) {
    if (self == nullptr || source == nullptr) return JNI_FALSE;
    const char *s = env->GetStringUTFChars(self, nullptr);
    const char *d = env->GetStringUTFChars(source, nullptr);
    bool ok = install(s == nullptr ? "" : s, d == nullptr ? "" : d);
    if (s != nullptr) env->ReleaseStringUTFChars(self, s);
    if (d != nullptr) env->ReleaseStringUTFChars(source, d);
    return ok ? JNI_TRUE : JNI_FALSE;
}
