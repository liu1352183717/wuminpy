"""04 悬浮窗时钟：FloatApp + app.interval 定时刷新 State。

普通 .py 直接运行；每秒钟更新一次时间，演示悬浮窗里也能用定时器/生命周期钩子。
"""
import time

import wumin.float as floaty
from wumin.ui import Button, Column, Row, State, Text

clock = State(time.strftime("%H:%M:%S"))
today = State(time.strftime("%Y-%m-%d"))

title = Row(
    Text("时钟 · 拖这里", text_size="@title", text_color="@on_surface"),
    padding="12dp",
    background="@surface_container",
    width="match_parent",
)

app = floaty.FloatApp(x=120, y=400, drag_handle=title)


def tick():
    clock.set(time.strftime("%H:%M:%S"))
    today.set(time.strftime("%Y-%m-%d"))


@app.on_create
def _start_timer():
    tick()
    app.interval(1.0, tick)


@app
def ui():
    return Column(
        title,
        Text(lambda: clock.get(), text_size="40sp", text_color="@on_surface"),
        Text(lambda: today.get(), text_color="@on_surface_variant"),
        Button("关闭悬浮窗", on_click=floaty.close_all, width="match_parent"),
        padding="16dp",
        spacing="8dp",
        background="@surface",
        width="240dp",
    )


app.run()
