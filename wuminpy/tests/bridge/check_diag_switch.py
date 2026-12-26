#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""检查 debug / Release 两个 libwuminpy.so 是否按编译期开关暴露诊断入口。

用 --debug 指向启用诊断接口的临时库。--release 默认检查主工程中的发布库。
"""
import argparse
import json
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
DIAG_NAMES = [
    "diag_get",
    "jni_live_refs",
    "diag_cache_reset",
    "diag_cache_prime",
    "diag_callback_collect",
    "stats_reset",
    "stats_cb_reset",
    "stats_cb_get",
    "stats_get",
    "set_gil_release",
]
REMOVED_NAMES = ["diag_object_prime", "diag_object_collect", "OBJREF:", "PYREF:"]
CORE_NAMES = ["_next_proxy_id", "call_static", "call_instance", "bind_static", "create_subclass"]


def present(path: Path, names):
    data = path.read_bytes()
    return {name: (name.encode("ascii") in data) for name in names}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--debug", required=True)
    ap.add_argument("--release", default=str(ROOT / "python/src/main/jniLibs/arm64-v8a/libwuminpy.so"))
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
        "debug_removed": present(debug, REMOVED_NAMES),
        "release_removed": present(release, REMOVED_NAMES),
        "debug_core": present(debug, CORE_NAMES),
        "release_core": present(release, CORE_NAMES),
    }
    result["ok"] = (
        all(result["debug_diag"].values())
        and not any(result["release_diag"].values())
        and not any(result["debug_removed"].values())
        and not any(result["release_removed"].values())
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
