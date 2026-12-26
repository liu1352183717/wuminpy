"""Regression checks for row identity, failed binds and component lifetime."""
import json
import traceback

from wumin.ui import App, Button, Column, Component, LazyColumn, State, Text
from wumin.ui.lazy import _LazyController
from wumin.ui.scheduler import sleep
from wumin.ui.view import _WIDGETS

checks, lifecycle, clicks = [], [], []


def check(name, passed, **details):
    checks.append(dict(name=name, ok=bool(passed), **details))


class Probe(Component):
    def __init__(self, name):
        super().__init__()
        self._name = name

    def build(self):
        return Text(self._name)

    def on_mount(self):
        lifecycle.append("+" + self._name)

    def on_unmount(self):
        lifecycle.append("-" + self._name)


class Item:
    def create(self):
        self.button = Button("")
        return self.button

    def bind(self, item):
        self.button.text = str(item)

        def select():
            clicks.append(item)

        self.button.on_click(select)


def fail_bind():
    source = State("test")
    before = len(_WIDGETS)

    class BadRow:
        def create(self):
            return Text(source)

        def bind(self, value):
            raise ValueError("deliberate failure")

    controller = _LazyController(None, template=BadRow)
    controller.submit([1])
    failures = 0
    try:
        for i in range(4):
            try:
                controller.bind_item(i, 0)
            except ValueError:
                failures += 1
    finally:
        controller.dispose_all()
    return failures, len(_WIDGETS) - before, len(source._subs)


first = Probe("initial")
page = Column(first)
app = App(page, progressive=True)


async def exercise():
    try:
        host = app.host
        await sleep(.35)
        second = Probe("added")
        page.add(second)
        await sleep(.2)
        check("mounted_once", lifecycle == ["+initial", "+added"], events=lifecycle[:])
        page.clear()
        check("unmounted_once", sorted(lifecycle) == sorted(
            ["+initial", "+added", "-initial", "-added"]), events=lifecycle[:])
        outcome = host.run_sync(fail_bind)
        check("failed_template_cleanup", outcome == (4, 0, 0), actual=outcome)

        label = Text("old")
        page.add(label)

        def read_after_write():
            label.text = "new"
            return str(host.run_sync(lambda: label.view.getText()))

        check("sync_after_main_write", host.run_sync(read_after_write) == "new")
        values = State(list(range(80)))
        lazy = LazyColumn(values, template=Item, height="320dp", initial_batch=4)
        page.add(lazy)
        await sleep(.7)
        ctrl = lazy._controller

        def switch_row():
            holder, (button, old) = next(
                (h, v) for h, v in ctrl._views.items() if v[0].view.isAttachedToWindow())
            # Android queues the real event. Rebind before the script can consume it.
            sent = bool(button.view.performClick())
            ctrl.bind_item(holder, 79)
            return old, sent, button

        old, sent, button = host.run_sync(switch_row)
        await sleep(.2)
        check("drop_stale_click", old != 79 and sent and not clicks, clicks=clicks[:])
        host.run_sync(lambda: button.view.performClick())
        await sleep(.2)
        check("deliver_current_click", clicks == [79], clicks=clicks[:])
        values.set([])
        await sleep(.5)
        host.run_sync(lambda: lazy.view.getRecycledViewPool().clear())
        check("empty_list_releases_rows", not ctrl._templates and not ctrl._views and not ctrl._spares)
        page.clear()
    except BaseException:
        check("exception", False, error=traceback.format_exc())
    finally:
        app.stop()


app.on_create(lambda: app.launch(exercise()))
app.run()
with open("/sdcard/PYScripts/ui_suite_ownership.json", "w", encoding="utf-8") as f:
    json.dump(checks, f, ensure_ascii=False)
