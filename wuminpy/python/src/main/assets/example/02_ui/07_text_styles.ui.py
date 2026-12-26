"""07 文本样式：字号 token、颜色 token 与 max_lines。"""
from wumin.ui import App, Card, Column, Text

app = App(title="07 文本样式")


@app
def page():
    return Column(
        Text("headline 标题", text_size="@headline", text_color="@on_surface"),
        Text("title 次级标题", text_size="@title", text_color="@on_primary"),
        Text("subtitle 副标题", text_size="@subtitle", text_color="@secondary"),
        Text("body 正文内容", text_size="@body", text_color="@on_surface"),
        Text("label 标签说明", text_size="@label", text_color="@on_surface_variant"),
        Card(
            Text(
                "这是一段用于演示多行显示上限的长文本。" * 8,
                text_size="@body",
                text_color="@on_surface",
                max_lines=3,
            ),
            padding="@card_padding", background="@surface_container", radius="@radius",
            width="match_parent",
        ),
        Text("自定义字号：20sp / 13sp / 11sp", text_size="20sp", text_color="@primary"),
        padding="@page_padding",
        spacing="10dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
