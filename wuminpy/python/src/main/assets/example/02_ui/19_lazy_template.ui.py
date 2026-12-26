"""19 Lazy 行模板：template + bind 复用。"""
from wumin.ui import App, Card, Column, LazyGrid, State, Text

app = App(title="19 Lazy 模板")

ITEMS = [{"title": "模板 %02d" % i, "sub": "可复用行"} for i in range(1, 41)]


class RowTemplate:
    """LazyGrid 行模板：create 只建一次，bind 复用更新内容。"""

    def create(self):
        self.title = Text("", text_size="@subtitle", text_color="@on_surface")
        self.sub = Text("", text_size="@label", text_color="@on_surface_variant")
        return Card(
            Column(self.title, self.sub, spacing="2dp"),
            padding="12dp", margin="4dp", radius="12dp",
            background="@surface_container",
            width="match_parent",
        )

    def bind(self, item):
        self.title.text = item["title"]
        self.sub.text = item["sub"]


@app
def page():
    return Column(
        Text("Lazy 模板与绑定", text_size="@title", text_color="@on_surface"),
        LazyGrid(
            ITEMS,
            template=RowTemplate,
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
