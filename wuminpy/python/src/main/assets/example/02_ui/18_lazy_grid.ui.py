"""18 LazyGrid：两列网格与模板。"""
from wumin.ui import App, Card, Column, LazyGrid, Text

app = App(title="18 LazyGrid")

ITEMS = [{"title": "格子 %02d" % i, "sub": "第 %d 行" % ((i - 1) // 2 + 1)} for i in range(1, 61)]


@app
def page():
    return Column(
        Text("LazyGrid（2 列）", text_size="@title", text_color="@on_surface"),
        LazyGrid(
            ITEMS,
            lambda item: Card(
                Column(
                    Text(item["title"], text_size="@subtitle", text_color="@on_surface"),
                    Text(item["sub"], text_size="@label", text_color="@on_surface_variant"),
                    spacing="2dp",
                ),
                padding="12dp", margin="4dp", radius="12dp", background="@surface_container",
                width="match_parent",
            ),
            span_count=2,
            height="0dp", weight=1, width="match_parent",
        ),
        padding="@page_padding",
        spacing="10dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
