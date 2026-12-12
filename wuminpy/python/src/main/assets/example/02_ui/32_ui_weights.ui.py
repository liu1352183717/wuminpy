"""LinearLayout weight and flexible row sizing."""

from wumin.context import show_toast
from wumin_ui import App, Button, HStack, Text, VStack


app = App()


@app
def page():
    return VStack(
        Text("Weighted rows").text_size(24),
        HStack(
            Button("Left", on_click=lambda _view: show_toast("Left")).weight(1),
            Button("Right", on_click=lambda _view: show_toast("Right")).weight(2),
        ).fill_width(),
        HStack(
            Button("A", on_click=lambda _view: show_toast("A")).weight(1),
            Button("B", on_click=lambda _view: show_toast("B")).weight(1),
            Button("C", on_click=lambda _view: show_toast("C")).weight(1),
        ).fill_width(),
    ).padding(24).fill()


app.run()
