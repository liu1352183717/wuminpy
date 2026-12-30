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
RELEASE = SCRIPT + ".release"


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
    device.rmrf(RELEASE)
    device.write_file(SCRIPT, """
import json, os, sys, threading, time
unexpected = sorted({"asyncio", "typing", "traceback"}.intersection(sys.modules))
assert not unexpected, "unused imports during UI warmup: " + str(unexpected)
from wumin import android_context
from wumin.util.resources import on_exit
task = str(android_context.getScriptTaskId())
entry = [os.getpid(), task, sys.argv[0], threading.current_thread() is threading.main_thread()]
def report():
    with open(%r, "w") as f:
        json.dump(entry, f)
    deadline = time.monotonic() + 3
    while not os.path.exists(%r) and time.monotonic() < deadline:
        time.sleep(.02)
on_exit(report)
if %r:
    os._exit(17)
android_context.finish()
""" % (OUTPUT, RELEASE, crash))
    sid = device.call("python_run", path=SCRIPT, timeout=8)["scriptId"]
    if not crash:
        try:
            check(wait_until(lambda: device.exists(OUTPUT), 8, .05), "cleanup did not start", sid)
            services = subprocess.check_output(
                ["adb", "shell", "dumpsys", "activity", "services", "com.wumin.wuminpy"], timeout=3)
            check(any(b"ConnectionRecord" in line and b"UiWarmupService" in line
                      for line in services.splitlines()), "UI unbound before cleanup completed", sid)
        finally:
            device.write_file(RELEASE, "done")
    check(wait_until(lambda: task_by_id(sid).get("finishedAtMs"), 12, 0.15), "task stuck", sid)
    task = task_by_id(sid)
    expected = "CRASHED" if crash else "FINISHED"
    check(task["state"] == expected and task.get("uiPrewarmed") is True, "unexpected task", task)
    if not crash:
        report = json.loads(device.read_text(OUTPUT))
        check(report == [pid, sid, SCRIPT, True], "wrong pid, owner, argv or thread", report)
    return pid


def cancel_during_start(wait_for_start):
    """Race STOP against both the READY handshake and a busy VM worker."""
    background()
    device.write_file(SCRIPT, "import time\nwhile True: time.sleep(.02)\n")
    foreground()
    check(wait_until(lambda: processes().get("uiWarmup") == "preparing", 8, .02),
          "missed preparation window")
    sid = device.call("python_run", path=SCRIPT, timeout=8)["scriptId"]
    try:
        if wait_for_start:
            check(wait_until(lambda: task_by_id(sid)["state"] == "RUNNING", 6, .01),
                  "START not acknowledged", task_by_id(sid))
        check(device.call("runtime_cancel", script_id=sid).get("ok"), "cancel rejected", sid)
        # The host kills a non-responsive child after 8 seconds. A forced
        # termination would mask a lost START or a missing returned() signal.
        check(wait_until(lambda: task_by_id(sid)["state"] == "CANCELLED", 6, .05),
              "cancel did not settle before watchdog", task_by_id(sid))
    finally:
        if not task_by_id(sid).get("finishedAtMs"):
            device.call("runtime_cancel", script_id=sid)


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--expiry", action="store_true")
    parser.add_argument("--crash-runs", type=int, default=1,
                        help="repeat early process death followed by a real UI launch")
    args = parser.parse_args()
    if args.crash_runs < 1:
        parser.error("--crash-runs must be positive")
    device.ensure_forward()
    check(pool_idle(pool()) and not any(t["state"] in ("STARTING", "RUNNING", "STOPPING", "QUEUED")
          for t in device.call("runtime_list_tasks", limit=64)["tasks"]), "device has active tasks")
    try:
        cancel_during_start(False)
        cancel_during_start(True)
        print("PASS UI cancellation at submission and after START", flush=True)
        background()
        foreground()
        pids = [launch()]
        for _ in range(args.crash_runs):
            # Death before the first draw can cause Android to restore the
            # previous Activity. A stale window must not block the next run.
            pids.extend((launch(crash=True), launch()))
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
        device.rmrf(RELEASE)
        foreground()


if __name__ == "__main__":
    main()
