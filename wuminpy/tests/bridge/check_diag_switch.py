#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""检查 debug / Release 两个 libwuminpy.so 是否按编译期开关暴露诊断入口。

Release 产物默认由 tools/build_native_so.ps1 -Release 生成，不入库；
在新机器上先重新生成再运行本脚本，或用 --debug/--release 指定路径。
"""
import argparse
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2] / "wuminpy"
DIAG_NAMES = [
    "diag_get",
    "diag_cache_reset",
    "diag_cache_prime",
    "diag_object_prime",
    "diag_object_collect",
    "diag_callback_collect",
    "stats_reset",
    "stats_cb_reset",
    "stats_cb_get",
    "stats_get",
    "set_gil_release",
]
CORE_NAMES = ["call_static", "call_instance", "bind_static", "create_subclass"]


def present(path: Path, names):
    data = path.read_bytes()
    return {name: (name.encode("ascii") in data) for name in names}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--debug", default=str(ROOT / "python/src/main/jniLibs/arm64-v8a/libwuminpy.so"))
    ap.add_argument("--release", default=str(ROOT / "backup/libwuminpy_nodiag.so"))
    ap.add_argument("--out", default="")
    args = ap.parse_args()

    debug = Path(args.debug)
    release = Path(args.release)
    for p in (debug, release):
        if not p.is_file():
            print("缺少 .so: %s" % p)
            return 2

    result = {
        "debug": str(debug),
        "release": str(release),
        "debug_diag": present(debug, DIAG_NAMES),
        "release_diag": present(release, DIAG_NAMES),
        "debug_core": present(debug, CORE_NAMES),
        "release_core": present(release, CORE_NAMES),
    }
    result["ok"] = (
        all(result["debug_diag"].values())
        and not any(result["release_diag"].values())
        and all(result["debug_core"].values())
        and all(result["release_core"].values())
    )
    text = json.dumps(result, ensure_ascii=False, indent=1)
    print(text)
    if args.out:
        Path(args.out).write_text(text + "\n", encoding="utf-8")
        print("saved: " + args.out)
    return 0 if result["ok"] else 1


if __name__ == "__main__":
    sys_exit = main()
    raise SystemExit(sys_exit)
