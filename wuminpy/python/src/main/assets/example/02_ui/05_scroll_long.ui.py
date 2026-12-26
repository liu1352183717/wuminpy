"""05 纵向滚动：Scroll + Column（大量子项）。"""
from wumin.ui import App, Card, Column, Scroll, Text

app = App(title="05 纵向滚动")


@app
def page():
    rows = [
        Card(
            Text("第 %02d 条" % i, text_size="@subtitle", text_color="@on_surface"),
            padding="14dp", radius="12dp", background="@surface_container", width="match_parent",
        )
        for i in range(1, 41)
    ]
    return Column(
        Text("Scroll + Column", text_size="@title", text_color="@on_surface"),
        Scroll(
            Column(*rows, spacing="8dp", width="match_parent"),
            height="0dp", weight=1, width="match_parent",
        ),
        padding="@page_padding",
        spacing="10dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
