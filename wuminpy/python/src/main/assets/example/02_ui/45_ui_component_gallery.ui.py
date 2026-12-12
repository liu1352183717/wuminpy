"""Copyable gallery of the common WuminPy UI building blocks."""

from wumin.context import show_toast
from wumin_ui import (
    App,
    Button,
    Card,
    Checkbox,
    Divider,
    HStack,
    Input,
    Progress,
    Scroll,
    Slider,
    State,
    Switch,
    Text,
    VStack,
)


app = App()


@app
def page():
    checked = State(True)
    enabled = State(False)
    progress = State(35)

    return Scroll(
        VStack(
            Text("Component gallery").text_size(26).text_color("#17324D"),
            Text("Use this page as a quick API reference."),
            Divider(color="#22000000"),
            Card(children=[
                Text("Text and input").text_size(19),
                Input(hint="Type something").fill_width(),
                Text("A short supporting label").text_color("#607181"),
            ]).padding(16).fill_width(),
            Card(children=[
                Text("Actions").text_size(19),
                HStack(
                    Button("Primary", on_click=lambda _view: show_toast("Primary")),
                    Button("Secondary", on_click=lambda _view: show_toast("Secondary")),
                ).fill_width(),
            ]).padding(16).fill_width(),
            Card(children=[
                Text("Bound controls").text_size(19),
                Checkbox("Remember me", checked=checked),
                Switch("Enable sync", checked=enabled),
                Slider(max=100, progress=progress).fill_width(),
                Progress(progress=progress).fill_width(),
                Text(progress, fmt=lambda value: "Progress: %s%%" % value),
            ]).padding(16).fill_width(),
        ).padding(20).fill_width(),
    ).fill()


app.run()
print("UI_EXAMPLE_45_OK", flush=True)
