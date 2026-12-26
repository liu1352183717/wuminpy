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
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, os.path.join(ROOT, "tests", "bridge"))
import device  # noqa: E402

PKG = "com.wumin.wuminpy"
SCRIPT_LOCAL = os.path.join(HERE, "stress_ui_long.ui.py")
SCRIPT_DEVICE = "/sdcard/PYScripts/stress_ui_long.ui.py"
CFG_DEVICE = "/sdcard/PYScripts/ui_stress_cfg.json"
RESULT_DEVICE = "/sdcard/PYScripts/ui_stress_result.json"


def _sh(adb, cmd, timeout=30):
    return subprocess.run(
        adb + ["shell", cmd], capture_output=True, text=True,
        encoding="utf-8", errors="replace", timeout=timeout,
    ).stdout


def _push(adb, local, remote):
    subprocess.run(adb + ["push", local, remote], capture_output=True, timeout=60)


def _run_script():
    last = None
    for _ in range(40):
        try:
            device.call("script_pool", action="reset")
            return device.call("python_run", path=SCRIPT_DEVICE)
        except Exception as exc:
            last = exc
            time.sleep(0.25)
    raise RuntimeError("MCP not ready: %r" % (last,))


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
    tmp = os.path.join(os.environ.get("TEMP", "/tmp"), "_ui_stress_cfg.json")
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump({"seconds": args.seconds}, f)
    _push(adb, tmp, CFG_DEVICE)
    _push(adb, SCRIPT_LOCAL, SCRIPT_DEVICE)
    _sh(adb, "rm -f " + RESULT_DEVICE)
    started = time.monotonic()
    resp = _run_script()
    print("run: " + str(resp)[:200])
    samples = []
    toggles = 0
    while time.monotonic() - started < args.seconds + 8.0:
        time.sleep(args.interval)
        out = _sh(
            adb,
            "dumpsys meminfo %s | grep -E 'Java Heap|Native Heap|TOTAL PSS|TOTAL RSS'" % PKG,
        )
        rec = {"t": round(time.monotonic() - started, 1)}
        rec.update(_parse_meminfo(out))
        rec["toggles"] = toggles
        samples.append(rec)
        print(rec)
        sys.stdout.flush()
        if args.background and (time.monotonic() - started) // 20 > toggles:
            toggles += 1
            _sh(adb, "input keyevent 3")
            time.sleep(1.5)
            _sh(adb, "am start -n " + PKG + "/.MainActivity")
            time.sleep(1.0)
    txt = _sh(adb, "cat " + RESULT_DEVICE)
    try:
        result = json.loads(txt) if txt.strip() else None
    except Exception:
        result = None
    stamp = time.strftime("%Y%m%d_%H%M%S")
    path = os.path.join(args.out_dir, "stress_%s.json" % stamp)
    with open(path, "w", encoding="utf-8") as f:
        json.dump({"serial": args.serial, "seconds": args.seconds,
                   "background": args.background, "samples": samples,
                   "result": result}, f, ensure_ascii=False, indent=2)
    print("wrote " + path)
    if result is None:
        print("ERROR: no device stress result")
        sys.exit(1)
    print("cycles=%s errors=%s samples=%s" % (
        result.get("cycles"), len(result.get("errors") or []),
        len(result.get("samples") or [])))


if __name__ == "__main__":
    main()
