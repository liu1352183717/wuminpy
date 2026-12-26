"""03 RelativeLayout：相对定位规则。"""
from wumin.ui import App, Button, Card, Column, RelativeLayout, Text

app = App(title="03 相对布局")


@app
def page():
    return Column(
        Text("RelativeLayout 定位", text_size="@title", text_color="@on_surface"),
        RelativeLayout(
            Text("左上角", key="tag"),
            Button("右下角", align_parent_right=True, align_parent_bottom=True),
            Text("位于按钮下方", below="tag", margin="0dp 12dp 0dp 0dp"),
            Text("居中文字", center_in_parent=True, text_color="@primary"),
            width="match_parent",
            height="220dp",
            padding="12dp",
            background="@surface_container",
        ),
        Card(
            Text("RelativeLayout 适合覆盖层与角标；复杂流式布局优先 Row/Column。"),
            padding="@card_padding", background="@surface_variant", radius="@radius",
        ),
        padding="@page_padding",
        spacing="12dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
