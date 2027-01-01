#!/usr/bin/env python3
"""FPA Android 17 冒烟回归执行器。

流程（每个 matrix case）：patch（可选命令）→ adb install → 启动 → 检查进程存活 →
检查 FPADiag/FPA 日志中的过签关键事件。

用法示例：
  python3 tools/smoke/run_smoke.py --dry-run
  python3 tools/smoke/run_smoke.py --serial <adb-serial> \
      --patched-dir /tmp/fpa-smoke/patched \
      --patch-cmd 'your-patch-cli --input {source} --output {output}'
若暂时没有自动化 patch 命令，可先在 FPA 管理器中手动 Patch 4 个样例 APK，并把产物按
`<case.id>.apk` 放入 --patched-dir，本脚本仍会自动完成安装、启动、存活与日志校验。
"""
from __future__ import annotations

import argparse
import json
import re
import shlex
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
MATRIX = Path(__file__).resolve().parent / "matrix.json"


def load_matrix() -> dict:
    data = json.loads(MATRIX.read_text(encoding="utf-8"))
    assert data.get("version") == 1
    ids = [case["id"] for case in data["cases"]]
    assert 3 <= len(ids) <= 5, "最小冒烟集应包含 3-5 个代表性 APK"
    assert len(ids) == len(set(ids)), "case id 重复"
    for case in data["cases"]:
        for key in ("id", "package", "activity", "required_events"):
            assert case.get(key), f"缺少字段 {key}"
    return data


def adb(serial: str, *args: str, timeout: int = 60, check: bool = True) -> subprocess.CompletedProcess:
    cmd = ["adb"]
    if serial:
        cmd += ["-s", serial]
    cmd += list(args)
    return subprocess.run(cmd, text=True, capture_output=True, timeout=timeout, check=check)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--dry-run", action="store_true")
    parser.add_argument("--serial", default="")
    parser.add_argument("--patched-dir", default=str(ROOT / "build" / "smoke" / "patched"))
    parser.add_argument("--output-dir", default=str(ROOT / "build" / "smoke" / "report"))
    parser.add_argument("--patch-cmd", default="", help="可选：含 {source}/{output} 占位的自动 Patch 命令")
    parser.add_argument("--only", default="", help="只跑指定 case id，逗号分隔")
    args = parser.parse_args()

    matrix = load_matrix()
    cases = matrix["cases"]
    if args.only:
        wanted = set(args.only.split(","))
        cases = [c for c in cases if c["id"] in wanted]
    if args.dry_run:
        print(f"[smoke] matrix OK: {len(matrix['cases'])} cases")
        for c in matrix["cases"]:
            print(f"  - {c['id']}: {c['name']} pkg={c['package']} required={c['required_events']}")
        return 0

    patched_dir = Path(args.patched_dir)
    output_dir = Path(args.output_dir)
    output_dir.mkdir(parents=True, exist_ok=True)
    results = []
    for case in cases:
        cid = case["id"]
        source = ROOT / "build" / "smoke" / "samples" / f"{case.get('sample', cid)}.apk"
        patched = patched_dir / f"{cid}.apk"
        if args.patch_cmd and source.is_file():
            cmd = args.patch_cmd.format(source=shlex.quote(str(source)),
                                        output=shlex.quote(str(patched)),
                                        case=cid)
            patched.parent.mkdir(parents=True, exist_ok=True)
            print(f"[smoke] {cid}: patch -> {patched}")
            subprocess.run(cmd, shell=True, check=True, timeout=600)
        if not patched.is_file():
            print(f"[smoke] {cid}: 缺少补丁产物 {patched}（先运行 build_samples.py 并在 FPA 中 Patch，或提供 --patch-cmd）",
                  file=sys.stderr)
            return 2

        log_file = output_dir / f"{cid}.logcat.txt"
        try:
            adb(args.serial, "install", "-r", "-t", str(patched), timeout=180)
            adb(args.serial, "shell", "am", "force-stop", case["package"], check=False)
            adb(args.serial, "logcat", "-c", check=False)
            adb(args.serial, "shell", "am", "start", "-W", "-n",
                f"{case['package']}/{case['activity']}")
            time.sleep(int(case.get("expect_alive_seconds", 4)))
            pid = adb(args.serial, "shell", "pidof", case["package"], check=False).stdout.strip()
            logcat = adb(args.serial, "logcat", "-d", "-s", "FPADiag:I", "FPA:I", "*:S",
                         check=False).stdout
            log_file.write_text(logcat, encoding="utf-8")
            events = set(re.findall(r'"event":"([a-z0-9_]+)"', logcat))
            events |= set(re.findall(r'FPADIAG .*?"event":"([a-z0-9_]+)"', logcat))
            missing = [e for e in case["required_events"] if e not in events]
            crash_markers = [line for line in logcat.splitlines()
                             if '"cat":"crash"' in line or 'FATAL EXCEPTION' in line]
            ok = bool(pid) and not missing and not crash_markers
            results.append({"id": cid, "ok": ok, "pid": pid, "events": sorted(events),
                            "missing": missing, "crash": crash_markers[:3]})
            print(f"[smoke] {cid}: {'PASS' if ok else 'FAIL'} pid={pid or '-'} "
                  f"missing={missing or '-'} events={sorted(events)}")
        except Exception as exc:  # noqa: BLE001
            results.append({"id": cid, "ok": False, "error": repr(exc)})
            print(f"[smoke] {cid}: ERROR {exc}", file=sys.stderr)

    report = output_dir / "report.json"
    report.write_text(json.dumps(results, ensure_ascii=False, indent=2), encoding="utf-8")
    failed = [r["id"] for r in results if not r.get("ok")]
    print(f"[smoke] {len(results) - len(failed)}/{len(results)} passed; report={report}")
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
