# -*- coding: utf-8 -*-
"""Lazy 边界：空、单条、500 条、快速替换、滚动、移除。"""
import json

from wumin.ui.app import App
from wumin.ui.layouts import VStack
from wumin.ui.widgets import Text
from wumin.ui.lazy import LazyList, LazyGrid
from wumin.ui.state import State
from wumin.ui.scheduler import sleep

RESULT = "/sdcard/PYScripts/ui_suite_lazy.json"
passed, failed = [], []
items = State([])
lazy = LazyList(items, lambda it: Text(it["t"]).fill_width().padding(12),
                key=lambda it: it["id"]).fill_width().weight(1)
page = VStack(Text("lazy"), lazy).fill()

app = App()
@app
def root():
    return page


def adapter_count():
    return app.host.run_sync(lambda: int(lazy.view.getAdapter().getItemCount()))


def check(name, fn):
    try:
        ok = fn()
        (passed if ok else failed).append(name if ok else {"name": name, "err": "false"})
    except Exception as e:
        failed.append({"name": name, "err": "%s: %s" % (type(e).__name__, str(e)[:100])})


def step_empty():
    check("lazy.empty", lambda: adapter_count() == 0)
    items.set([{"id": 1, "t": "one"}])


def step_one():
    check("lazy.one", lambda: adapter_count() == 1)
    items.set([{"id": i, "t": "t%d" % i} for i in range(500)])


def step_500():
    check("lazy.500", lambda: adapter_count() == 500)


def step_replace():
    for k in range(20):
        items.set([{"id": i, "t": "r%d" % i} for i in range(k + 1)])


def step_replace_check():
    check("lazy.replace_final", lambda: adapter_count() == 20)
    items.set([{"id": i, "t": "s%d" % i} for i in range(300)])


def step_scroll():
    check("lazy.300", lambda: adapter_count() == 300)
    lazy.scroll_to(200)


def step_remove():
    check("lazy.scroll_ok", lambda: app.host.run_sync(
        lambda: lazy.view.getLayoutManager().findViewByPosition(200) is not None))
    check("lazy.bounded", lambda: app.host.run_sync(lambda: 0 < len(lazy._controller._views) < 120))
    page.clear()
    check("lazy.removed", lambda: not page._children and not lazy._controller._views)


def step_batch():
    global batched
    data = State([])
    batched = LazyGrid(data, lambda i: Text(str(i)).padding(10), span_count=2,
                       key=lambda i: i, retain_inputs=True, initial_batch=2)
    page.add(batched)

    def edit_before_layout():
        count = batched._adapter.getItemCount
        data.set(list(range(100)))
        check("batch.first", lambda: count() == 2)
        data.set(list(range(80)))
        check("batch.shrink", lambda: count() == 80)
        data.set([])
        data.set(list(range(80)))
        data.set(list(range(100)))
        check("batch.append", lambda: count() == 100)
        data.set([])
        data.set(list(range(100)))
        batched.scroll_to(90)
        check("batch.jump_count", lambda: count() == 100)

    app.host.run_sync(edit_before_layout)


def step_batch_check():
    check("batch.jump", lambda: app.host.run_sync(
        lambda: batched.view.getLayoutManager().findViewByPosition(90) is not None))
    try:
        batched._controller.submit([1, 1])
    except ValueError:
        check("batch.duplicate_rejected", lambda: len(batched._controller._items) == 100)
    else:
        failed.append({"name": "batch.duplicate_rejected", "err": "accepted duplicate keys"})
    page.clear()
    check("batch.removed", lambda: not batched._controller._views and not batched._controller._drafts)


STEPS = [step_empty, step_one, step_500, step_replace, step_replace_check,
         step_scroll, step_remove, step_batch, step_batch_check]


async def exercise():
    try:
        for step in STEPS:
            await sleep(0.35)
            step()
    except Exception as exc:
        failed.append({"name": step.__name__, "err": repr(exc)})
    finally:
        app.stop()


app.on_create(lambda: app.launch(exercise()))
app.run()
with open(RESULT, "w", encoding="utf-8") as out:
    json.dump({"total": len(passed) + len(failed), "passed": passed, "failed": failed}, out)
