"""06 多个悬浮窗：在 .ui.py 页面里同时打开两个系统悬浮窗。

页面按钮「打开两个悬浮窗」→ 同时 show 两个独立 window；每个都可以拖标题行、
各自用「关闭这个」关闭；「全部关闭」调用 floaty.close_all()。
"""
import wumin.float as floaty
from wumin.ui import App, Button, Column, Text

app = App(title="06 多个悬浮窗")
_windows = []


def _close(win):
    if win is not None:
        try:
            win.close()
        except Exception:
            pass


def _open_two():
    for index, (x, y) in enumerate(((50, 320), (320, 720)), 1):
        title = Text("窗口 %d · 拖这里" % index, text_size="@title",
                     text_color="@on_surface", padding="12dp",
                     background="@surface_container", width="match_parent")
        holder = {}

        def build(index=index, title=title, holder=holder):
            return Column(
                title,
                Text("我是独立悬浮窗 %d" % index, text_color="@on_surface"),
                Button("关闭这个", on_click=lambda: _close(holder.get("win")),
                       width="match_parent"),
                padding="14dp", spacing="8dp", background="@surface", width="230dp",
            )

        win = floaty.show(build, x=x, y=y, drag_handle=title, focusable=True)
        holder["win"] = win
        _windows.append(win)


def _close_all():
    floaty.close_all()
    del _windows[:]


@app
def page():
    return Column(
        Text("从页面同时打开两个独立悬浮窗。", text_color="@on_surface_variant"),
        Text("每个悬浮窗都有自己的标题行、可拖动、可分别关闭。",
             text_color="@on_surface_variant"),
        Button("打开两个悬浮窗", on_click=_open_two, width="match_parent"),
        Button("全部关闭", on_click=_close_all, width="match_parent"),
        padding="@page_padding",
        spacing="12dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
