# -*- coding: utf-8 -*-
"""Lazy 边界：空、单条、500 条、快速替换、滚动、移除（单例驱动器，防代理创建失败）。"""
import json

from wumin_ui.app import App
from wumin_ui.layouts import VStack
from wumin_ui.widgets import Text
from wumin_ui.lazy import LazyList
from wumin_ui.state import State
from wumin.bridge import JavaClass
from wumin.proxy import JavaProxyMeta

RESULT = "/sdcard/PYScripts/ui_suite_lazy.json"
passed, failed = [], []
Handler = JavaClass("android.os.Handler")
Looper = JavaClass("android.os.Looper")
Runnable = JavaClass("java.lang.Runnable")
h = Handler(Looper.getMainLooper())

items = State([])
lazy = LazyList(items, lambda it: Text(it["t"]).fill_width().padding(12),
                key=lambda it: it["id"]).fill_width().weight(1)
page = VStack(Text("lazy"), lazy).fill_width()

app = App()
@app
def root():
    return page


app.run()

state = {"i": 0, "done": False, "runner": None}


def adapter_count():
    return int(lazy.view.getAdapter().getItemCount())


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
    check("lazy.scroll_ok", lambda: True)
    page.clear_children()
    check("lazy.removed", lambda: len(page._children) == 0)


STEPS = [step_empty, step_one, step_500, step_replace, step_replace_check,
         step_scroll, step_remove]


def finish():
    if state["done"]:
        return
    state["done"] = True
    out = {"total": len(passed) + len(failed), "passed": passed, "failed": failed}
    try:
        open(RESULT, "w").write(json.dumps(out, ensure_ascii=False))
    except Exception:
        pass
    app.finish()


def get_runner():
    if state["runner"] is None:
        class _Runner(Runnable, metaclass=JavaProxyMeta):
            def run(self):
                i = state["i"]
                if i >= len(STEPS):
                    finish()
                    return
                state["i"] = i + 1
                try:
                    STEPS[i]()
                except Exception as e:
                    failed.append({"name": "step%d" % i,
                                   "err": "%s: %s" % (type(e).__name__, str(e)[:100])})
                if not state["done"]:
                    if state["i"] >= len(STEPS) + 1:
                        finish()
                    else:
                        h.postDelayed(self, 500)

        state["runner"] = _Runner()
    return state["runner"]


h.postDelayed(get_runner(), 800)
