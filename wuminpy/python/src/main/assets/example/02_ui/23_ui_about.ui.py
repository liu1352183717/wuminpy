"""About page using device information."""

from wumin import device
from wumin_ui import App, Button, Text, VStack


app = App()


@app
def page():
    info = device.info()

    def rows():
        return [
            Text("%s: %s" % (key, value)).fill_width()
            for key, value in info.items()
        ]

    return VStack(children=[
        Text("About WuminPy").text_size(24),
        *rows(),
        Button("Back", on_click=lambda _view: None).fill_width(),
    ]).padding(24).fill()


app.run()
