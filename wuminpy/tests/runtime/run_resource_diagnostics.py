"""Device checks for runtime_get_resources. Requires MCP and an idle phone."""
from contextlib import contextmanager
from pathlib import Path
import sys
import time

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "bridge"))
import device


TERMINAL = ("FINISHED", "FAILED", "CANCELLED", "CRASHED")


def query(sid):
    return device.call("runtime_get_resources", task_id=sid, timeout=5)


def tasks():
    return device.call("runtime_list_tasks", limit=64)["tasks"]


def wait(sid, ready):
    end = time.monotonic() + 20
    while time.monotonic() < end:
        report = query(sid)
        if report.get("phase") == "final":
            assert report.get("state") in TERMINAL, report
        if ready(report):
            return report
        if report.get("reason") == "no_final_report":
            break
        time.sleep(.12)
    raise AssertionError(report)


@contextmanager
def script(code, suffix=".py"):
    path = "/sdcard/PYScripts/_diag_%d%s" % (time.time_ns(), suffix)
    gate = path + ".go"
    sid = None
    try:
        device.write_file(path, "gate = %r\n" % gate + code)
        sid = device.call("python_run", path=path)["scriptId"]
        yield sid, gate
    finally:
        if sid and any(t["id"] == sid and not t.get("finishedAtMs") for t in tasks()):
            device.call("runtime_cancel", script_id=sid)
        device.rmrf(path)
        device.rmrf(gate)
        device.rmrf(gate + ".pid")


def finished(sid, state="FINISHED"):
    result = wait(sid, lambda r: r["state"] == state)
    assert result["available"] and result["phase"] == "final", result
    for key in ("callbacks", "buffers", "receivers", "transports", "workers",
                "proxies", "proxyHandles", "timers", "coroutines", "windows"):
        assert result["after"][key] == 0, result
    return result


def ordinary(cancel):
    with script("""
import builtins, os, time
from wumin.util import android, resources, shared_buffer
def fail():
    raise RuntimeError('intentional cleanup error')
resources.on_exit(fail)
undo = android.register_receiver(lambda i: None, 'com.wumin.diag.TEMP')
assert undo()
android.register_receiver(lambda i: None, 'com.wumin.diag.ACTIVE')
closed = shared_buffer.create(128)
closed.close()
builtins._held = shared_buffer.create(128)
end = time.monotonic() + 25
while not os.path.exists(gate) and time.monotonic() < end:
    time.sleep(.05)
""") as (sid, gate):
        live = wait(sid, lambda r: r.get("current", {}).get("buffers") == 1)["current"]
        assert live["receivers"] == 1 and live["callbacks"] == 2, live
        assert live["registered"] == 3 and live["revoked"] == 1, live
        assert live["proxies"] and live["proxyHandles"], live
        if cancel:
            assert device.call("runtime_cancel", script_id=sid)["ok"]
        else:
            device.write_file(gate, "go")
        final = finished(sid, "CANCELLED" if cancel else "FINISHED")
        assert final["before"]["buffers"] == 1 and final["before"]["receivers"] == 1, final
        assert final["after"]["executed"] == 2 and final["after"]["cleanupErrors"] == 1, final
        print("OK", final["state"], final)


def ui():
    with script("""
import asyncio
from wumin.ui import App, Text
import wumin.float as floating
app = App(Text('Resource diagnostics'))
def start():
    if floating.check_permission():
        floating.show(Text('Temporary'))
    app.interval(60, lambda: None)
    app.launch(asyncio.sleep(60))
    app.delay(4, app.stop)
app.on_create(start)
app.run()
""", ".ui.py") as (sid, gate):
        live = wait(sid, lambda r: r.get("current", {}).get("timers", 0) >= 2)["current"]
        assert live["coroutines"] >= 1, live
        finished(sid)
        print("OK UI", live)


def session():
    try:
        result = device.call("python_eval", engine="app",
                             code="from wumin.util.resources import on_exit\nundo = on_exit(lambda: None)")
        assert result["ok"], result
        sid = next(t["id"] for t in tasks() if t["type"] == "session" and not t.get("finishedAtMs"))
        live = wait(sid, lambda r: r.get("current", {}).get("callbacks", 0) >= 1)
        print("OK session live", live)
    finally:
        device.call("python_session", action="stop")
    result = wait(sid, lambda r: r["state"] in ("FINISHED", "CANCELLED"))
    assert result["available"] and result["phase"] == "final", result
    assert result["after"]["executed"] >= 1, result
    print("OK session cleanup")


def frozen_sampling():
    """A timed-out sample must not poison later live queries; needs root to thaw the child."""
    try:
        root = "uid=0" in device.adb_shell("su -c id", timeout_ms=5000)
    except Exception as exc:  # noqa: BLE001
        print("SKIP frozen sampling:", exc)
        return
    if not root:
        print("SKIP frozen sampling: adb root unavailable")
        return
    with script("""
import os, signal, time
with open(gate + '.pid', 'w') as f:
    f.write(str(os.getpid()))
time.sleep(.15)
os.kill(os.getpid(), signal.SIGSTOP)
end = time.monotonic() + 30
while time.monotonic() < end:
    time.sleep(.05)
""") as (sid, gate):
        pid_file = gate + ".pid"
        end = time.monotonic() + 8
        pid = None
        while time.monotonic() < end:
            raw = (device.read_text(pid_file) or "").strip()
            if raw.isdigit():
                pid = int(raw)
                break
            time.sleep(.05)
        assert pid, "script did not publish its pid"
        end = time.monotonic() + 5
        stopped = False
        while time.monotonic() < end:
            status = device.adb_shell("cat /proc/%d/status" % pid, timeout_ms=5000)
            state = next((line.split()[1] for line in status.splitlines()
                          if line.startswith("State:")), "")
            if state.startswith("T"):
                stopped = True
                break
            time.sleep(.05)
        assert stopped, "script process was not stopped"
        timings = []
        for _ in range(3):
            started = time.monotonic()
            report = query(sid)
            timings.append(round((time.monotonic() - started) * 1000))
            assert report.get("available") is False and report.get("reason") == "timeout", report
        device.adb_shell("su -c 'kill -CONT %d'" % pid, timeout_ms=5000)
        live = None
        end = time.monotonic() + 8
        while time.monotonic() < end:
            report = query(sid)
            if report.get("available") and report.get("phase") == "live":
                live = report
                break
            time.sleep(.03)
        assert live is not None and live.get("state") == "RUNNING", report
        for _ in range(4):
            report = query(sid)
            assert report.get("available") and report.get("phase") == "live", report
        assert device.call("runtime_cancel", script_id=sid)["ok"]
        final = finished(sid, "CANCELLED")
        print("OK frozen sampling retry", timings, "after", final["after"])


def main():
    device.ensure_forward()
    if any(not t.get("finishedAtMs") for t in tasks()):
        raise RuntimeError("use an idle phone")
    assert query("missing-%d" % time.time_ns())["ok"] is False
    print("OK unknown task")
    ordinary(False)
    ordinary(True)
    ui()
    session()
    frozen_sampling()
    with script("import os\nos._exit(7)") as (sid, gate):
        result = wait(sid, lambda r: r["state"] == "CRASHED")
        assert not result["available"] and result["reason"] == "no_final_report", result
        print("OK crash", result)


if __name__ == "__main__":
    main()
