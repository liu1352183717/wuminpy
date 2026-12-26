"""Check task ownership, argument isolation, exit codes and locations on a device."""
from pathlib import Path
import sys
import time

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "bridge"))
import device


def run(source, expected=None):
    path = f"/sdcard/PYScripts/_entry_中文🌙_{time.time_ns()}.py"
    sid = None
    try:
        device.write_file(path, source)
        sid = device.call("python_run", path=path, timeout=8)["scriptId"]
        for _ in range(40):
            time.sleep(.15)
            tasks = device.call("runtime_list_tasks", limit=12, timeout=6)["tasks"]
            record = next(t for t in tasks if t["id"] == sid)
            if not record.get("finishedAtMs"):
                continue
            sid = None
            if expected is None:
                assert record["state"] == "FINISHED", record
            else:
                assert record["state"] == "FAILED", record
                assert all(part in record["error"] for part in expected), record
            print("PASS", record["state"], record.get("error", "task ownership and argv"))
            return
        raise TimeoutError(path)
    finally:
        if sid:
            device.call("runtime_cancel", script_id=sid, timeout=6)
        device.rmrf(path)


if __name__ == "__main__":
    device.ensure_forward()
    run("""
import sys, threading, wumin
from wumin.runtime import current_task_id
from wumin.proxy import _get_script_id
from wumin.util import files, resources
assert sys.argv == [__file__], sys.argv
assert sys.orig_argv == ["python", __file__], sys.orig_argv
owner = current_task_id()
assert owner and owner == wumin.android_context.getScriptTaskId()
sys.argv = ["--debug", "--module", "fake-id"]
ids = []
worker = threading.Thread(target=lambda: ids.append((current_task_id(), _get_script_id())))
worker.start()
worker.join(2)
assert ids == [(owner, owner)], ids
""")
    run("raise SystemExit(7)", ["EXIT", "exit 7"])
    run("raise SystemExit('0')", ["EXIT", "exit 1"])
    run("raise ValueError('错误🌙')", ["EXECUTE", "ValueError", "错误🌙", ".py:1"])
    run("if (", ["EXECUTE", "SyntaxError", ".py:1"])
