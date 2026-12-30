"""07 悬浮窗待办：Input + For 动态列表在悬浮窗里工作。

普通 .py 直接运行；输入内容点「添加」动态加一行，每行可单独「删除」；标题行可拖动。
"""
from wumin import floaty
from wumin.ui import Button, Column, For, Input, Row, State, Text

items = State(["先点输入框试试", "拖标题可以移动窗口"])
draft = State("")
next_id = [3]

title = Row(
    Text("待办 · 拖这里", text_size="@title", text_color="@on_surface"),
    padding="12dp",
    background="@surface_container",
    width="match_parent",
)


def add():
    text = draft.get().strip()
    if not text:
        return
    items.set(items.get() + ["%d. %s" % (next_id[0], text)])
    next_id[0] += 1
    draft.set("")


def make_row(value):
    def delete(v=value):
        items.set([x for x in items.get() if x != v])

    return Row(
        Text(value, weight=1, text_color="@on_surface"),
        Button("删除", on_click=delete),
        spacing="6dp",
    )


def ui():
    return Column(
        title,
        Row(
            Input(lambda: draft.get(), hint="新的待办…", on_text_change=lambda t: draft.set(t),
                  width="0dp", weight=1),
            Button("添加", on_click=add),
            spacing="6dp",
        ),
        For(items, make_row, spacing="4dp"),
        Button("关闭悬浮窗", on_click=floaty.close_all, width="match_parent"),
        padding="14dp",
        spacing="8dp",
        background="@surface",
        width="300dp",
    )


win = floaty.Window(ui, x=100, y=400, drag_handle=title)
win.show()
