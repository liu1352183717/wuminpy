"""34 待办清单：列表增删 + wumin.util.files 持久化。"""
from wumin.ui import App, Button, Card, CheckBox, Column, For, Input, Row, State, Text
from wumin.util import files

app = App(title="34 待办清单")
STORE = files.path("wumin_ui_examples", "todo.json")


@app
def page():
    saved = files.read_json(STORE, default=[])
    todos = State(saved if isinstance(saved, list) else [])
    draft = State("")
    next_id = [max([t.get("id", 0) for t in todos.get()] + [0]) + 1]

    def save():
        files.write_json(STORE, todos.get())

    def add():
        text = draft.get().strip()
        if not text:
            return
        next_id[0] += 1
        todos.set(todos.get() + [{"id": next_id[0], "text": text, "done": False}])
        draft.set("")
        save()

    def remove(item_id):
        data = [dict(item) for item in todos.get() if item.get("id") != item_id]
        todos.set(data)
        save()

    def toggle(item_id, value):
        data = [dict(item) for item in todos.get()]
        for entry in data:
            if entry.get("id") == item_id:
                entry["done"] = bool(value)
        todos.set(data)
        save()

    def make_row(item):
        item_id = item["id"]

        def on_checked(checked):
            toggle(item_id, checked)

        def on_delete():
            remove(item_id)

        return Card(
            Row(
                CheckBox(checked=item["done"], on_checked_change=on_checked),
                Text(item["text"], text_color="@on_surface", width="0dp", weight=1),
                Button("删", on_click=on_delete),
                spacing="8dp", width="match_parent",
            ),
            padding="8dp", radius="12dp", background="@surface_container",
            width="match_parent",
        )

    return Column(
        Text("待办清单", text_size="@title", text_color="@on_surface"),
        Row(
            Input(lambda: draft.get(), hint="添加待办…",
                  on_text_change=lambda t: draft.set(t), width="0dp", weight=1),
            Button("添加", on_click=add),
            spacing="8dp", width="match_parent",
        ),
        For(
            todos,
            make_row,
            empty=Text("暂无待办", text_color="@on_surface_variant"),
            spacing="8dp", width="match_parent",
        ),
        padding="@page_padding",
        spacing="12dp",
        width="match_parent",
        height="match_parent",
        background="@surface",
    )


app.run()
