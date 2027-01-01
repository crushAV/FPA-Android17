#include "native_guard.h"

#include <stdio.h>
#include <string.h>
#include <sys/mman.h>

#ifndef PROT_READ
#define PROT_READ 0x1
#endif
#ifndef PROT_WRITE
#define PROT_WRITE 0x2
#endif
#ifndef PROT_EXEC
#define PROT_EXEC 0x4
#endif

int fpa_mapping_protection(uintptr_t addr, size_t len) {
    if (addr == 0 || len == 0 || addr + len < addr) {
        return -1;
    }
    FILE *fp = fopen("/proc/self/maps", "r");
    if (fp == nullptr) {
        return -1;
    }
    char line[512];
    int prot = -1;
    while (fgets(line, sizeof(line), fp) != nullptr) {
        unsigned long start = 0, end = 0;
        char perms[8] = {};
        if (sscanf(line, "%lx-%lx %7s", &start, &end, perms) != 3) {
            continue;
        }
        uintptr_t s = static_cast<uintptr_t>(start);
        uintptr_t e = static_cast<uintptr_t>(end);
        if (addr >= s && addr + len <= e) {
            prot = 0;
            if (perms[0] == 'r') prot |= PROT_READ;
            if (perms[1] == 'w') prot |= PROT_WRITE;
            if (perms[2] == 'x') prot |= PROT_EXEC;
            break;
        }
    }
    fclose(fp);
    return prot;
}

bool fpa_validate_pointer_range(uintptr_t addr, size_t len, bool require_write) {
    if (addr == 0 || len == 0 || addr + len < addr) {
        return false;
    }
    if ((addr % sizeof(void *)) != 0) {
        return false;
    }
    int prot = fpa_mapping_protection(addr, len);
    if (prot < 0) {
        return false;
    }
    if ((prot & PROT_READ) == 0) {
        return false;
    }
    if (require_write && (prot & PROT_WRITE) == 0) {
        return false;
    }
    return true;
}
