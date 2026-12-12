"""Multi-section dashboard showing tabs, forms, lists and permissions."""

from wumin.android import VIBRATE
from wumin.context import show_toast
from wumin_ui import (
    App,
    Button,
    Card,
    Checkbox,
    Divider,
    For,
    HStack,
    If,
    Input,
    Progress,
    Slider,
    Spacer,
    State,
    Switch,
    Text,
    VStack,
)


app = App()
current_tab = State("profile")
name = State("")
notify = State(True)
dark_mode = State(False)
volume = State(40)
items = State(["first", "second"])
permission_status = State("unknown")


def back_pressed():
    if current_tab.value != "profile":
        current_tab.set("profile")
        show_toast("Back to profile")
    else:
        app.finish()


def request_permission(_view=None):
    app.request_permissions(VIBRATE, callback=lambda granted: permission_status.set(
        "granted" if granted else "denied"
    ))


def add_item(input_box):
    value = input_box.text().strip()
    if not value:
        show_toast("Item is empty")
        return
    items.update(lambda values: values + [value])
    input_box.text("")


def profile_section():
    return VStack(
        Card(children=[
            VStack(
                Text("Profile").text_size(20),
                Input(name, hint="Display name").fill_width(),
                Text(name, fmt=lambda value: "Hello, %s" % value if value else "Hello, anonymous"),
            ).padding(16).fill_width()
        ]).fill_width(),
        Spacer(height=12),
        Text(current_tab, fmt=lambda value: "Current tab: %s" % value),
    ).fill_width()


def settings_section():
    return VStack(
        Text("Settings").text_size(20),
        Checkbox("Notifications", checked=notify),
        Switch("Dark mode", checked=dark_mode),
        Slider(max=100, progress=volume).fill_width(),
        Progress(progress=volume).fill_width(),
        Text(volume, fmt=lambda value: "Volume: %s" % value),
        Button("Request permission", on_click=request_permission).fill_width(),
        Text(permission_status, fmt=lambda value: "Permission: %s" % value),
    ).fill_width()


def list_section():
    input_box = Input(hint="Add item").fill_width()
    return VStack(
        Text("Dynamic list").text_size(20),
        input_box,
        Button("Add", on_click=lambda _view: add_item(input_box)).fill_width(),
        For(items, lambda item: Text(item).fill_width()),
    ).fill_width()


@app
def page():
    def tab_button(label, tab):
        return Button(label, on_click=lambda _view: current_tab.set(tab)).weight(1)

    return VStack(
        Text("Complex dashboard").text_size(26),
        HStack(
            tab_button("Profile", "profile"),
            tab_button("Settings", "settings"),
            tab_button("List", "list"),
        ).fill_width(),
        Divider(),
        If(
            current_tab.map(lambda tab: tab == "profile"),
            profile_section(),
            None,
        ).fill_width(),
        If(
            current_tab.map(lambda tab: tab == "settings"),
            settings_section(),
            None,
        ).fill_width(),
        If(
            current_tab.map(lambda tab: tab == "list"),
            list_section(),
            None,
        ).fill_width(),
    ).padding(24).fill()


app.run()
app.on_back(back_pressed)
