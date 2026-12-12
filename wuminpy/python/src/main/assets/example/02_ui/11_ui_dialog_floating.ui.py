"""Dialogs and floating windows with the new wumin_ui API."""

from wumin_ui import App, Button, Text, VStack, alert, confirm, show_floating


app = App()


@app
def page():
    def show_dialog(_view=None):
        confirm(
            title="Confirm",
            message="Do you like the new UI API?",
            on_confirm=lambda _which: print("confirmed", flush=True),
            on_cancel=lambda _which: print("cancelled", flush=True),
        )

    def show_short(_view=None):
        show_floating("Hello from floating window", duration=1800)

    return VStack(children=[
        Text("Dialog and Floating Window").text_size(22),
        Text("Overlay permission may be required on Android 8+.").text_size(14),
        Button("Show dialog", on_click=show_dialog).fill_width(),
        Button("Show floating", on_click=show_short).fill_width(),
    ]).padding(24).fill()


app.run()
