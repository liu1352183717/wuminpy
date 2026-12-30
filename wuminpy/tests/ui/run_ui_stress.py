"""Run the long-running UI stress script and sample process memory.

Usage:
    python tests/ui/run_ui_stress.py --serial 4306def2 --seconds 90

The device-side driver cycles router push/back, list updates and theme switches
while this script periodically collects `dumpsys meminfo` for the app process.
The combined report is written to tests/ui/results/stress_<timestamp>.json.
"""
import argparse
import json
import os
import re
import subprocess
import time
from pathlib import Path

from run_ui_all import device_session, require_idle, run_task

HERE = os.path.dirname(os.path.abspath(__file__))

PKG = "com.wumin.wuminpy"
SCRIPT_LOCAL = Path(HERE, "stress_ui_long.ui.py")


def _sh(adb, cmd, timeout=30):
    return subprocess.run(
        adb + ["shell", cmd], capture_output=True, text=True,
        encoding="utf-8", errors="replace", timeout=timeout,
    ).stdout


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
    ap.add_argument("--seconds", type=float, default=90.0)
    ap.add_argument("--interval", type=float, default=10.0)
    ap.add_argument("--background", action="store_true")
    ap.add_argument("--out-dir", default=os.path.join(HERE, "results"))
    args = ap.parse_args()
    adb = ["adb", "-s", args.serial]
    os.makedirs(args.out_dir, exist_ok=True)
    if args.seconds <= 0 or args.interval <= 0:
        ap.error("--seconds and --interval must be positive")
    samples = []
    toggles = 0
    next_sample = args.interval

    def sample():
        nonlocal toggles, next_sample
        elapsed = time.monotonic() - started
        if elapsed < next_sample:
            return
        next_sample = elapsed + args.interval
        out = _sh(
            adb,
            "dumpsys meminfo %s | grep -E 'Java Heap|Native Heap|TOTAL PSS|TOTAL RSS'" % PKG,
        )
        rec = {"t": round(time.monotonic() - started, 1)}
        rec.update(_parse_meminfo(out))
        rec["toggles"] = toggles
        samples.append(rec)
        print(rec, flush=True)
        if args.background and (time.monotonic() - started) // 20 > toggles:
            toggles += 1
            _sh(adb, "input keyevent 3")
            time.sleep(1.5)
            _sh(adb, "am start -n " + PKG + "/.MainActivity")
            time.sleep(1.0)

    with device_session(args.serial) as (device, folder):
        require_idle(device.call)
        script = folder + "/" + SCRIPT_LOCAL.name
        code = SCRIPT_LOCAL.read_text(encoding="utf-8").replace("/sdcard/PYScripts/", folder + "/")
        device.write_file(folder + "/ui_stress_cfg.json", json.dumps({"seconds": args.seconds}))
        device.write_file(script, code)
        started = time.monotonic()
        run_task(device.call, script, timeout=args.seconds + 45, on_poll=sample)
        result = device.read_json(folder + "/ui_stress_result.json")
    stamp = time.strftime("%Y%m%d_%H%M%S")
    path = os.path.join(args.out_dir, "stress_%s.json" % stamp)
    with open(path, "w", encoding="utf-8") as f:
        json.dump({"serial": args.serial, "seconds": args.seconds,
                   "background": args.background, "samples": samples,
                   "result": result}, f, ensure_ascii=False, indent=2)
    print("wrote " + path)
    if result is None:
        print("ERROR: no device stress result")
        raise SystemExit(1)
    cycles = result.get("cycles", 0)
    refreshes = result.get("refreshes", 0)
    errors = result.get("errors") or []
    print("cycles=%s refreshes=%s errors=%s samples=%s" % (
        cycles, refreshes, len(errors), len(result.get("samples") or [])))
    if errors or not cycles or refreshes != (cycles + 6) // 7:
        print(errors[0] if errors else "ERROR: incomplete route/list stress run")
        raise SystemExit(1)


if __name__ == "__main__":
    main()
