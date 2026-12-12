"""Settings-style UI with checkbox, switch, slider and live status."""

from wumin.context import show_toast
from wumin_ui import App, Button, Checkbox, Slider, Switch, Text, VStack


app = App()


@app
def page():
    status = Text("checkbox=True switch=False seek=0").fill_width()
    checkbox = Checkbox("Auto save", checked=True)
    switch = Switch("Dark mode", checked=False)
    slider = Slider(max=100, progress=0)

    def render(*_args):
        status.text(
            "checkbox=%s switch=%s seek=%s"
            % (checkbox.checked(), switch.checked(), slider.progress())
        )

    checkbox.on_checked_change(render)
    switch.on_checked_change(render)
    slider.on_seek_change(render)

    def reset(_view=None):
        checkbox.checked(True)
        switch.checked(False)
        slider.progress(0)
        render()
        show_toast("Settings reset")

    return VStack(children=[
        Text("Settings").text_size(22),
        status,
        checkbox,
        switch,
        slider,
        Button("Reset", on_click=reset).fill_width(),
    ]).padding(24).fill()


app.run()
