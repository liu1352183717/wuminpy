"""09 按钮：点击、长按与禁用状态。"""
from wumin.ui import App, Button, Column, FloatingActionButton, Row, State, Text, toast

app = App(title="09 按钮")


@app
def page():
    clicks = State(0)
    enabled = State(False)

    def hit():
        clicks.set(clicks.get() + 1)
        toast("点击了 %d 次" % clicks.get())

    return Column(
        Text("按钮交互", text_size="@title", text_color="@on_surface"),
        Button("普通按钮", on_click=hit),
        Button("长按触发", on_click=hit, on_long_click=lambda: toast("长按事件")),
        Button(
            "禁用按钮",
            enabled=enabled,
            on_click=lambda: toast("不会触发"),
            width="match_parent",
        ),
        Button(
            lambda: "已点击 %d 次" % clicks.get(),
            on_click=hit,
            width="match_parent",
        ),
        Text(lambda: "状态：%s" % ("启用" if enabled.get() else "禁用"),
             text_color="@on_surface_variant"),
        Column(
            FloatingActionButton("+", on_click=lambda: clicks.set(clicks.get() + 1)),
            padding="8dp",
        ),
        Button("切换禁用状态", on_click=lambda: enabled.set(not enabled.get())),
        padding="@page_padding",
        spacing="12dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
