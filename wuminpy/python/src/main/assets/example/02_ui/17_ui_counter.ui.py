"""Minimal State counter."""

from wumin_ui import App, Button, HStack, State, Text, VStack


app = App()


@app
def page():
    count = State(0)
    label = Text("0").fill_width()

    def update(delta):
        count.update(lambda value: value + delta)
        label.text(str(count.value))

    return VStack(children=[
        Text("Counter").text_size(24),
        label.text_size(28),
        HStack(children=[
            Button("-1", on_click=lambda _view: update(-1)),
            Button("+1", on_click=lambda _view: update(1)),
        ]),
    ]).padding(24).fill()


app.run()
