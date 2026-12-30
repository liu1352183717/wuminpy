"""05 悬浮窗便签：多行输入 + 字符计数 + 清空。

普通 .py 直接运行；点输入框会弹输入法（悬浮窗默认 focusable=True），
拖动标题行移动窗口。
"""
from wumin import floaty
from wumin.ui import Button, Column, Input, Row, State, Text

note = State("")

title = Row(
    Text("便签 · 拖这里", text_size="@title", text_color="@on_surface"),
    padding="12dp",
    background="@surface_container",
    width="match_parent",
)


def ui():
    return Column(
        title,
        Input(lambda: note.get(), hint="写点什么…（支持多行）", input_type="multiline",
              on_text_change=lambda t: note.set(t), width="match_parent", height="110dp"),
        Text(lambda: "字数：%d" % len(note.get()), text_color="@on_surface_variant"),
        Row(
            Button("清空", on_click=lambda: note.set("")),
            Button("关闭悬浮窗", on_click=floaty.close_all),
            spacing="8dp",
        ),
        padding="14dp",
        spacing="8dp",
        background="@surface",
        width="280dp",
    )


win = floaty.Window(ui, x=120, y=400, drag_handle=title)
win.show()
