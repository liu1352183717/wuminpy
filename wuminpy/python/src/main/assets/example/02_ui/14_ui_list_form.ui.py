"""Reusable list form with State and text binding."""

from wumin.context import show_toast
from wumin_ui import App, Button, HStack, Input, State, Text, VStack


app = App()


@app
def page():
    items = State([])
    input_box = Input(hint="Add an item").fill_width()
    list_text = Text("Items: []").fill_width()
    list_text.bind(items, lambda values: "Items: %s" % (values or []))

    def add_item(_view=None):
        value = input_box.text().strip()
        if not value:
            show_toast("Input is empty")
            return
        items.update(lambda values: values + [value])
        input_box.text("")

    def clear_items(_view=None):
        items.set([])
        show_toast("Cleared")

    return VStack(children=[
        Text("List Form").text_size(22),
        input_box,
        HStack(children=[
            Button("Add", on_click=add_item),
            Button("Clear", on_click=clear_items),
        ]),
        list_text,
    ]).padding(24).fill()


app.run()
