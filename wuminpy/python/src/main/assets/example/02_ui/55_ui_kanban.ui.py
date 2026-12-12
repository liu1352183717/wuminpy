# -*- coding: utf-8 -*-
"""任务看板：多标签筛选、汇总卡、可勾选任务列表、进度调节、底部导航、悬浮按钮。"""

from wumin_ui.app import App
from wumin_ui.layouts import VStack, HStack, Card, FrameLayout, Spacer, BottomNav
from wumin_ui.widgets import Text, Button, EditText, CheckBox, Progress, FloatingActionButton
from wumin_ui.lazy import LazyList
from wumin_ui.state import State
from wumin.context import show_toast

BG = "#F4F6F8"
INK = "#1B2430"
SUB = "#6B7A8C"
ACCENT = "#0B5D56"
RED = "#C0392B"
ORANGE = "#E67E22"

TASKS = [
    {"id": 1, "title": "桥接回归测试", "tag": "高优", "due": "今天", "done": State(False), "progress": State(80), "star": State(False)},
    {"id": 2, "title": "UI 批量构建优化", "tag": "高优", "due": "本周", "done": State(False), "progress": State(55), "star": State(True)},
    {"id": 3, "title": "布局 lint 接入 CI", "tag": "普通", "due": "本周", "done": State(False), "progress": State(20), "star": State(False)},
    {"id": 4, "title": "文档更新", "tag": "普通", "due": "今天", "done": State(True), "progress": State(100), "star": State(False)},
    {"id": 5, "title": "启动耗时对比", "tag": "高优", "due": "今天", "done": State(False), "progress": State(35), "star": State(False)},
    {"id": 6, "title": "示例插件整理", "tag": "普通", "due": "本周", "done": State(True), "progress": State(100), "star": State(True)},
]

nav = State("概览")
tab = State("all")
chip = State("all")
query = State("")
visible = State([])
counts = {"todo": State(0), "doing": State(0), "done": State(0)}


def recompute_counts():
    done = sum(1 for t in TASKS if t["done"].value)
    doing = sum(1 for t in TASKS if not t["done"].value and t["progress"].value > 0)
    counts["done"].set(done)
    counts["doing"].set(doing)
    counts["todo"].set(len(TASKS) - done - doing)


def refresh():
    q = (query.value or "").strip().lower()
    out = []
    for t in TASKS:
        if q and q not in t["title"].lower():
            continue
        if tab.value == "doing" and t["done"].value:
            continue
        if tab.value == "done" and not t["done"].value:
            continue
        if chip.value == "high" and t["tag"] != "高优":
            continue
        if chip.value == "today" and t["due"] != "今天":
            continue
        out.append(t)
    visible.set(out)


def chip_button(label, value):
    btn = Button(label).text_size(12).padding(12, 6, 12, 6).margin(0, 0, 8, 0)

    def paint(active):
        btn.background_color(ACCENT if active else "#E8EDF1")
        btn.text_color("#FFFFFF" if active else SUB)

    chip.subscribe(lambda v: paint(v == value), immediate=True)
    btn.on_click(lambda v: chip.set(value))
    return btn


def tab_button(label, value):
    btn = Button(label).text_size(13).size(0, 44).weight(1).gravity(17)

    def paint(active):
        btn.background_color("#FFFFFF" if active else "#00000000")
        btn.text_color(ACCENT if active else SUB)

    tab.subscribe(lambda v: paint(v == value), immediate=True)
    btn.on_click(lambda v: tab.set(value))
    return btn


def summary_card(label, state, color):
    value = Text().text_size(24).text_color(color)
    value.bind(state, fmt=str)
    card = Card(radius=12).weight(1).padding(12).margin(0, 0, 8, 0)
    card.add_child(value)
    card.add_child(Text(label).text_size(12).text_color(SUB))
    return card


