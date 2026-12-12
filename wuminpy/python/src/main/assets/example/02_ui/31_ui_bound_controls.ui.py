"""Reactive controls with two-way state binding."""

from wumin_ui import (
    App,
    Checkbox,
    Input,
    Progress,
    Slider,
    State,
    Text,
    VStack,
)


app = App()


@app
def page():
    name = State("")
    enabled = State(False)
    volume = State(30)

    return VStack(
        Text("Bound controls").text_size(24),
        Input(name, hint="Enter your name").fill_width(),
        Text(name, fmt=lambda value: "Name: %s" % value if value else "Name is empty").fill_width(),
        Checkbox("Enable notifications", checked=enabled),
        Text(enabled, fmt=lambda value: "Notifications: %s" % value).fill_width(),
        Slider(max=100, progress=volume).fill_width(),
        Progress(progress=volume).fill_width(),
        Text(volume, fmt=lambda value: "Volume: %s" % value).fill_width(),
    ).padding(24).fill()


app.run()
