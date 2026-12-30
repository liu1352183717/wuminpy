"""Device regressions for UI resource ownership. Requires MCP and an idle phone."""
import json
from pathlib import Path
import sys
import time

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "bridge"))
import device


SCRIPT = r'''
import json, time, traceback, threading
from wumin.ui import App, Text
from wumin.ui.scope import Scope
from wumin.util import resources
from wumin.runtime import current_task_id
import wumin.proxy as proxies
import wumin.ui.theme as theme
import wumin.float as floating
from wumin.float.window import _FloatyWindow

label = Text("Resource lifecycle")
app = App(label)
results = {}
errors = []
events = []
scope = Scope("test")
window = None

def count():
    return len(proxies._script_proxies.get(current_task_id(), {}))

def check(name, ok, **data):
    results[name] = dict(ok=bool(ok), **data)

def exercise():
    global window
    try:
        resources._check_open()
        check("owner", resources._task_id == current_task_id() and bool(resources._task_id))
        base = len(threading.enumerate())
        cancels = [scope.delay(30, events.append, "late") for _ in range(40)]
        threads = len(threading.enumerate()) - base
        for cancel in cancels:
            cancel()
        for _ in range(12):
            scope.delay(0, events.append, "done")
        for _ in range(4):
            scope.interval(60, events.append, "late")()
        check("timer_threads", threads <= 1, extra=threads)
        async def complete():
            events.append("completed")
        for _ in range(10):
            scope.launch(complete)
        label.delay(.05, events.append, "widget")
        stale = Scope("stale")
        stale.interval(60, events.append, "stale", immediate=True)
        stale.dispose()

        if floating.check_permission():
            bad = Text("bad")
            try:
                floating.show(bad, drag_handle=Text("outside"))
            except ValueError:
                check("failed_window", bad._disposed and bad._view is None)
            else:
                check("failed_window", False)
            closed = floating.show(Text("closed"))
            closed.close()
            check("explicit_close", closed.view is None and not closed.exists)
            window = floating.show(Text("auto close"))

        # Warm up proxy class generation, then count retained per-animation objects.
        label.animate(duration=4000, alpha=0.8, on_end=lambda: events.append("cancelled"))
        label.cancel_animation()
        before = count()
        for _ in range(8):
            label.animate(duration=4000, alpha=0.7, on_end=lambda: events.append("cancelled"))
            label.cancel_animation()
        check("cancelled_animation", before == count(), retained=count() - before)
        label.animate(duration=35, alpha=1.0, on_end=lambda: events.append("end"))
        # Dispatch through the Android Application and the actual host event
        # queue without touching the phone's system-wide dark mode setting.
        epoch = theme._configuration_epoch
        activity = app.activity
        def dispatch():
            context = activity.getApplicationContext()
            context.onConfigurationChanged(activity.getResources().getConfiguration())
        app.host.run_sync(dispatch)
        app.delay(.6, finish, before, epoch)
    except BaseException:
        errors.append(traceback.format_exc())
        app.stop()

def finish(before, epoch):
    try:
        check("configuration_event", theme._configuration_epoch > epoch and theme._observed_dark is not None)
        check("timer_cleanup", not scope._cleanups and events.count("done") == 12, retained=len(scope._cleanups))
        check("async_cleanup", events.count("completed") == 10 and events.count("widget") == 1)
        check("no_stale", "stale" not in events and "late" not in events)
        check("end_action", before == count() and events.count("end") == 1 and "cancelled" not in events,
              retained=count() - before, events=events)
    finally:
        scope.dispose()
        app.stop()

app.on_create(lambda: app.delay(.15, exercise))
try:
    app.run()
    check("configuration_detach", theme._observed_dark is None)
    if window is not None:
        check("auto_close", not window.exists and window.view is None and _FloatyWindow.count() == 0)
finally:
    with open(RESULT, "w", encoding="utf-8") as f:
        json.dump(dict(results=results, errors=errors), f, ensure_ascii=False)
'''


def main():
    device.ensure_forward()
    if any(not t.get("finishedAtMs") for t in device.call("runtime_list_tasks", limit=32)["tasks"]):
        raise RuntimeError("use an idle phone")
    path = "/sdcard/PYScripts/_resource_%d.ui.py" % time.time_ns()
    out = path + ".json"
    row = {}
    sid = None
    try:
        device.write_file(path, "RESULT = %r\n" % out + SCRIPT)
        sid = device.call("python_run", path=path)["scriptId"]
        for _ in range(120):
            row = next(r for r in device.call("runtime_list_tasks", limit=32)["tasks"] if r["id"] == sid)
            if row.get("finishedAtMs"):
                break
            time.sleep(.25)
        assert row["state"] == "FINISHED", row
        data = device.read_json(out)
        print(json.dumps(data, ensure_ascii=False))
        assert not data["errors"] and data["results"] and all(r["ok"] for r in data["results"].values()), data
    finally:
        if sid and not row.get("finishedAtMs"):
            device.call("runtime_cancel", script_id=sid)
        device.rmrf(path)
        device.rmrf(out)


if __name__ == "__main__":
    main()
