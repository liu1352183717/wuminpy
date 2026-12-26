"""17 LazyColumn：只构建可见行的长列表。"""
from wumin.ui import App, Button, Card, Column, LazyList, Row, Text

app = App(title="17 LazyColumn")

ITEMS = ["条目 %03d" % i for i in range(1, 501)]


@app
def page():
    def render(item):
        return Card(
            Row(
                Text(item, text_size="@body", text_color="@on_surface", width="0dp", weight=1),
                Text("->", text_color="@primary"),
                spacing="8dp",
                gravity="center_vertical",
            ),
            padding="12dp", radius="12dp", background="@surface_container",
            width="match_parent",
        )

    return Column(
        Text("LazyColumn（500 项）", text_size="@title", text_color="@on_surface"),
        LazyList(ITEMS, render, height="0dp", weight=1, width="match_parent"),
        padding="@page_padding",
        spacing="10dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
