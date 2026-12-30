"""Measure task creation to first Python statement on an idle MCP device."""
import argparse
import math
import statistics
import time

from run_entry import device


def measure(path, marker):
    device.rmrf(marker)
    sid = device.call("python_run", path=path, timeout=8)["scriptId"]
    deadline = time.monotonic() + 12
    while time.monotonic() < deadline:
        tasks = device.call("runtime_list_tasks", limit=16, timeout=5)["tasks"]
        task = next((t for t in tasks if t["id"] == sid), None)
        if task and task.get("finishedAtMs"):
            if task["state"] != "FINISHED":
                raise RuntimeError(task)
            entry, loaded = device.read_text(marker).split()
            elapsed = float(entry) - task["createdAtMs"]
            if not 0 <= elapsed <= task["finishedAtMs"] - task["createdAtMs"] + 1:
                raise ValueError("inconsistent device timestamps")
            return elapsed, loaded
        time.sleep(.15)
    device.call("runtime_cancel", script_id=sid)
    raise TimeoutError(sid)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--runs", type=int, default=12)
    args = parser.parse_args()
    if args.runs < 1:
        parser.error("--runs must be positive")
    device.ensure_forward()
    folder = f"/sdcard/PYScripts/_entry_bench_{time.time_ns()}"
    path, marker = folder + "/main.py", folder + "/time.txt"
    device.mkdirp(folder)
    try:
        device.write_file(path, "import sys,time\nt=time.time_ns()/1e6\n"
                          f"with open({marker!r},'w') as f:f.write(str(t)+' '+str('traceback' in sys.modules))\n")
        measure(path, marker)  # exclude the first run after deployment
        samples = [measure(path, marker) for _ in range(args.runs)]
        times = sorted(t for t, _ in samples)
        print("samples_ms", [round(t, 2) for t, _ in samples])
        print("task_to_entry median=%.2f p95=%.2f traceback_loaded=%d/%d" % (
            statistics.median(times), times[math.ceil(.95 * len(times)) - 1],
            sum(loaded == "True" for _, loaded in samples), len(times)))
    finally:
        device.rmrf(folder)


if __name__ == "__main__":
    main()
