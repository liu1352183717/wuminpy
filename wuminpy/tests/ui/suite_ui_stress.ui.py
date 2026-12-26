# -*- coding: utf-8 -*-
"""UI 压力套件：连续重渲染、内存/GC、并发点击+状态更新、Lazy 反复清空重建。"""
import json
import time

from wumin.ui.app import App
from wumin.ui.layouts import VStack, HStack, Card
from wumin.ui.widgets import Text, Button, Progress
from wumin.ui.lazy import LazyList
from wumin.ui.state import State
from wumin.bridge import JavaClass
from wumin.ui.scheduler import sleep

RESULT = "/sdcard/PYScripts/ui_suite_stress.json"
passed, failed, info = [], [], []
Runtime = JavaClass("java.lang.Runtime")
System = JavaClass("java.lang.System")


def check(name, fn):
    try:
        ok = fn()
        (passed if ok else failed).append(name if ok else {"name": name, "err": "false"})
    except Exception as e:
        failed.append({"name": name, "err": "%s: %s" % (type(e).__name__, str(e)[:100])})


def heap_mb():
    rt = Runtime.getRuntime()
    return (int(rt.totalMemory()) - int(rt.freeMemory())) / 1048576.0


def page(n, items=None):
    if items is None:
        items = [{"id": i, "t": "i%d" % i} for i in range(n)]
    lazy = LazyList(items, lambda it: Card(radius=6).fill_width().padding(8).add_child(
        Text(it["t"]).text_size(13)), key=lambda it: it["id"]).fill_width().weight(1)
    return VStack(Text("stress").text_size(16), lazy).fill_width()


root = VStack(page(20)).fill()
app = App(root)


def render(widget):
    root.clear()
    root.add(widget)


async def steps():
    st = {"heap0": heap_mb()}
    # 1) 连续 20 次重渲染
    t0 = time.perf_counter()
    for k in range(20):
        render(page(30))
    info.append({"render20_ms": round((time.perf_counter() - t0) * 1000, 1)})
    check("render.20_no_crash", lambda: len(root._children) == 1 and root._children[0]._mounted)

    # 2) 内存：再渲染 20 页后 GC 检查
    for k in range(20):
        render(page(60))
    System.gc()
    st["heap1"] = heap_mb()
    growth = st["heap1"] - st["heap0"]
    info.append({"heap0_mb": round(st["heap0"], 1), "heap1_mb": round(st["heap1"], 1),
                 "growth_mb": round(growth, 1)})
    check("memory.growth_under_120mb", lambda: growth < 120)

    # 3) 并发：100 按钮点击 + 同时 200 次状态更新
    hits = []
    churn = State(0)
    label = Text().bind(churn, fmt=lambda v: "c=%d" % v)
    buttons = []
    for i in range(100):
        b = Button("b%d" % i)
        b.on_click(lambda v, i=i: hits.append(i))
        buttons.append(b)
    rows = []
    for i in range(0, 100, 10):
        rows.append(HStack(*buttons[i:i + 10]).fill_width())
    combo = VStack(label, *rows).fill_width()
    render(combo)
    for i in range(200):
        churn.set(i)
    app.host.run_sync(lambda: [b.view.performClick() for b in buttons])
    await sleep(.35)
    check("concurrent.clicks100", lambda: sorted(hits) == list(range(100)))
    check("concurrent.churn", lambda: churn.value == 199)

    # 4) Lazy 反复清空/重建
    items = State([{"id": i, "t": "x%d" % i} for i in range(500)])
    lazy_page = page(0, items)
    render(lazy_page)
    for k in range(5):
        items.set([])
        items.set([{"id": i, "t": "y%d" % i} for i in range(500)])
    await sleep(.3)
    check("lazy.rebuild5", lambda: app.host.run_sync(
        lambda: lazy_page._children[1].view.getAdapter().getItemCount() == 500))


async def exercise():
    try:
        await steps()
    except Exception as exc:
        failed.append({"name": "stress", "err": repr(exc)})
    finally:
        app.stop()


app.on_create(lambda: app.launch(exercise()))
app.run()
with open(RESULT, "w", encoding="utf-8") as out:
    json.dump({"passed": passed, "failed": failed, "info": info}, out, ensure_ascii=False)
