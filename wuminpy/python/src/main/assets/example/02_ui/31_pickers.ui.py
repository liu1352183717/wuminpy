"""31 日期与时间选择器。"""
from wumin.ui import App, Button, Column, State, Text, date_picker, time_picker

app = App(title="31 日期时间")


@app
def page():
    date_text = State("未选择日期")
    time_text = State("未选择时间")

    return Column(
        Text("日期时间选择", text_size="@title", text_color="@on_surface"),
        Text(date_text, text_size="@subtitle", text_color="@on_surface"),
        Text(time_text, text_size="@subtitle", text_color="@on_surface"),
        Button(
            "选择日期",
            on_click=lambda: date_picker(
                title="选择日期", year=2026, month=12, day=22,
                on_pick=lambda values: date_text.set("%04d-%02d-%02d" % values),
            ),
        ),
        Button(
            "选择时间",
            on_click=lambda: time_picker(
                hour=9, minute=30,
                on_pick=lambda values: time_text.set("%02d:%02d" % values),
            ),
        ),
        Button(
            "显示当前时间",
            on_click=lambda: time_picker(
                on_pick=lambda values: time_text.set("现在：%02d:%02d" % values),
            ),
        ),
        padding="@page_padding",
        spacing="12dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
