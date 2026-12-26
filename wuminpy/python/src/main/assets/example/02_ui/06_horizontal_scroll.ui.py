"""06 横向滚动：HorizontalScroll 卡片轮播。"""
from wumin.ui import App, Card, Column, HorizontalScroll, Row, Text

app = App(title="06 横向滚动")


@app
def page():
    cards = [
        Card(
            Column(
                Text("项目 %d" % (i + 1), text_size="@subtitle", text_color="@on_surface"),
                Text("滑动查看更多 →", text_size="@label", text_color="@on_surface_variant"),
                spacing="4dp",
            ),
            padding="18dp", radius="16dp", background="@surface_container",
            width="190dp", height="130dp",
        )
        for i in range(10)
    ]
    return Column(
        Text("HorizontalScroll", text_size="@title", text_color="@on_surface"),
        HorizontalScroll(
            Row(*cards, spacing="12dp", padding="4dp", width="wrap_content"),
            width="match_parent",
        ),
        Text("提示：横向滚动容器内使用固定宽度子项。", text_color="@on_surface_variant"),
        padding="@page_padding",
        spacing="12dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
