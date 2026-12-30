"""Standalone overlay smoke test. No run(), sleep or explicit event loop."""
import json
import time
import traceback

from wumin import floaty
from wumin.float.window import _FloatyWindow
from wumin.ui import Button, Text
from wumin.ui.host import get_host

res = {}


def save():
    with open("/sdcard/PYScripts/floaty_lifecycle.json", "w") as out:
        json.dump(res, out, ensure_ascii=False)


def finish():
    try:
        res["after_body"] = body_done and win.exists and floaty.active() == 1
        res["pos_moved"] = win.position()
        floaty.close_all()
        res["native_after_close_all"] = _FloatyWindow.count()
        res["active_after"] = floaty.active()
        assert res["after_body"] and win.closed
        assert res["pos_immediate"] == (120, 640) and res["pos_moved"] == (260, 820)
        assert res["active_after"] == res["native_after_close_all"] == 0
    except BaseException:
        res["error"] = traceback.format_exc()
        floaty.close_all()
    finally:
        save()


def click():
    get_host().run_sync(win.view.performClick)


body_done = False
try:
    res["permission"] = floaty.check_permission()
    start = time.monotonic()
    win = floaty.Window(Button("LIFECYCLE_TEST", on_click=finish), x=120, y=640)
    win.show()
    res["show_ms"] = round((time.monotonic() - start) * 1000)
    res["pos_immediate"] = win.position()
    res["exists"] = win.exists
    res["native_before"] = _FloatyWindow.count()
    win.move(260, 820)
    other = floaty.show(Text("second"))
    other.close()
    try:
        floaty.show(lambda ctx: None)
    except ValueError as exc:
        res["error_visible"] = "None" in str(exc)
    win.scope.delay(.15, click)
    win.scope.delay(5, floaty.close_all)
    body_done = True
except BaseException:
    res["error"] = traceback.format_exc()
    floaty.close_all()
    save()
