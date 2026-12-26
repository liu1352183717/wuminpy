"""15 条件渲染：Show 的 visible / mount 两种模式。"""
from wumin.ui import App, Button, Card, Column, Row, Show, State, Text

app = App(title="15 条件渲染")


@app
def page():
    expanded = State(False)
    mounted = State(True)

    return Column(
        Text("条件渲染", text_size="@title", text_color="@on_surface"),
        Button(
            lambda: "收起详情" if expanded.get() else "展开详情",
            on_click=lambda: expanded.set(not expanded.get()),
        ),
        Show(
            expanded,
            Card(
                Column(
                    Text("详情面板", text_size="@subtitle", text_color="@on_surface"),
                    Text("visible 模式保留子视图状态，只切换可见性。",
                         text_color="@on_surface_variant"),
                    spacing="4dp",
                ),
                padding="@card_padding", background="@surface_container", radius="@radius",
                width="match_parent",
            ),
            mode="visible",
            width="match_parent",
        ),
        Row(
            Button(
                lambda: "卸载内容" if mounted.get() else "挂载内容",
                on_click=lambda: mounted.set(not mounted.get()),
            ),
            spacing="8dp",
        ),
        Show(
            mounted,
            Card(
                Text("mount 模式会真正分离/附加视图，适合昂贵子树。",
                     text_color="@on_primary"),
                padding="@card_padding", background="@primary", radius="@radius",
                width="match_parent",
            ),
            mode="mount",
            width="match_parent",
        ),
        padding="@page_padding",
        spacing="12dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
