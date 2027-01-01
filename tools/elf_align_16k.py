#!/usr/bin/env python3
"""把 ELF64 共享库的 PT_LOAD 文件偏移重排到 16KB 兼容布局（不改变虚拟地址）。

用法: python3 tools/elf_align_16k.py input.so output.so

用于修复上游遗留的 4KB 对齐预编译库（hook/pine libpine.so）：Android 15+ 的 16KB
页设备要求每个 PT_LOAD 满足 p_align >= 16384 且 (p_vaddr - p_offset) % 16384 == 0。
只调整文件布局（在段之间插入 0 填充、更新 p_offset/p_align 与节头偏移），
虚拟地址、段内容、动态段/符号值全部保持不变。
"""
from __future__ import annotations

import struct
import sys
from pathlib import Path

PAGE = 16384
PT_LOAD = 1
PT_PHDR = 6


def align_up(v: int, a: int) -> int:
    return (v + a - 1) // a * a


def main() -> int:
    if len(sys.argv) != 3:
        print(__doc__)
        return 2
    src = Path(sys.argv[1]).read_bytes()
    if src[:4] != b"\x7fELF" or src[4] != 2:
        raise SystemExit("only ELF64 supported")
    e_phoff = struct.unpack_from("<Q", src, 32)[0]
    e_shoff = struct.unpack_from("<Q", src, 40)[0]
    e_phentsize = struct.unpack_from("<H", src, 54)[0]
    e_phnum = struct.unpack_from("<H", src, 56)[0]
    e_shentsize = struct.unpack_from("<H", src, 58)[0]
    e_shnum = struct.unpack_from("<H", src, 60)[0]
    e_shstrndx = struct.unpack_from("<H", src, 62)[0]

    phdrs = []
    for i in range(e_phnum):
        off = e_phoff + i * e_phentsize
        vals = list(struct.unpack_from("<IIQQQQQQ", src, off))
        phdrs.append(vals)

    out = bytearray()
    seg_map = []  # (old_off, old_size, new_off, delta)
    # 保留 ELF 头 + 程序头在内的前缀原样，但从第一个 LOAD 开始重建布局
    loads = [p for p in phdrs if p[0] == PT_LOAD]
    if not loads:
        raise SystemExit("no PT_LOAD")
    # 先把所有非 LOAD 的头信息区放进输出（e_phoff 位于 LOAD0 内，会被下面覆盖）
    for p in sorted(loads, key=lambda x: x[2]):
        p_type, p_flags, p_offset, p_vaddr, p_paddr, p_filesz, p_memsz, p_align = p
        need = align_up(len(out), PAGE)
        residue = p_vaddr % PAGE
        if need % PAGE > residue:
            need += PAGE
        new_off = need + residue
        if new_off < len(out):
            new_off += PAGE
        out.extend(b"\x00" * (new_off - len(out)))
        chunk = src[p_offset:p_offset + p_filesz]
        out.extend(chunk)
        seg_map.append((p_offset, p_filesz, new_off, new_off - p_offset))

    def remap(old_off: int, size: int = 1) -> int:
        for o_off, o_size, n_off, delta in seg_map:
            if o_off <= old_off < o_off + o_size:
                return old_off + delta
        return old_off

    # 更新所有程序头的偏移
    new_phdrs = []
    for p in phdrs:
        p_type, p_flags, p_offset, p_vaddr, p_paddr, p_filesz, p_memsz, p_align = p
        if p_type == PT_LOAD:
            for o_off, o_size, n_off, delta in seg_map:
                if o_off == p_offset:
                    p_offset = n_off
                    break
            p_align = PAGE
        elif p_type != 0 and p_offset:
            p_offset = remap(p_offset)
        new_phdrs.append([p_type, p_flags, p_offset, p_vaddr, p_paddr, p_filesz, p_memsz, p_align])
    ph_bytes = b"".join(struct.pack("<IIQQQQQQ", *p) for p in new_phdrs)
    out[e_phoff:e_phoff + len(ph_bytes)] = ph_bytes

    # 重建节头表：把节内容随后续段重排，放在新的 e_shoff 处
    # 先把现有节内容按新位置复制（SHT_NOBITS 不占文件空间）
    # 为保证所有节头引用的 sh_offset 有效，重新按顺序追加节数据并更新偏移。
    sections = []
    for i in range(e_shnum):
        off = e_shoff + i * e_shentsize
        sh = list(struct.unpack_from("<IIQQQQIIQQ", src, off))
        sections.append(sh)
    # 追加非 NOBITS 且未落在任何 LOAD 内的节（通常只有 .shstrtab / debug 等；已 stripped 极少）
    new_offsets = []
    for sh in sections:
        sh_name, sh_type, sh_flags, sh_addr, sh_offset, sh_size, sh_link, sh_info, sh_addralign, sh_entsize = sh
        if sh_type == 8:  # SHT_NOBITS
            new_offsets.append(sh_offset)
            continue
        if any(o <= sh_offset < o + s for o, s, _, _ in seg_map):
            new_offsets.append(remap(sh_offset))
            continue
        if sh_type == 0:  # SHT_NULL
            new_offsets.append(sh_offset)
            continue
        # 独立节（如 .shstrtab）放在文件尾部
        out.extend(b"\x00" * (align_up(len(out), 16) - len(out)))
        new_off = len(out)
        out.extend(src[sh_offset:sh_offset + sh_size])
        new_offsets.append(new_off)

    new_shoff = align_up(len(out), 8)
    out.extend(b"\x00" * (new_shoff - len(out)))
    sh_bytes = bytearray()
    for sh, new_off in zip(sections, new_offsets):
        sh[4] = new_off
        sh_bytes.extend(struct.pack("<IIQQQQIIQQ", *sh))
    out.extend(sh_bytes)
    struct.pack_into("<Q", out, 40, new_shoff)  # e_shoff

    Path(sys.argv[2]).write_bytes(out)
    print(f"rewrote {sys.argv[1]} -> {sys.argv[2]} ({len(src)} -> {len(out)} bytes)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
