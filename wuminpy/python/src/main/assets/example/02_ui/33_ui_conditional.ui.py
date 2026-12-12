"""Declarative conditional UI with State."""

from wumin.context import show_toast
from wumin_ui import App, Button, If, State, Text, VStack


app = App()


@app
def page():
    visible = State(False)

    return VStack(
        Text("Conditional UI").text_size(24),
        Button(
            "Toggle",
            on_click=lambda _view: visible.toggle(),
        ).fill_width(),
        If(
            visible,
            Text("Visible when enabled"),
            Text("Visible when disabled"),
        ),
    ).padding(24).fill()


app.run()
