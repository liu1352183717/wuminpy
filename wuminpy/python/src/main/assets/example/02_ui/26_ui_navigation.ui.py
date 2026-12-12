"""Simple navigation using App.render."""

from wumin_ui import App, Button, Text, VStack


app = App()


def home():
    return VStack(children=[
        Text("Home").text_size(28),
        Button("Go to detail", on_click=lambda _view: app.render(detail())),
    ]).padding(24).fill()


def detail():
    return VStack(children=[
        Text("Detail").text_size(28),
        Button("Back", on_click=lambda _view: app.render(home())),
    ]).padding(24).fill()


app.run(home)
