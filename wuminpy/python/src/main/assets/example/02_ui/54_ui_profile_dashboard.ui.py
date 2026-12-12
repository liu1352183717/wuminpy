# -*- coding: utf-8 -*-
"""个人主页 + 数据看板：wumin_ui 综合示例。"""
import json

from wumin_ui.app import App
from wumin_ui.layouts import VStack, HStack, Card, FrameLayout, Scroll, Divider
from wumin_ui.widgets import Text, Button, EditText, Switch, Progress, Slider
from wumin_ui.state import State
from wumin.context import show_toast

BG = "#F2F5F7"
INK = "#1B2430"
SUB = "#6B7A8C"
ACCENT = "#0B5D56"
CARD = "#FFFFFF"

follow = State(False)
progress = State(62)
dark = State(False)
query = State("")
search_total = State(0)

POSTS = [
    {"title": "桥接优化完成：空调用 19µs → 5.3µs 🚀", "meta": "2 分钟前 · 性能", "likes": State(128)},
    {"title": "新增 SIFT/ORB 特征匹配，旋转伸缩都能找图", "meta": "1 小时前 · CV", "likes": State(96)},
    {"title": "UI 长列表自动虚拟化，200 项只建 15 个 View", "meta": "3 小时前 · UI", "likes": State(210)},
    {"title": "报错信息终于能看了：类名 + 消息 + 前 6 行栈", "meta": "昨天 · 体验", "likes": State(64)},
    {"title": "进程池加了失效槽位自动回收", "meta": "昨天 · 稳定性", "likes": State(41)},
]


def stat_col(num, label):
    return VStack(
        Text(num).text_size(18).text_color("#FFFFFF"),
        Text(label).text_size(11).text_color("#B9D8D3"),
    ).weight(1)


def header_card():
    avatar = Card(color="#22FFFFFF", radius=28).size(56, 56)
    avatar.add_child(
        Text("W").size(56, 56).gravity(17).text_size(24).text_color("#FFFFFF")
    )
    follow_btn = Button().text_size(12).text_color("#FFFFFF") \
        .background_color("#1E7A70").padding(14, 6, 14, 6)
    follow_btn.bind(follow, fmt=lambda v: "已关注" if v else "+ 关注")
    follow_btn.on_click(lambda v: follow.set(not follow.value))

    name_block = VStack(
        Text("Wumin").text_size(20).text_color("#FFFFFF"),
        Text("Python · Android · 自动化").text_size(12).text_color("#B9D8D3"),
    ).weight(1)

    card = Card(color=ACCENT, radius=18).fill_width().padding(18)
    card.add_child(HStack(avatar, name_block, follow_btn).fill_width().margin(0, 0, 0, 12))
    card.add_child(Divider().background_color("#2A7A70"))
    card.add_child(
        HStack(
            stat_col("128", "动态"),
            stat_col("1.2k", "关注"),
            stat_col("8.6k", "获赞"),
        ).fill_width().padding(0, 12, 0, 0)
    )
    return card


def post_card(post):
    like_btn = Button().text_size(12).text_color("#C0392B").padding(8, 4, 8, 4)
    like_btn.bind(post["likes"], fmt=lambda v: "♥ %d" % v)
    like_btn.on_click(lambda v: post["likes"].set(post["likes"].value + 1))

    comment_btn = Button("评论").text_size(12).text_color(SUB).padding(8, 4, 8, 4)
    comment_btn.on_click(lambda v: show_toast("评论功能演示"))

    card = Card(radius=14).fill_width().margin(0, 0, 0, 10).padding(14)
    card.add_child(Text(post["title"]).text_size(14).text_color(INK))
    card.add_child(
        HStack(
            Text(post["meta"]).text_size(11).text_color(SUB).weight(1),
            like_btn,
            comment_btn,
        ).fill_width().padding(0, 8, 0, 0)
    )
    return card


def search_card():
    card = Card(radius=14).fill_width().margin(0, 0, 0, 12).padding(4)
    edit = EditText(hint="搜索动态…").fill_width().padding(12, 8, 12, 8)
    edit.on_text_change(lambda t: query.set(t))
    card.add_child(edit)
    return card


def posts_section():
    box = VStack().fill_width()
    title = Text("最新动态").text_size(13).text_color(SUB).margin(2, 0, 0, 8)

    def render(q):
        box.clear_children()
        for p in POSTS:
            if q and q.lower() not in p["title"].lower():
                continue
            box.add_child(post_card(p))

    query.subscribe(render, immediate=True)
    return VStack(title, box).fill_width().margin(0, 0, 0, 12)


def progress_card():
    bar = Progress(progress=progress, horizontal=True).fill_width()
    pct = Text().text_size(12).text_color(SUB)
    pct.bind(progress, fmt=lambda v: "已完成 %d%%" % v)
    slider = Slider(max=100, progress=progress,
                    on_seek_change=lambda v: progress.set(v)).fill_width()
    card = Card(radius=14).fill_width().margin(0, 0, 0, 12).padding(14)
    card.add_child(Text("本周目标").text_size(14).text_color(INK))
    card.add_child(bar.margin(0, 10, 0, 6))
    card.add_child(HStack(pct.weight(1), Text("拖动调节").text_size(11).text_color(SUB)).fill_width())
    card.add_child(slider)
    return card


def settings_card():
    sw = Switch("深色模式", on_checked_change=lambda v: dark.set(v))
    label = Text().text_size(12).text_color(SUB)
    label.bind(dark, fmt=lambda v: "当前：开" if v else "当前：关（演示用）")
    card = Card(radius=14).fill_width().margin(0, 0, 0, 12).padding(14)
    card.add_child(sw)
    card.add_child(label)
    return card


def bottom_bar():
    write = Button("写动态").weight(1).text_size(14).text_color("#FFFFFF") \
        .background_color(ACCENT).padding(0, 12, 0, 12)
    write.on_click(lambda v: show_toast("写动态演示"))
    refresh = Button("刷新").weight(1).text_size(14).text_color(ACCENT) \
        .background_color("#E6F1EF").padding(0, 12, 12, 12)
    refresh.on_click(lambda v: progress.set(min(100, progress.value + 10)))
    return HStack(write, refresh.margin(10, 0, 0, 0)).fill_width().margin(0, 4, 0, 0)


def build_page():
    # 底部操作栏固定在屏幕底部，不随内容滚动（避免上滑惯性吞掉第一次点击）
    content = VStack(
        header_card().margin(16, 16, 16, 12),
        search_card(),
        posts_section(),
        progress_card(),
        settings_card(),
    ).fill_width().background_color(BG).padding(0, 0, 0, 12)
    scroll = Scroll(content).fill_width().weight(1)
    bar = bottom_bar().fill_width().background_color("#FFFFFF").padding(12, 10, 12, 10)
    return VStack(scroll, bar).fill().background_color(BG)


app = App()


@app
def page():
    return build_page()


app.run()
