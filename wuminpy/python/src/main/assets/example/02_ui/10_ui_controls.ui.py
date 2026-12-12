"""UI controls demo using the new wumin_ui API."""

from wumin.context import show_toast
from wumin_ui import App, Button, Checkbox, Input, Slider, State, Text, VStack


app = App()


@app
def page():
    count = State(0)
    label = Text("counter=0")

    def add(_view=None):
        count.update(lambda value: value + 1)
        label.text("counter=%s" % count.value)
        show_toast("counter=%s" % count.value)

    def reset(_view=None):
        count.set(0)
        label.text("counter=0")

    return VStack(children=[
        Text("WuminPy Controls").text_size(22),
        label.text_size(16),
        Input(hint="Type something").fill_width(),
        Button("Add", on_click=add).fill_width(),
        Button("Reset", on_click=reset).fill_width(),
        Checkbox("Enable option", checked=True),
        Slider(max=100, progress=25),
    ]).padding(24).fill()


app.on_resume(lambda: print("[ui] controls resumed", flush=True))
app.run()
