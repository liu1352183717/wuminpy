"""57 悬浮窗（普通 .py）：直接显示一个系统悬浮窗，没有界面页。

注意：这是普通 .py 脚本（不是 .ui.py）。在编辑器/脚本列表里直接运行本文件即可；
若提示悬浮窗权限，会在系统设置里打开开关，允许后回来再运行一次。

- 拖标题行「悬浮窗 · 拖这里」移动窗口
- 输入框可输入（State 实时同步显示）
- 点「关闭悬浮窗」结束脚本
"""
from wumin import floaty
from wumin.ui import Button, Column, Input, Row, State, Text

if not floaty.check_permission():
    floaty.request_permission()
    raise SystemExit("请先在系统设置里允许 WuminPy 显示悬浮窗，再运行一次")

message = State("")

title = Row(
    Text("悬浮窗 · 拖这里", text_size="@title", text_color="@on_surface"),
    padding="12dp",
    background="@surface_container",
    width="match_parent",
)


def ui():
    return Column(
        title,
        Text("普通 .py 直接运行：没有界面页，只有这个悬浮窗。",
             text_color="@on_surface"),
        Input(lambda: message.get(), hint="输入点什么…",
              on_text_change=lambda t: message.set(t), width="220dp"),
        Text(lambda: "你输入了：%s" % (message.get() or "（空）"),
             text_color="@on_surface_variant"),
        Button("关闭悬浮窗", on_click=floaty.close_all),
        padding="16dp",
        spacing="10dp",
        background="@surface",
        width="260dp",
    )


win = floaty.Window(ui, x=120, y=400, drag_handle=title)
win.show()
