"""Run on a single unlocked, idle Android device with MCP enabled."""
import argparse
import json
import math
from pathlib import Path
import statistics
import subprocess
import sys
import time

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / "bridge"))
import device  # noqa: E402


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--taps", type=int, default=20, choices=range(1, 41))
    args = parser.parse_args()
    device.ensure_forward()
    if device.call("runtime_list_processes", timeout=6)["roles"].get("ui_script"):
        raise RuntimeError("another UI script is active")
    path = "/sdcard/PYScripts/_form_input_%s.ui.py" % time.time_ns()
    report = path + ".jsonl"
    code = "REPORT=%r\nTAPS=%d\n" % (report, args.taps)
    code += (HERE / "bench_ui_form_input.ui.py").read_text(encoding="utf-8")
    sid = None

    def wait(key, timeout=10):
        end = time.monotonic() + timeout
        while time.monotonic() < end:
            data = subprocess.run(["adb", "exec-out", "cat", report],
                                  capture_output=True, timeout=4).stdout
            for line in data.splitlines():
                if not line.startswith(b"{"):
                    continue
                try:
                    row = json.loads(line)
                except ValueError:
                    continue
                if key in row:
                    return row
                if row.get("result", {}).get("error"):
                    raise RuntimeError(row)
            time.sleep(.1)
        raise TimeoutError(key)

    def tap(xy):
        subprocess.run(["adb", "shell", "input", "tap", *map(str, xy)], check=True, timeout=5)

    try:
        device.write_file(path, code)
        sid = device.call("python_run", path=path, timeout=8)["scriptId"]
        bounds = wait("tap")
        print("ready", bounds, flush=True)
        for _ in range(args.taps):
            tap(bounds["tap"])
            time.sleep(.13)
        wait("typed_next")
        tap(bounds["field"])
        time.sleep(.55)
        subprocess.run(["adb", "shell", "input", "text", "alice"], timeout=6, check=True)
        result = wait("result", 16)["result"]
        for i, key in enumerate(("up_to_callback_ms", "up_to_draw_ms")):
            times = sorted(row[i] for row in result["clicks"])
            if times:
                result[key] = dict(median=statistics.median(times),
                                   p95=times[math.ceil(.95 * len(times)) - 1], max=max(times))
        print(json.dumps(result, ensure_ascii=False))
        if "error" in result or not all(result["checks"].values()) or len(result["clicks"]) != args.taps:
            raise SystemExit(1)
        (HERE / "results").mkdir(exist_ok=True)
        out = HERE / "results" / time.strftime("form_input_%Y%m%d_%H%M%S.json")
        out.write_text(json.dumps(result, indent=2), encoding="utf8", newline="\n")
    finally:
        if sid:
            for _ in range(15):
                tasks = device.call("runtime_list_tasks", limit=8, timeout=5)["tasks"]
                task = next((t for t in tasks if t["id"] == sid), {})
                if task.get("finishedAtMs"):
                    break
                time.sleep(.2)
            else:
                device.call("runtime_cancel", script_id=sid, timeout=5)
        device.rmrf(path)
        device.rmrf(report)


if __name__ == "__main__":
    main()
