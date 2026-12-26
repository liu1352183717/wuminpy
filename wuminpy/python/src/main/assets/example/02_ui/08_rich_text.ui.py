"""08 RichText：轻量 HTML 标记。"""
from wumin.ui import App, Card, Column, RichText, Text


app = App(title="08 富文本")


@app
def page():
    return Column(
        Text("RichText", text_size="@title", text_color="@on_surface"),
        Card(
            RichText(
                "普通文字，<b>加粗</b>，<i>斜体</i>，<u>下划线</u><br>"
                "颜色：<font color='#6750A4'>主题紫</font>，换行与 <big>大号</big>。",
                text_size="@body",
                text_color="@on_surface",
            ),
            padding="@card_padding", background="@surface_container", radius="@radius",
            width="match_parent",
        ),
        Card(
            RichText(
                "<h3>列表</h3><ul><li>第一项</li><li>第二项</li></ul>",
                text_size="15sp",
                text_color="@on_surface",
            ),
            padding="@card_padding", background="@surface_variant", radius="@radius",
            width="match_parent",
        ),
        padding="@page_padding",
        spacing="12dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
