"""53 动画序列：sequence 多关键帧与恢复。"""
from wumin.ui import App, Button, Card, Column, Row, Text, sequence

app = App(title="53 动画序列")


@app
def page():
    box = Card(
        Text("动画目标", text_color="@on_primary", text_size="@subtitle"),
        padding="20dp", radius="@radius", background="@primary", width="140dp",
    )

    def play():
        sequence(
            box,
            {"alpha": 0.3, "translation_x": "-80dp", "duration": 200},
            {"alpha": 1.0, "translation_x": "0dp", "scale_x": 1.15, "scale_y": 1.15, "duration": 220},
            {"scale_x": 1.0, "scale_y": 1.0, "duration": 180},
        )

    def reset():
        box.animate(duration=100, alpha=1.0, translation_x="0dp", scale_x=1.0, scale_y=1.0)

    return Column(
        Text("动画序列", text_size="@title", text_color="@on_surface"),
        Row(box, width="match_parent", height="160dp", gravity="center_vertical"),
        Row(Button("播放序列", on_click=play), Button("复位", on_click=reset),
            spacing="8dp"),
        padding="@page_padding", spacing="16dp", width="match_parent",
        height="match_parent", background="@surface",
    )


app.run()
