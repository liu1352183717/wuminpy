"""Device regression for UI prewarming. Run on an idle device with MCP enabled.

Moves the host to the background and resets the script pool. Select a device
via ANDROID_SERIAL. The optional --expiry test waits for the idle lease to end.
"""
import argparse
import json
import subprocess
import time

from run_runtime_all import SLEEP_SCRIPT, check, device, pool, pool_idle, task_by_id, wait_until

MAIN = "com.wumin.wuminpy/.MainActivity"
SCRIPT = SLEEP_SCRIPT + ".ui.py"
OUTPUT = SCRIPT + ".json"


def processes():
    return device.call("runtime_list_processes", timeout=4)


def empty():
    status = processes()
    return status.get("uiWarmup") == "idle" and not any(
        p["process"].endswith(":ui_script") for p in status["processes"])


def wait_empty(timeout=8):
    check(wait_until(empty, timeout, 0.15), "UI process not reclaimed", processes())


def foreground():
    subprocess.run(["adb", "shell", "am", "start", "-W", "-n", MAIN], check=True)


def background():
    subprocess.run(["adb", "shell", "input", "keyevent", "KEYCODE_HOME"], check=True)
    # An already-empty pool says nothing about Activity.onStop. Wait for
    # Android to move the main process out of the foreground before returning.
    check(wait_until(lambda: any(p["role"] == "main" and p["importance"] > 100
                                 for p in processes()["processes"]), 8, 0.15),
          "host did not enter background")
    wait_empty()


def ready():
    check(wait_until(lambda: processes().get("uiWarmup") == "ready", 12, 0.1),
          "UI warmup timed out", processes())
    snap = device.call("runtime_get_memory", timeout=5)
    rows = [p for p in snap["processes"] if p["role"] == "ui_warmup"]
    check(len(rows) == 1 and rows[0]["managed"] and pool_idle(pool()), "wrong idle ownership", snap)
    print("idle pid=%s pssKb=%s" % (rows[0]["pid"], rows[0].get("pssKb")), flush=True)
    return rows[0]["pid"]


def launch(crash=False):
    pid = ready()
    device.rmrf(OUTPUT)
    device.write_file(SCRIPT, """
import json, os, sys, threading
from wumin import android_context
from wumin.util.resources import on_exit
task = str(android_context.getScriptTaskId())
entry = [os.getpid(), task, sys.argv[0], threading.current_thread() is threading.main_thread()]
def report():
    with open(%r, "w") as f:
        json.dump(entry, f)
on_exit(report)
if %r:
    os._exit(17)
android_context.finish()
""" % (OUTPUT, crash))
    sid = device.call("python_run", path=SCRIPT, timeout=8)["scriptId"]
    check(wait_until(lambda: task_by_id(sid).get("finishedAtMs"), 12, 0.15), "task stuck", sid)
    task = task_by_id(sid)
    expected = "CRASHED" if crash else "FINISHED"
    check(task["state"] == expected and task.get("uiPrewarmed") is True, "unexpected task", task)
    if not crash:
        report = json.loads(device.read_text(OUTPUT))
        check(report == [pid, sid, SCRIPT, True], "wrong pid, owner, argv or thread", report)
    return pid


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--expiry", action="store_true")
    args = parser.parse_args()
    device.ensure_forward()
    check(pool_idle(pool()) and not any(t["state"] in ("STARTING", "RUNNING", "STOPPING", "QUEUED")
          for t in device.call("runtime_list_tasks", limit=64)["tasks"]), "device has active tasks")
    try:
        background()
        foreground()
        pids = [launch(), launch(crash=True), launch()]
        check(len(set(pids)) == len(pids), "process reused across scripts", pids)
        ready()
        background()
        foreground()
        check(wait_until(lambda: processes().get("uiWarmup") == "preparing", 8, 0.02),
              "missed preparation window")
        device.call("script_pool", action="reset", timeout=6)
        # A pending process creation can outlive the unbind.
        time.sleep(4)
        wait_empty()
        if args.expiry:
            background()
            foreground()
            ready()
            wait_empty(68)
        print("PASS warmup, isolation, crash recovery, background, reset", flush=True)
    finally:
        device.rmrf(SCRIPT)
        device.rmrf(OUTPUT)
        foreground()


if __name__ == "__main__":
    main()
