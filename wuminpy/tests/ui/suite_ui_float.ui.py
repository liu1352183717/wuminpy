"""Real WindowManager integration for overlays sharing an App host."""
import json
import traceback

from wumin import JavaClass, floaty
from wumin.float.window import _FloatyWindow
from wumin.jtypes import jfloat, jint, jlong
from wumin.ui import App, Column, Component, Text
from wumin.ui.scope import Scope
from wumin.ui.scheduler import sleep

checks, hooks, survivors = [], [], []
label = Text("UI host")
app = App(Column(label))


def check(name, passed, **details):
    checks.append(dict(name=name, ok=bool(passed), **details))


class Probe(Component):
    def build(self):
        return Text("never visible")

    def on_mount(self):
        hooks.append("mounted")


def drag(view):
    motion = JavaClass("android.view.MotionEvent")
    for action, x, y, dt in ((0, 20, 20, 0), (2, 70, 100, 50), (1, 70, 100, 100)):
        event = motion.obtain(jlong(100), jlong(100 + dt), jint(action),
                              jfloat(x), jfloat(y), jint(0))
        try:
            view.dispatchTouchEvent(event)
        finally:
            event.recycle()


async def exercise():
    try:
        check("host_ready", app.host is not None and floaty.active() == 0)
        if not floaty.check_permission():
            checks.append(dict(name="float_permission", ok=None, note="overlay permission required"))
            return
        try:
            floaty.show(label)
        except ValueError:
            check("foreign_root_intact", not label._disposed and label._view is not None)
        else:
            check("foreign_root_intact", False)

        bad = Probe()
        try:
            floaty.show(bad, drag_handle=label)
        except ValueError:
            check("failed_mount", not hooks and bad._disposed and _FloatyWindow.count() == 0)
        else:
            check("failed_mount", False)

        title = Text("drag me")
        def build():
            try:
                win.show()
            except RuntimeError:
                check("reject_reentry", True)
            else:
                check("reject_reentry", False)
            return Column(title, Text("body"))
        win = floaty.Window(build, drag_handle=title, focusable=False)
        win.show()
        check("one_window", floaty.windows() == (win,) and _FloatyWindow.count() == 1)
        win.move(209, 513).resize(320, 210)
        check("resize_preserves_position", win.position() == (209, 513) and win.size == (320, 210))
        win.set_focusable(True).set_touchable(False).set_alpha(.7)
        def configured():
            lp = win.view.getLayoutParams()
            return bool(lp.flags & 16) and not (lp.flags & 8) and abs(lp.alpha - .7) < .01
        check("native_flags", app.host.run_sync(configured))
        win.set_touchable(True).set_alpha(1)
        floaty.hide_all()
        check("hidden_alive", not win.visible and win.exists and floaty.active() == 1)
        floaty.show_all()
        check("visible_again", win.visible and _FloatyWindow.count() == 1)
        await sleep(.12)
        try:
            win.set_drag_handle(label)
        except ValueError:
            check("foreign_handle_rejected", True)
        else:
            check("foreign_handle_rejected", False)
        app.host.run_sync(lambda: drag(title._view))
        check("drag", win.position() == (259, 593), position=win.position())
        win.set_drag_handle(None)
        before = win.position()
        app.host.run_sync(lambda: drag(title._view))
        check("drag_disabled", win.position() == before)
        win.set_drag_handle(title).set_snap(True).move(10, 300)
        app.host.run_sync(lambda: drag(title._view))
        inset = app.host.run_sync(lambda: round(24 * win.view.getResources().getDisplayMetrics().density))
        check("snap", win.position() == (inset, 380), position=win.position(), inset=inset)
        win.close()
        win.close()
        check("close_idempotent", win.closed and title._disposed and floaty.active() == 0)

        page = Scope("page")
        child = floaty.show(Text("page"), scope=page)
        parent = floaty.show(Text("parent"), on_close=lambda: survivors.append(
            floaty.show(Text("replacement"))))
        page.dispose()
        check("page_disposed", child.closed and parent.exists and _FloatyWindow.count() == 1)
        floaty.close_all()
        check("reentrant_close", parent.closed and len(survivors) == 1
              and survivors[0].exists and _FloatyWindow.count() == 1)
        survivors[0].hide()
        survivors.append(floaty.show(Text("visible")))
    except BaseException:
        check("exception", False, error=traceback.format_exc())
    finally:
        app.stop()


app.on_create(lambda: app.launch(exercise()))
app.run()
if survivors:
    check("app_cleanup", all(w.closed and w.view is None for w in survivors)
          and _FloatyWindow.count() == floaty.active() == 0)
with open("/sdcard/PYScripts/ui_suite_float.json", "w", encoding="utf-8") as out:
    json.dump(checks, out, ensure_ascii=False)
