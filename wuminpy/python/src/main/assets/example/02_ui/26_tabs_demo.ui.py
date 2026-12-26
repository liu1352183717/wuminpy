"""26 Tabs：Material 3 标签页切换内容。"""
from wumin.ui import App, Card, Column, State, Tabs, Text

app = App(title="26 Tabs")


@app
def page():
    tab = State(0)
    contents = [
        ("概览", "这是第一个标签页的内容。"),
        ("详情", "Tabs 的 on_change 会收到新的索引。"),
        ("设置", "当前索引同时保存在 State 中。"),
    ]

    return Column(
        Text("Material Tabs", text_size="@title", text_color="@on_surface"),
        Tabs([name for name, _ in contents], selected=tab, on_change=lambda i: tab.set(int(i))),
        Card(
            Column(
                Text(lambda: contents[tab.get()][0], text_size="@subtitle", text_color="@on_surface"),
                Text(lambda: contents[tab.get()][1], text_color="@on_surface_variant"),
                spacing="4dp",
            ),
            padding="@card_padding", background="@surface_container", radius="@radius",
            width="match_parent",
        ),
        padding="@page_padding",
        spacing="12dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
