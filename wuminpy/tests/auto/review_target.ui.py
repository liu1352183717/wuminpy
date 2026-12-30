# -*- coding: utf-8 -*-
"""审查问题回归靶子：节点失效安全、真实坐标点击、持续刷新下等待。"""
from wumin.ui.app import App
from wumin.ui.dynamic import Show
from wumin.ui.layouts import Stack, VStack
from wumin.ui.state import State
from wumin.ui.widgets import Button, Text

MARK_OLD = "/sdcard/PYScripts/review_old.txt"
MARK_NEW = "/sdcard/PYScripts/review_new.txt"
MARK_METRIC = "/sdcard/PYScripts/review_metric.txt"

app = App()
swapped = State(False)
tick = State("TICK_000")
ready = State(False)
ticks = {"n": 0}


def append_mark(path, line):
    with open(path, "a", encoding="utf-8") as f:
        f.write(line + "\n")


def on_tick():
    ticks["n"] += 1
    tick.set("TICK_%03d" % ticks["n"])
    # 约 6 * 40ms = 240ms 后出现 READY_WM，并一直保留
    if ticks["n"] == 6:
        ready.set(True)


@app.on_create
def start_timers():
    # 每 40ms 刷新一次文本，持续制造无障碍内容变化事件
    app.interval(0.04, on_tick)


@app
def page():
    def on_old(v=None):
        append_mark(MARK_OLD, "old")

    def on_new(v=None):
        append_mark(MARK_NEW, "new")

    def on_metric(v=None):
        append_mark(MARK_METRIC, "metric")

    def on_swap(v=None):
        swapped.set(True)

    # 同一 Stack 位置：SAFE_OLD 被移除后原地显示 SAFE_NEW
    swap_slot = Stack(
        Show(lambda: not swapped.get(),
             Button("SAFE_OLD").on_click(on_old).fill_width(), mode="mount"),
        Show(swapped,
             Button("SAFE_NEW").on_click(on_new).fill_width(), mode="mount"),
    ).fill_width()
    return VStack(
        swap_slot,
        Button("SWAP_NOW").on_click(on_swap),
        Button("METRIC_BTN").on_click(on_metric),
        Text(lambda: tick.get()).text_size(13),
        Show(ready, Text("READY_WM").text_size(15), mode="mount"),
    ).fill_width().padding(16)


app.run()
