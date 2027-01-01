#pragma once
#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

// 返回地址区间 [addr, addr+len) 所在映射的保护位（PROT_READ etc），失败返回 -1。
int fpa_mapping_protection(uintptr_t addr, size_t len);

// 校验指针非空、无溢出、按 pointer 大小对齐且有可读映射（require_write 时要求可写）。
bool fpa_validate_pointer_range(uintptr_t addr, size_t len, bool require_write);

#ifdef __cplusplus
}
#endif
