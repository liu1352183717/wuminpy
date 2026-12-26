"""58 界面 + 悬浮窗：wumin.ui 页面里点按钮，在页面之上显示一个系统悬浮窗。

这是 .ui.py 界面页脚本。页面和悬浮窗共享同一个 State；悬浮窗也可以拖动标题行、
输入内容，点「关闭」只关闭悬浮窗，页面继续在。
"""
import wumin.float as floaty
from wumin.ui import App, Button, Column, Input, State, Text

message = State("页面与悬浮窗共享同一个 State")
holder = {}

app = App(title="58 界面 + 悬浮窗")


def _close_float():
    win = holder.pop("win", None)
    if win is not None:
        win.close()


def _open_float():
    if holder.get("win") is not None and holder["win"].exists:
        return
    title = Text("悬浮窗 · 拖这里", text_size="@title", text_color="@on_surface",
                 padding="12dp", background="@surface_container", width="match_parent")
    holder["win"] = floaty.show(
        lambda: Column(
            title,
            Text(lambda: message.get(), text_color="@on_surface"),
            Input(lambda: message.get(), hint="输入点什么…",
                  on_text_change=lambda t: message.set(t), width="220dp"),
            Button("关闭悬浮窗", on_click=_close_float),
            padding="14dp", spacing="8dp", background="@surface", width="260dp",
        ),
        x=120, y=500, drag_handle=title,
    )


@app
def page():
    return Column(
        Text("点下面的按钮，在页面之上显示一个系统悬浮窗。",
             text_color="@on_surface_variant"),
        Text(lambda: message.get(), text_color="@on_surface"),
        Button("显示悬浮窗", on_click=_open_float, width="match_parent"),
        Button("关闭悬浮窗", on_click=_close_float, width="match_parent"),
        padding="@page_padding",
        spacing="12dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
