# -*- coding: utf-8 -*-
"""Run the 10k-row LazyColumn scroll soak and sample process memory.

Usage:
    python tests/ui/run_ui_soak_scroll.py --serial 4306def2 --seconds 1800
"""
import argparse
import json
import os
import re
import subprocess
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, os.path.join(ROOT, "tests", "bridge"))
import device  # noqa: E402

PKG = "com.wumin.wuminpy"
SCRIPT_LOCAL = os.path.join(HERE, "soak_ui_scroll.ui.py")
SCRIPT_DEVICE = "/sdcard/PYScripts/soak_ui_scroll.ui.py"
CFG_DEVICE = "/sdcard/PYScripts/ui_soak_scroll_cfg.json"
RESULT_DEVICE = "/sdcard/PYScripts/ui_soak_scroll_result.json"


def _sh(adb, cmd, timeout=30):
    return subprocess.run(
        adb + ["shell", cmd], capture_output=True, text=True,
        encoding="utf-8", errors="replace", timeout=timeout,
    ).stdout


def _push(adb, local, remote):
    subprocess.run(adb + ["push", local, remote], capture_output=True, timeout=60)


def _parse_meminfo(text):
    out = {}
    for key, pattern in (
        ("java_heap_kb", r"Java Heap:\s*(\d+)"),
        ("native_heap_kb", r"Native Heap:\s*(\d+)"),
        ("total_pss_kb", r"TOTAL PSS:\s*(\d+)"),
        ("total_rss_kb", r"TOTAL RSS:\s*(\d+)"),
    ):
        m = re.search(pattern, text)
        if m:
            out[key] = int(m.group(1))
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", required=True)
    ap.add_argument("--seconds", type=float, default=1800.0)
    ap.add_argument("--items", type=int, default=10000)
    ap.add_argument("--sample-interval", type=float, default=30.0)
    ap.add_argument("--poll", type=float, default=15.0)
    ap.add_argument("--out-dir", default=os.path.join(HERE, "results"))
    args = ap.parse_args()
    adb = ["adb", "-s", args.serial]
    os.makedirs(args.out_dir, exist_ok=True)
    tmp = os.path.join(os.environ.get("TEMP", "/tmp"), "_ui_soak_cfg.json")
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump({"seconds": args.seconds, "items": args.items,
                   "sample_interval": args.sample_interval}, f)
    _push(adb, tmp, CFG_DEVICE)
    _push(adb, SCRIPT_LOCAL, SCRIPT_DEVICE)
    _sh(adb, "rm -f " + RESULT_DEVICE)
    started = time.monotonic()
    device.call("script_pool", action="reset")
    resp = device.call("python_run", path=SCRIPT_DEVICE)
    print("run: " + str(resp)[:200])
    samples = []
    while time.monotonic() - started < args.seconds + 120.0:
        time.sleep(args.poll)
        out = _sh(
            adb,
            "dumpsys meminfo %s | grep -E 'Java Heap|Native Heap|TOTAL PSS|TOTAL RSS'" % PKG,
        )
        rec = {"t": round(time.monotonic() - started, 1)}
        rec.update(_parse_meminfo(out))
        samples.append(rec)
        print(rec)
        sys.stdout.flush()
        txt = _sh(adb, "cat " + RESULT_DEVICE)
        if txt.strip():
            try:
                result = json.loads(txt)
            except Exception:
                result = None
            if result is not None:
                stamp = time.strftime("%Y%m%d_%H%M%S")
                path = os.path.join(args.out_dir, "soak_scroll_%s.json" % stamp)
                with open(path, "w", encoding="utf-8") as f:
                    json.dump({"serial": args.serial, "seconds": args.seconds,
                               "items": args.items, "samples": samples,
                               "result": result}, f, ensure_ascii=False, indent=2)
                print("wrote " + path)
                print("cycles=%s jumps=%s errors=%s device_samples=%s" % (
                    result.get("cycles"), result.get("jumps"),
                    len(result.get("errors") or []), len(result.get("samples") or [])))
                return 0
    print("ERROR: no soak result")
    return 1


if __name__ == "__main__":
    raise SystemExit(main())
