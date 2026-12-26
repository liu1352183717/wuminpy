"""54 撤销删除：For 动态列表 + Snackbar 撤销动作。"""
from wumin.ui import App, Button, Card, Column, For, Row, State, Text, snackbar

app = App(title="54 撤销删除")


@app
def page():
    items = State(["笔记 A", "笔记 B", "笔记 C", "笔记 D"])
    last = State("")

    def remove(item):
        data = list(items.get())
        if item in data:
            data.remove(item)
            items.set(data)
            last.set(item)
            snackbar("已删除：%s" % item, duration="long", action_text="撤销", on_action=undo)

    def undo():
        item = last.get()
        if item and item not in items.get():
            items.set(list(items.get()) + [item])

    def make_row(item):
        def delete_item():
            remove(item)

        return Card(
            Row(
                Text(item, text_color="@on_surface", width="0dp", weight=1),
                Button("删除", on_click=delete_item),
                spacing="8dp", width="match_parent",
            ),
            padding="8dp", radius="12dp", background="@surface_container",
            width="match_parent",
        )

    return Column(
        Text("撤销删除", text_size="@title", text_color="@on_surface"),
        For(
            items,
            make_row,
            empty=Text("列表已清空", text_color="@on_surface_variant"),
            spacing="8dp", width="match_parent",
        ),
        padding="@page_padding", spacing="12dp", width="match_parent",
        height="match_parent", background="@surface",
    )


app.run()
