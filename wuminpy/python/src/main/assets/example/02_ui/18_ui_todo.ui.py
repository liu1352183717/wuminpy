"""Todo list with add, clear and dynamic rendering."""

from wumin.context import show_toast
from wumin_ui import App, Button, HStack, Input, State, Text, VStack


app = App()


@app
def page():
    items = State([])
    input_box = Input(hint="Add todo").fill_width()
    list_text = Text("No todos").fill_width()
    list_text.bind(items, lambda values: "\n".join(values) if values else "No todos")

    def add(_view=None):
        value = input_box.text().strip()
        if not value:
            show_toast("Todo is empty")
            return
        items.update(lambda values: values + [value])
        input_box.text("")

    def clear(_view=None):
        items.set([])

    return VStack(children=[
        Text("Todo").text_size(24),
        input_box,
        HStack(children=[
            Button("Add", on_click=add),
            Button("Clear", on_click=clear),
        ]),
        list_text,
    ]).padding(24).fill()


app.run()
