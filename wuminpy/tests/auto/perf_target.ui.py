# -*- coding: utf-8 -*-
"""性能靶子：1200+ 无障碍节点的长页面。"""
from wumin_ui.app import App
from wumin_ui.layouts import VStack, HStack, Card, Scroll
from wumin_ui.widgets import Text, Button

ROWS = 300


def row(i):
    card = Card(radius=6).fill_width().margin(0, 0, 0, 4).padding(6)
    card.add_child(HStack(
        Text("PERF_ITEM_%d" % i).text_size(13).weight(1),
        Text("desc_%d" % i).text_size(11).text_color("#6B7A8C"),
        Button("B%d" % i).text_size(11),
    ).fill_width())
    return card


inner = VStack(*[row(i) for i in range(ROWS)]).fill_width()
app = App()


@app
def page():
    return Scroll(inner).fill()


app.run()
