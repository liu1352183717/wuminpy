"""Reactive state, derived values and dynamic children."""

from wumin_ui import App, Button, HStack, Input, State, Text, VStack, derived


app = App()


@app
def page():
    count = State(0)
    double = derived(count, lambda value: value * 2)
    items = State(["first"])

    count_text = Text(count, fmt=lambda value: "count=%s" % value)
    double_text = Text(double, fmt=lambda value: "double=%s" % value)
    input_box = Input(hint="Add item").fill_width()
    list_view = VStack()
    list_view.bind_children(items, lambda item: Text(item).fill_width())

    def add_item(_view=None):
        value = input_box.text().strip()
        if value:
            items.update(lambda values: values + [value])
            input_box.text("")

    def inc(_view=None):
        count.update(lambda value: value + 1)

    return VStack(children=[
        Text("Reactive UI").text_size(24),
        count_text,
        double_text,
        HStack(children=[Button("+1", on_click=inc)]),
        input_box,
        Button("Add", on_click=add_item).fill_width(),
        list_view,
    ]).padding(24).fill()


app.run()
