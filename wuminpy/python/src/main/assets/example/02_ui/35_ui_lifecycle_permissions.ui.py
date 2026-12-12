"""Complex UI with back handling, lifecycle and permission callbacks."""

from wumin.android import VIBRATE
from wumin.context import show_toast
from wumin_ui import App, Button, Checkbox, HStack, Input, State, Text, VStack


app = App()
status = State("ready")


def back_pressed():
    status.set("back intercepted")
    show_toast("Back key handled")


@app
def page():
    permission_status = State("unknown")
    name = State("")
    enabled = State(True)

    def request_permission(_view=None):
        status.set("requesting")
        app.request_permissions(VIBRATE, callback=permission_result)

    def permission_result(granted):
        permission_status.set("granted" if granted else "denied")
        status.set("permission callback")
        show_toast("permission=%s" % granted)

    return VStack(
        Text("Lifecycle & permissions").text_size(24),
        Input(name, hint="Enter name").fill_width(),
        Text(name, fmt=lambda value: "Name: %s" % value if value else "Name is empty").fill_width(),
        Checkbox("Enable feature", checked=enabled),
        HStack(
            Button("Request", on_click=request_permission).weight(1),
            Button("Finish", on_click=lambda _view: app.finish()).weight(1),
        ).fill_width(),
        Text(status, fmt=lambda value: "Status: %s" % value).fill_width(),
        Text(permission_status, fmt=lambda value: "Permission: %s" % value).fill_width(),
    ).padding(24).fill()


app.run()
app.on_resume(lambda: status.set("resumed"))
app.on_back(back_pressed)
