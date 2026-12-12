"""Preference-style form using Checkbox, Slider and persistence."""

from wumin import files
from wumin_ui import App, Button, Checkbox, Slider, Text, VStack


app = App()
PREFS = files.path("examples", "preferences.json")


@app
def page():
    saved = files.read_json(PREFS, default={}) or {}
    notifications = Checkbox("Notifications", checked=saved.get("notifications", True))
    volume = Slider(max=100, progress=saved.get("volume", 40))

    def save(_view=None):
        files.write_json(
            PREFS,
            {
                "notifications": notifications.checked(),
                "volume": volume.progress(),
            },
        )

    return VStack(children=[
        Text("Preferences").text_size(24),
        notifications,
        volume,
        Button("Save preferences", on_click=save).fill_width(),
    ]).padding(24).fill()


app.run()
