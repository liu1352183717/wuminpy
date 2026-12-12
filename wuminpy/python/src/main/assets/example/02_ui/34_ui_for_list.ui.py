"""Declarative list rendering with For."""

from wumin.context import show_toast
from wumin_ui import App, Button, For, HStack, Input, State, Text, VStack


app = App()


@app
def page():
    items = State(["first", "second"])
    input_box = Input(hint="Add item").fill_width()

    def add_item(_view=None):
        value = input_box.text().strip()
        if not value:
            show_toast("Item is empty")
            return
        items.update(lambda values: values + [value])
        input_box.text("")

    return VStack(
        Text("For list").text_size(24),
        input_box,
        Button("Add", on_click=add_item).fill_width(),
        For(items, lambda item: Text(item).fill_width()),
    ).padding(24).fill()


app.run()
