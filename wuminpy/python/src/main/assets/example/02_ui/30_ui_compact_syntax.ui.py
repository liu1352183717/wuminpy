"""Compact positional layout syntax."""

from wumin.context import show_toast
from wumin_ui import App, Button, HStack, Text, VStack


app = App()


@app
def page():
    def hello(_view=None):
        show_toast("Hello from compact syntax")

    return VStack(
        Text("Compact syntax").text_size(24),
        HStack(
            Button("Hello", on_click=hello),
            Button("World", on_click=lambda _view: show_toast("World")),
        ).fill_width(),
        Text("Use positional children instead of children=[...]."),
        Text("Existing children=[...] calls remain supported."),
    ).padding(24).fill()


app.run()
