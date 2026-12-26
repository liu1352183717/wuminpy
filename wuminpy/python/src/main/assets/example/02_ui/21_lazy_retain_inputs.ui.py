"""21 LazyList 保留输入：retain_inputs + key + field_key。"""
from wumin.ui import App, Button, Card, Column, Input, LazyList, State, Text, toast

app = App(title="21 保留输入")

ROWS = State([
    {"id": 1, "title": "第一行", "text": "草稿 A"},
    {"id": 2, "title": "第二行", "text": "草稿 B"},
    {"id": 3, "title": "第三行", "text": "草稿 C"},
])


@app
def page():
    def add_row():
        rows = list(ROWS.get())
        new_id = max([r["id"] for r in rows] + [0]) + 1
        rows.append({"id": new_id, "title": "新行 %d" % new_id, "text": ""})
        ROWS.set(rows)

    def render(row):
        return Card(
            Column(
                Text(row["title"], text_size="@subtitle", text_color="@on_surface"),
                Input(row["text"], field_key="text", hint="输入会随行保留",
                      width="match_parent"),
                spacing="4dp",
            ),
            padding="12dp", radius="12dp", background="@surface_container",
            width="match_parent",
        )

    return Column(
        Text("retain_inputs + key", text_size="@title", text_color="@on_surface"),
        Text("滚动、增删行后，已输入的草稿不会丢。", text_color="@on_surface_variant"),
        Button("添加一行", on_click=add_row),
        LazyList(
            ROWS,
            render,
            key=lambda item: item["id"],
            retain_inputs=True,
            height="0dp", weight=1, width="match_parent",
        ),
        padding="@page_padding",
        spacing="10dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
