"""14 选择器：Spinner / Dropdown / RatingBar / NumberPicker。"""
from wumin.ui import (
    App, Card, Column, Dropdown, NumberPicker, RatingBar, Spinner, State, Text,
)

app = App(title="14 选择器")


@app
def page():
    fruit = State(0)
    score = State(3.5)
    count = State(2)

    return Column(
        Text("选择器", text_size="@title", text_color="@on_surface"),
        Text("Spinner 下拉菜单", text_size="@subtitle", text_color="@on_surface"),
        Spinner(["苹果", "香蕉", "橙子"], selected_index=fruit,
                on_change=lambda i: fruit.set(int(i)), width="match_parent"),
        Text("Dropdown（同 Spinner）", text_size="@subtitle", text_color="@on_surface"),
        Dropdown(["北京", "上海", "广州"], selected_index=State(1), width="match_parent"),
        Text("评分", text_size="@subtitle", text_color="@on_surface"),
        RatingBar(rating=score, num_stars=5, step_size=0.5,
                  on_change=lambda v: score.set(float(v))),
        Text(lambda: "评分：%.1f" % score.get(), text_color="@on_surface_variant"),
        Text("数量", text_size="@subtitle", text_color="@on_surface"),
        NumberPicker(value=count, min_value=1, max_value=10,
                     on_change=lambda v: count.set(int(v)), height="150dp"),
        Card(
            Text(lambda: "当前：%d 份，评分 %.1f" % (count.get(), score.get()),
                 text_color="@on_surface_variant"),
            padding="@card_padding", background="@surface_container", radius="@radius",
            width="match_parent",
        ),
        padding="@page_padding",
        spacing="8dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
