"""02 线性布局：Row / Column、weight 与 spacing。"""
from wumin.ui import App, Button, Card, Column, Row, Spacer, Text, State

app = App(title="02 布局练习")


@app
def page():
    side = State("左侧 1/3")
    active = State(0)

    def choose(index):
        active.set(index)
        side.set("已选择：%s" % ("左", "中", "右")[index])

    return Column(
        Text("Row + weight", text_size="@title", text_color="@on_surface"),
        Row(
            Card(Text("1", text_size="@headline"), padding="12dp", radius="12dp",
                 background="@primary", width="0dp", weight=1),
            Card(Text("2", text_size="@headline"), padding="12dp", radius="12dp",
                 background="@secondary_container", width="0dp", weight=2),
            spacing="8dp", width="match_parent",
        ),
        Text(side, text_color="@on_surface_variant"),
        Row(
            Button("左", on_click=lambda: choose(0)),
            Button("中", on_click=lambda: choose(1)),
            Button("右", on_click=lambda: choose(2)),
            spacing="8dp", width="match_parent",
        ),
        Spacer(weight=1),
        Text(lambda: "active = %d" % active.get(), text_color="@primary"),
        padding="@page_padding",
        spacing="14dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
