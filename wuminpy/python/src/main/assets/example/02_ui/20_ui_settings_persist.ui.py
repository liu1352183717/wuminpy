"""Persist settings to app files."""

from wumin import files
from wumin.context import show_toast
from wumin_ui import App, Button, Checkbox, Slider, Text, VStack


app = App()
CONFIG_PATH = files.path("examples", "ui_settings.json")


@app
def page():
    saved = files.read_json(CONFIG_PATH, default={}) or {}
    status = Text("saved=%s" % bool(saved)).fill_width()
    auto_save = Checkbox("Auto save", checked=saved.get("auto_save", True))
    volume = Slider(max=100, progress=saved.get("volume", 50))

    def save(_view=None):
        files.write_json(
            CONFIG_PATH,
            {
                "auto_save": auto_save.checked(),
                "volume": volume.progress(),
            },
        )
        status.text("saved=True")
        show_toast("Settings saved")

    return VStack(children=[
        Text("Persistent Settings").text_size(24),
        status,
        auto_save,
        volume,
        Button("Save", on_click=save).fill_width(),
    ]).padding(24).fill()


app.run()
