"""Native listener ownership, dialog dismissal and animation cancellation."""
import json
import traceback

from wumin import proxy
from wumin.ui import (App, BottomNav, Button, Column, Input, NavigationRail,
                      Scaffold, SwipeRefresh, Tabs, Text, sleep)
from wumin.ui import dialogs, events
from wumin.ui.startup import StartupProbe

checks = []
anchor = Button("anchor")
root = Column(anchor)
app = App(root)


def check(name, passed, **details):
    checks.append(dict(name=name, ok=bool(passed), **details))


def registered():
    return {key for table in proxy._script_proxies.values() for key in table}


def released(listener):
    return (proxy.get_python_object(listener._py_ref) is None
            and not listener.__proxy__.ref.handle)


async def animation_cases(host):
    from wumin.ui.anim import sequence
    from wumin.ui.lazy import _LazyController

    before = registered()
    ended = []
    for index in range(12):
        anchor.animate(alpha=.5 if index % 2 else 1, duration=240,
                       on_end=lambda _, i=index: ended.append(i))
    await sleep(.55)
    check("interrupted_animations_released", ended == [11] and not registered() - before,
          ended=ended[:], retained=len(registered() - before))
    anchor.cancel_animation()
    ended.clear()
    anchor.animate(alpha=.8, rotation=30, duration=180, on_end=lambda: ended.append("turn"))
    anchor.animate(alpha=1, duration=90, on_end=lambda: ended.append("fade"))
    await sleep(.45)
    check("partial_override_keeps_other_properties",
          sorted(ended) == ["fade", "turn"] and not registered() - before, ended=ended[:])

    class Row:
        def create(self):
            self.label = Text("row")
            return self.label

        def bind(self, item):
            self.label.text = str(item)
            self.label.animate(alpha=.9, duration=100, on_end=lambda: ended.append(item))

    ended.clear()
    ctrl = _LazyController(None, template=Row)
    ctrl.submit([1, 2])
    try:
        host.run_sync(lambda: ctrl.bind_item(1, 0))
        label = ctrl._views[1][0]
        label.animate(rotation=15, duration=180, on_end=lambda: ended.append("old"))
        old_sequence = sequence(label, {"delay": 120, "duration": 50,
                                        "scale_x": .9, "on_end": lambda: ended.append("late")})
        host.run_sync(lambda: ctrl.bind_item(1, 1))
        await sleep(.45)
        check("rebound_row_ignores_old_animations", ended == [2], ended=ended[:])
        label.animate(alpha=.7, duration=80, on_end=lambda: ended.append("current"))
        old_sequence.cancel()
        await sleep(.3)
        check("old_sequence_cannot_cancel_current_row", "current" in ended)
    finally:
        ctrl.dispose_all()


async def exercise():
    try:
        host = app.host
        clicked = []
        anchor.on_click(lambda: clicked.append(1))
        field = Input(on_text_change=lambda *_: None)
        tabs = Tabs(["A", "B"])
        nav = BottomNav(["A", "B"])
        rail = NavigationRail(["A", "B"])
        refresh = SwipeRefresh(Text("child"), on_refresh=lambda: None)
        drawer = Scaffold(Text("body"), drawer=Text("panel"), height="100dp")
        group = Column(field, tabs, nav, rail, refresh, drawer,
                       Button("other", on_click=lambda: None))
        root.add(group)
        await sleep(.12)
        listeners = [field._text_watcher, tabs._tab_listener, nav._nav_listener,
                     rail._nav_listener, refresh._refresh_listener, drawer._drawer_listener]
        original = field.view
        root.remove(group)
        host.sync()
        for name, obj in zip(("text", "tabs", "nav", "rail", "refresh", "drawer"), listeners):
            check(name + "_released", released(obj))
        check("text_unregistered", (events._view_key(original), "text") not in events._BINDINGS)
        host.run_sync(lambda: anchor.view.performClick())
        await sleep(.08)
        check("shared_listener_survives", clicked == [1])

        probe = StartupProbe(app, host).prepare()
        listener = probe.listener
        try:
            host.run_sync(probe.close)
        except Exception:
            pass
        check("unstarted_probe_released", released(listener))
        try:
            from wumin.ui.activity import LifecycleObserver
            observer = LifecycleObserver()
            seen = []
            observer.set_callback("onDestroy", seen.append)
            observer.onDestroy(42)
            check("lifecycle_observer", seen == [42] and released(observer))
        except Exception as exc:
            check("lifecycle_observer", False, error=str(exc))

        before = registered()
        ended = []
        anchor.animate(alpha=.8, duration=600, on_end=lambda: ended.append(True))
        anchor.cancel_animation()
        await sleep(.12)
        check("animation_cancelled", not ended and not registered() - before)
        anchor.animate(alpha=1, duration=70, on_end=lambda: ended.append(True))
        await sleep(.35)
        check("animation_completed", ended == [True] and not registered() - before)
        await animation_cases(host)

        received = []
        before = registered()
        cleanup_count = len(host.app_scope._cleanups)
        def broken_window(own):
            own(dialogs._make_click_listener(received.append))
            raise ValueError("intentional setup failure")

        try:
            dialogs._show_window(host, broken_window)
        except ValueError:
            pass
        check("window_setup_failure_releases_proxy", not registered() - before)

        rejected = False
        try:
            dialogs.bottom_sheet(content=anchor)
        except ValueError:
            rejected = True
        check("sheet_rejects_mounted_content", rejected and anchor._parent is root
              and not anchor._disposed)

        sheet = Text("sheet")
        for name, show in (
            ("alert", lambda: dialogs.show_alert("ok", positive_callback=received.append)),
            ("cancel", lambda: dialogs.show_alert("cancel", positive_callback=received.append,
                                                  negative_text="no", negative_callback=received.append)),
            ("prompt", lambda: dialogs.prompt(default="hello", on_confirm=received.append)),
            ("date", lambda: dialogs.date_picker(on_pick=received.append)),
            ("time", lambda: dialogs.time_picker(on_pick=received.append)),
            ("menu", lambda: dialogs.popup_menu(anchor, ["one"], received.append)),
            ("sheet", lambda: dialogs.bottom_sheet(content=sheet,
                                                    on_dismiss=lambda: received.append("closed"))),
            ("snackbar", lambda: dialogs.snackbar("saved", "indefinite", "undo", received.append)),
        ):
            before = registered()
            try:
                dialog = show()
                await sleep(.35 if name == "snackbar" else .12)
                if name in ("alert", "prompt"):
                    host.run_sync(lambda: dialog.getButton(-1).performClick())
                elif name == "cancel":
                    host.run_sync(dialog.cancel)
                else:
                    host.run_sync(dialog.dismiss)
                for _ in range(20):
                    await sleep(.05)
                    if not registered() - before:
                        break
                remaining = registered() - before
                check(name + "_dismissed", not remaining, retained=len(remaining))
            except Exception:
                check(name + "_dismissed", False, error=traceback.format_exc())
        check("dialog_callbacks_once", received == [-1, "hello", "closed"] and sheet._disposed,
              received=received)
        check("window_cleanup_unlinked", len(host.app_scope._cleanups) == cleanup_count)
    except BaseException:
        check("exception", False, error=traceback.format_exc())
    finally:
        app.stop()


app.on_create(lambda: app.launch(exercise()))
app.run()
with open("/sdcard/PYScripts/ui_suite_listeners.json", "w", encoding="utf-8") as out:
    json.dump(checks, out)
