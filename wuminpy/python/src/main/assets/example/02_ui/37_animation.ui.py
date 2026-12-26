"""37 动画：Widget.animate 与 sequence 关键帧。"""
from wumin.ui import App, Button, Card, Column, Text, sequence

app = App(title="37 动画")


@app
def page():
    box = Card(
        Text("我是动画目标", text_color="@on_primary", text_size="@subtitle"),
        padding="24dp", radius="@radius", background="@primary", width="120dp",
    )

    def scale():
        sequence(
            box,
            {"scale_x": 1.25, "scale_y": 1.25, "duration": 180},
            {"scale_x": 1.0, "scale_y": 1.0, "duration": 220},
        )

    def slide():
        sequence(
            box,
            {"alpha": 0.2, "translation_x": "-60dp", "duration": 180},
            {"alpha": 1.0, "translation_x": "0dp", "duration": 220},
        )

    return Column(
        Text("动画", text_size="@title", text_color="@on_surface"),
        box,
        Button("缩放动画", on_click=scale),
        Button("关键帧 sequence", on_click=slide),
        padding="@page_padding",
        spacing="16dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