def task_card(task):
    def toggle_done(checked):
        task["done"].set(bool(checked))
        if checked and task["progress"].value < 100:
            task["progress"].set(100)
        recompute_counts()
        refresh()

    box = CheckBox(checked=task["done"]).on_checked_change(toggle_done)

    star = Button("★" if task["star"].value else "☆").text_size(18) \
        .text_color(RED if task["star"].value else SUB) \
        .background_color("#00000000").size(40, 40).gravity(17)
    star.on_click(lambda v: (task["star"].set(not task["star"].value),
                             star.text("★" if task["star"].value else "☆"),
                             star.text_color(RED if task["star"].value else SUB)))

    title = Text(task["title"]).text_size(15).text_color(SUB if task["done"].value else INK)
    meta = HStack(
        Text(task["tag"]).text_size(11).text_color("#FFFFFF").background_color(
            ORANGE if task["tag"] == "高优" else "#9AA7B2").padding(8, 2, 8, 2).margin(0, 0, 8, 0),
        Text(task["due"]).text_size(11).text_color(SUB),
    )

    pct = Text().text_size(11).text_color(SUB)
    pct.bind(task["progress"], fmt=lambda v: "%d%%" % v)

    def bump(_v):
        task["progress"].set(min(100, task["progress"].value + 10))
        if task["progress"].value >= 100:
            task["done"].set(True)
        recompute_counts()

    bump_btn = Button("+10%").text_size(11).text_color(ACCENT).background_color("#E6F1EF") \
        .size(0, 36).padding(12, 0, 12, 0).gravity(17)
    bump_btn.on_click(bump)

    card = Card(radius=12, color="#FFFFFF" if not task["done"].value else "#EEF2F5")
    card.fill_width().margin(0, 0, 0, 10).padding(12)
    card.add_child(HStack(box, VStack(title, meta).weight(1), star).fill_width())
    progress_row = HStack(
        Progress(progress=task["progress"], horizontal=True).weight(1),
        pct.margin(8, 0, 8, 0),
        bump_btn,
    ).fill_width()
    card.add_child(progress_row.margin(0, 8, 0, 0))
    return card


def top_bar():
    back = Button("‹").text_size(24).text_color(ACCENT).background_color("#00000000").size(40, 40).gravity(17)
    back.on_click(lambda v: show_toast("返回"))
    plus = Button("＋").text_size(18).text_color(ACCENT).background_color("#E6F1EF").size(40, 40).gravity(17)
    plus.on_click(lambda v: show_toast("新建任务"))
    return HStack(back, Text("任务看板").text_size(20).text_color(INK).weight(1), plus) \
        .fill_width().padding(16, 12, 16, 8)


def tabs():
    bar = HStack(
        tab_button("全部", "all"),
        tab_button("进行中", "doing"),
        tab_button("已完成", "done"),
    ).fill_width().background_color("#E8EDF1")
    return bar.margin(16, 0, 16, 10)


def search_bar():
    edit = EditText(hint="搜索任务…").fill_width().padding(14, 8, 14, 8)
    edit.on_text_change(lambda t: query.set(t))
    return Card(radius=10).fill_width().margin(16, 0, 16, 10).padding(2).add_child(edit)


def chips():
    return HStack(
        chip_button("全部", "all"),
        chip_button("高优", "high"),
        chip_button("今天", "today"),
    ).fill_width().margin(16, 0, 16, 10)


def summary():
    return HStack(
        summary_card("待办", counts["todo"], INK),
        summary_card("进行中", counts["doing"], ORANGE),
        summary_card("已完成", counts["done"], ACCENT).margin(0, 0, 0, 0),
    ).fill_width().margin(16, 0, 16, 10)


def body():
    return VStack(
        top_bar(),
        tabs(),
        search_bar(),
        chips(),
        summary(),
        LazyList(visible, task_card, key=lambda t: t["id"]).fill_width().weight(1).margin(16, 0, 16, 12),
        BottomNav(["概览", "统计", "我的"], selected=nav,
                  on_select=lambda v: show_toast("切换到 " + str(v))).fill_width(),
    ).fill_width().background_color(BG)


def build_page():
    root = FrameLayout().fill().background_color(BG)
    root.add_child(body().fill())
    fab = FloatingActionButton("+", size=54).text_size(26).text_color("#FFFFFF")
    fab.layout_gravity(85).margin(0, 0, 20, 20)
    fab.on_click(lambda v: show_toast("新建任务"))
    root.add_child(fab)
    return root


for state in (tab, chip, query):
    state.subscribe(lambda _v: refresh(), immediate=False)
recompute_counts()
refresh()

app = App()


@app
def page():
    return build_page()


app.run()
