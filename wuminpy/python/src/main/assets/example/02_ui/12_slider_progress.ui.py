"""12 滑动与进度：Slider / SeekBar / 进度条。"""
from wumin.ui import App, Card, Column, ProgressBar, SeekBar, Slider, State, Text

app = App(title="12 进度与滑块")


@app
def page():
    level = State(40)
    volume = State(75)

    return Column(
        Text("滑动与进度", text_size="@title", text_color="@on_surface"),
        Text(lambda: "Slider：%d%%" % level.get(), text_color="@on_surface"),
        Slider(max=100, progress=level, on_change=lambda v: level.set(int(v)), width="match_parent"),
        ProgressBar(progress=level, horizontal=True, max=100, width="match_parent"),
        Text(lambda: "SeekBar：%d%%" % volume.get(), text_color="@on_surface"),
        SeekBar(max=100, progress=volume, on_change=lambda v: volume.set(int(v)), width="match_parent"),
        Card(
            Column(
                Text("音量", text_size="@subtitle", text_color="@on_surface"),
                ProgressBar(progress=volume, horizontal=True, max=100, width="match_parent"),
                spacing="6dp",
            ),
            padding="@card_padding", background="@surface_container", radius="@radius",
            width="match_parent",
        ),
        padding="@page_padding",
        spacing="12dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
