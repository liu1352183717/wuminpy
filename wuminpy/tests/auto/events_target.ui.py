# -*- coding: utf-8 -*-
"""事件测试靶子：EVENTS_CLICK 按钮（点击更新计数文本）+ 可滚动长列表。"""
from wumin.ui.app import App
from wumin.ui.layouts import Scroll, VStack
from wumin.ui.state import State
from wumin.ui.widgets import Button, Text

app = App()
clicks = State(0)


@app
def page():
    def on_click(v=None):
        clicks.set(clicks.get() + 1)

    rows = [
        Text("EVENT_ROW_%03d 可滚动事件列表内容" % i).text_size(13).padding(6)
        for i in range(60)
    ]
    return VStack(
        Button("EVENTS_CLICK").on_click(on_click),
        Text(lambda: "CLICK_COUNT=%d" % clicks.get()).text_size(14),
        Scroll(VStack(*rows).fill_width()).fill_width().weight(1),
    ).fill_width().fill().padding(16)


app.run()
