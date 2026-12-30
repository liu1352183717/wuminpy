"""Standalone window checks on an idle device with draw-over-apps permission."""
import argparse
from pathlib import Path
import sys
import time

TESTS = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(TESTS / "ui"))
from run_ui_all import device_session, run_task


EXIT_SCRIPT = '''
import json
from wumin import floaty
from wumin.ui import Text
from wumin.float.window import _FloatyWindow

def save(name):
    with open(prefix + name, "w") as out:
        json.dump([floaty.active(), _FloatyWindow.count()], out)

win = floaty.show(Text("cleanup"), on_close=lambda: save(".closed"))
save(".ready")
if fail:
    raise ValueError("expected overlay failure")
win.scope.delay(12, win.close)
'''

APP_SCRIPT = '''
import json
from wumin import floaty
from wumin.float.window import _FloatyWindow
from wumin.ui import Column, Text

results = []
for progressive in (False, True):
    title = Text("title")
    app = floaty.App(Column(title, Text("body")), progressive=progressive)
    app.drag(title)

    def exercise():
        try:
            floaty.show(Text("child"))
            results.append([floaty.active(), _FloatyWindow.count(), title._view is not None])
        finally:
            app.window.close()

    app.on_create(lambda: app.delay(.2, exercise))
    app.run()
    results.append([floaty.active(), _FloatyWindow.count()])
with open(output, "w") as out:
    json.dump(results, out)
'''


def check_exit(device, path, fail):
    device.write_file(path, "prefix = %r\nfail = %r\n" % (path, fail) + EXIT_SCRIPT)
    sid = device.call("python_run", path=path)["scriptId"]
    pending = True
    cancelled = False
    try:
        deadline = time.monotonic() + 20
        while time.monotonic() < deadline:
            tasks = device.call("runtime_list_tasks", limit=32)["tasks"]
            row = next((t for t in tasks if t["id"] == sid), None)
            if row and row.get("finishedAtMs"):
                pending = False
                assert row["state"] == ("FAILED" if fail else "CANCELLED"), row
                if fail:
                    assert "expected overlay failure" in row.get("error", ""), row
                assert device.read_json(path + ".ready") == [1, 1]
                assert device.read_json(path + ".closed") == [0, 0]
                return
            if not fail and not cancelled and device.exists(path + ".ready"):
                device.call("runtime_cancel", script_id=sid)
                cancelled = True
            time.sleep(.2)
        raise TimeoutError(path)
    finally:
        if pending:
            device.call("runtime_cancel", script_id=sid)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    with device_session(parser.parse_args().serial) as (device, folder):
        if any(not t.get("finishedAtMs") for t in device.call("runtime_list_tasks", limit=64)["tasks"]):
            raise RuntimeError("use an idle phone")
        path = folder + "/lifecycle.py"
        source = (TESTS / "auto/floaty_lifecycle.py").read_text(encoding="utf-8")
        device.write_file(path, source.replace("/sdcard/PYScripts/floaty_lifecycle.json", path + ".json"))
        run_task(device.call, path, timeout=20)
        report = device.read_json(path + ".json")
        assert not report.get("error") and report["after_body"] and report["error_visible"], report
        print("PASS standalone", report)
        path = folder + "/app.py"
        device.write_file(path, "output = %r\n" % (path + ".json") + APP_SCRIPT)
        run_task(device.call, path, timeout=20)
        results = device.read_json(path + ".json")
        assert results == [[2, 2, True], [0, 0]] * 2, results
        print("PASS FloatApp synchronous + progressive")
        check_exit(device, folder + "/failure.py", True)
        check_exit(device, folder + "/cancel.py", False)
        print("PASS failure + cancellation")


if __name__ == "__main__":
    main()
