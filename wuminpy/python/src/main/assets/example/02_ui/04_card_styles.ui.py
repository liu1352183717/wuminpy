"""04 Card 卡片：圆角、描边、内边距与背景 token。"""
from wumin.ui import App, Card, Column, Row, Text

app = App(title="04 卡片样式")


@app
def page():
    return Column(
        Text("卡片样式", text_size="@headline", text_color="@on_surface"),
        Card(
            Column(
                Text("默认卡片", text_size="@subtitle", text_color="@on_surface"),
                Text("surface_container + outline_variant 描边", text_color="@on_surface_variant"),
                spacing="4dp",
            ),
            padding="@card_padding", radius="16dp", background="@surface_container",
            stroke_color="@outline_variant", stroke_width="1dp", width="match_parent",
        ),
        Card(
            Column(
                Text("主题色卡片", text_size="@subtitle", text_color="@on_primary"),
                Text("primary 背景 + on_primary 前景", text_color="@on_primary"),
                spacing="4dp",
            ),
            padding="@card_padding", radius="24dp", background="@primary", width="match_parent",
        ),
        Row(
            Card(Text("A"), padding="16dp", radius="12dp", background="@surface_variant",
                 width="0dp", weight=1),
            Card(Text("B"), padding="16dp", radius="12dp", background="@surface_variant",
                 width="0dp", weight=1),
            Card(Text("C"), padding="16dp", radius="12dp", background="@surface_variant",
                 width="0dp", weight=1),
            spacing="8dp", width="match_parent",
        ),
        padding="@page_padding",
        spacing="12dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
