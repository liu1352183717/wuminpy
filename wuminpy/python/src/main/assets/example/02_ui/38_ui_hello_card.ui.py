"""Smallest useful polished UI: a card, a title and one action."""

from wumin.context import show_toast
from wumin_ui import App, Button, Card, Spacer, Text, VStack


app = App()


@app
def page():
    return VStack(
        Card(children=[
            Text("Welcome to WuminPy").text_size(24).text_color("#17324D"),
            Spacer(height=8),
            Text("Write Android UI with ordinary Python functions."),
            Spacer(height=16),
            Button("Try an action", on_click=lambda _view: show_toast("It works")),
        ]).padding(24).fill_width(),
    ).padding(20).fill()


app.run()
print("UI_EXAMPLE_38_OK", flush=True)
