"""40 NativeView：直接嵌入任意 Android 原生 View。"""
from wumin.ui import App, Card, Column, NativeView, Text

app = App(title="40 NativeView")


@app
def page():
    calendar = NativeView(
        "android.widget.CalendarView",
        width="match_parent",
        height="260dp",
    )
    return Column(
        Text("NativeView", text_size="@title", text_color="@on_surface"),
        Text("任何没有 Python 包装的原生 View 都可用 NativeView 嵌入。",
             text_color="@on_surface_variant"),
        Card(
            calendar,
            padding="8dp", radius="@radius", background="@surface_container",
            width="match_parent",
        ),
        padding="@page_padding",
        spacing="12dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
