"""16 动态列表：For 的增删与空状态。"""
from wumin.ui import App, Button, Card, Column, For, Row, State, Text

app = App(title="16 动态列表")


@app
def page():
    items = State(["第一项", "第二项", "第三项"])
    next_id = [4]

    def add():
        next_id[0] += 1
        items.set(items.get() + ["第%d项" % next_id[0]])

    def remove_last():
        data = items.get()
        if data:
            items.set(data[:-1])

    def remove_at(value):
        data = list(items.get())
        if value in data:
            data.remove(value)
            items.set(data)

    def make_row(value):
        def delete_item():
            remove_at(value)

        return Row(
            Text(value, text_color="@on_surface", width="0dp", weight=1),
            Button("删除", on_click=delete_item),
        )

    return Column(
        Text("For 动态列表", text_size="@title", text_color="@on_surface"),
        Row(
            Button("添加", on_click=add),
            Button("删除末项", on_click=remove_last),
            spacing="8dp",
        ),
        For(
            items,
            make_row,
            empty=Card(
                Text("列表为空，点击“添加”开始。", text_color="@on_surface_variant"),
                padding="@card_padding", background="@surface_container", radius="@radius",
                width="match_parent",
            ),
            spacing="8dp",
            width="match_parent",
        ),
        padding="@page_padding",
        spacing="12dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
