#!/usr/bin/env python3
"""FPA APK 打包完整性校验。

检查项：
1. resources.arsc 必须 STORED 且数据区 4 字节对齐（Android R+ 安装硬性要求）。
2. 所有 native .so 的 ELF64 PT_LOAD 段必须 p_align >= 16384 且 (p_vaddr - p_offset) % 16384 == 0，
   同时若条目为 STORED，ZIP 数据偏移需 16KB 对齐（zipalign -P 16 的补充，不是替代）。
3. APK Signing Block 中的渠道块（0x71777777 / 0x71777775）：若产物存在则报告；带
   --require-channel 时缺失即失败。FPA 管理器 APK 自身不写渠道块，因此 CI 默认不强制。
"""
from __future__ import annotations

import argparse
import struct
import sys
import zipfile
from pathlib import Path

CHANNEL_IDS = {0x71777777: "CHANNEL_INFO", 0x71777775: "CHANNEL_PADDING"}
PAGE_16K = 16384


def zip_data_offset(zf: zipfile.ZipFile, info: zipfile.ZipInfo) -> int:
    fp = zf.fp
    fp.seek(info.header_offset)
    header = fp.read(30)
    if len(header) != 30 or header[:4] != b"PK\x03\x04":
        raise ValueError(f"invalid local header for {info.filename}")
    name_len, extra_len = struct.unpack_from("<HH", header, 26)
    return info.header_offset + 30 + name_len + extra_len


def check_elf(data: bytes, name: str, errors: list[str]) -> str:
    if len(data) < 64 or data[:4] != b"\x7fELF":
        errors.append(f"{name}: not an ELF file")
        return "invalid"
    ei_class = data[4]
    if ei_class != 2:
        errors.append(f"{name}: ELF32 not supported for Android 17 arm64-only packaging")
        return "elf32"
    e_phoff = struct.unpack_from("<Q", data, 32)[0]
    e_phentsize = struct.unpack_from("<H", data, 54)[0]
    e_phnum = struct.unpack_from("<H", data, 56)[0]
    if e_phentsize < 56:
        errors.append(f"{name}: invalid e_phentsize {e_phentsize}")
        return "invalid"
    load_count = 0
    bad = []
    for i in range(e_phnum):
        off = e_phoff + i * e_phentsize
        if off + 56 > len(data):
            errors.append(f"{name}: program header out of bounds")
            return "invalid"
        p_type, p_flags, p_offset, p_vaddr, p_paddr, p_filesz, p_memsz, p_align = struct.unpack_from(
            "<IIQQQQQQ", data, off
        )
        if p_type != 1:  # PT_LOAD
            continue
        load_count += 1
        congruent = (p_vaddr - p_offset) % PAGE_16K == 0
        if p_align < PAGE_16K or not congruent:
            bad.append((p_offset, p_vaddr, p_align, congruent))
    if load_count == 0:
        errors.append(f"{name}: no PT_LOAD segments")
        return "invalid"
    if bad:
        for p_offset, p_vaddr, p_align, congruent in bad:
            errors.append(
                f"{name}: PT_LOAD offset=0x{p_offset:x} vaddr=0x{p_vaddr:x} "
                f"align=0x{p_align:x} congruent16k={congruent}"
            )
        return "bad"
    return "ok"


def parse_signing_block_ids(apk: Path) -> dict[int, bytes]:
    with apk.open("rb") as f:
        size = apk.stat().st_size
        tail = f.read(22)
        # 读取文件末尾 64KB 找 EOCD
        read_size = min(size, 65536)
        f.seek(size - read_size)
        buf = f.read(read_size)
        eocd = buf.rfind(b"PK\x05\x06")
        if eocd < 0:
            return {}
        cd_offset = struct.unpack_from("<I", buf, eocd + 16)[0]
        if cd_offset < 32:
            return {}
        f.seek(cd_offset - 24)
        trailer = f.read(24)
        if len(trailer) != 24 or trailer[8:24] != b"APK Sig Block 42":
            return {}
        block_size = struct.unpack_from("<Q", trailer, 0)[0]
        start = cd_offset - block_size - 8
        if start < 0:
            return {}
        f.seek(start)
        blob = f.read(cd_offset - start)
        # 第一项是总长度
        pos = 8
        end = len(blob) - 24
        result: dict[int, bytes] = {}
        while pos + 12 <= end:
            length = struct.unpack_from("<Q", blob, pos)[0]
            if length < 4 or pos + 8 + length > end:
                break
            block_id = struct.unpack_from("<I", blob, pos + 8)[0]
            value = blob[pos + 12: pos + 8 + length]
            result[block_id] = value
            pos += 8 + length
        return result


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("apk")
    parser.add_argument("--require-channel", action="store_true")
    args = parser.parse_args()
    apk = Path(args.apk)
    errors: list[str] = []
    reports: list[str] = []

    with zipfile.ZipFile(apk) as zf:
        infos = {i.filename: i for i in zf.infolist()}
        arsc = infos.get("resources.arsc")
        if arsc is not None:
            if arsc.compress_type != zipfile.ZIP_STORED:
                errors.append("resources.arsc is compressed (must be STORED)")
            else:
                off = zip_data_offset(zf, arsc)
                if off % 4 != 0:
                    errors.append(f"resources.arsc data offset 0x{off:x} not 4-byte aligned")
                else:
                    reports.append(f"resources.arsc STORED aligned=4 offset=0x{off:x}")
        else:
            reports.append("resources.arsc absent (not an Android app?)")

        so_entries = [n for n in infos if n.endswith(".so")]
        if not so_entries:
            reports.append("native .so entries: none")
        for name in sorted(so_entries):
            info = infos[name]
            data = zf.read(info)
            status = check_elf(data, name, errors)
            if status == "ok":
                extra = ""
                if info.compress_type == zipfile.ZIP_STORED:
                    off = zip_data_offset(zf, info)
                    if off % PAGE_16K != 0:
                        # STORED .so 必须满足 16KB 页面偏移，否则 mmap 加载会失败
                        errors.append(f"{name}: STORED .so data offset 0x{off:x} not 16KB aligned")
                    extra = f" zipOffset=0x{off:x}"
                reports.append(f"{name}: ELF64 PT_LOAD align>=16KB congruent OK{extra}")
            elif status == "bad":
                reports.append(f"{name}: ELF alignment FAILED")

    block_ids = parse_signing_block_ids(apk)
    channel_present = [bid for bid in CHANNEL_IDS if block_ids.get(bid) is not None]
    if channel_present:
        reports.append("signing block channel IDs: " + ", ".join(
            f"0x{bid:x}({CHANNEL_IDS[bid]}, {len(block_ids[bid])}B)" for bid in channel_present))
        if 0x71777777 not in channel_present:
            errors.append("channel info block 0x71777777 missing while channel padding exists")
    else:
        reports.append("signing block channel IDs: none (FPA manager APK does not embed store channel)")
        if args.require_channel:
            errors.append("required channel blocks 0x71777777/0x71777775 not found")

    for line in reports:
        print("[verify]", line)
    if errors:
        print("[verify] FAILED:", file=sys.stderr)
        for err in errors:
            print("  -", err, file=sys.stderr)
        return 1
    print("[verify] APK integrity checks passed:", apk)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
