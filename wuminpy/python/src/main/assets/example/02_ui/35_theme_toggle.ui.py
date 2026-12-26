"""35 主题切换：App.set_theme + Theme(mode/primary)。"""
from wumin.ui import App, Button, Card, Column, State, Text, Theme, toast

app = App(title="35 主题切换")


@app
def page():
    dark = State(False)

    def apply_theme():
        app.set_theme(Theme(
            mode="dark" if dark.get() else "light",
            primary="#80CBC4" if dark.get() else "#6750A4",
        ))

    def toggle():
        dark.set(not dark.get())
        apply_theme()
        toast("已切换为%s主题" % ("暗色" if dark.get() else "亮色"))

    return Column(
        Text("主题切换", text_size="@title", text_color="@on_surface"),
        Card(
            Column(
                Text(lambda: "当前：%s" % ("暗色" if dark.get() else "亮色"),
                     text_size="@subtitle", text_color="@on_surface"),
                Text("使用 Theme(mode, primary) 动态更新颜色 token。", text_color="@on_surface_variant"),
                spacing="4dp",
            ),
            padding="@card_padding", background="@surface_container", radius="@radius",
            width="match_parent",
        ),
        Button(lambda: "切换到%s" % ("亮色" if dark.get() else "暗色"), on_click=toggle),
        Button("恢复系统主题", on_click=lambda: app.set_theme(Theme(mode="system"))),
        padding="@page_padding",
        spacing="12dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
