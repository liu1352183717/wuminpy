"""Dynamically add and remove rows."""

from wumin_ui import App, Button, HStack, State, Text, VStack


app = App()


@app
def page():
    rows = State([1])
    container = VStack()

    def render(values):
        container.clear_children()
        for value in values:
            row = HStack(children=[
                Text("Row %s" % value).fill_width(),
                Button("Remove", on_click=lambda _view, idx=value: remove(idx)),
            ])
            container.add_child(row)

    def add(_view=None):
        rows.update(lambda values: values + [max(values) + 1])

    def remove(index):
        rows.update(lambda values: [value for value in values if value != index])

    rows.bind(render)

    return VStack(children=[
        Text("Dynamic Rows").text_size(24),
        Button("Add row", on_click=add).fill_width(),
        container,
    ]).padding(24).fill()


app.run()
