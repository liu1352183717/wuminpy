"""Settings controls with two-way bindings and live summaries."""

from wumin_ui import App, Card, Slider, State, Switch, Text, VStack


app = App()


@app
def page():
    notifications = State(True)
    compact = State(False)
    volume = State(60)

    return VStack(
        Text("Preferences").text_size(26).text_color("#17324D"),
        Text("Every control is bound directly to a State value."),
        Card(children=[
            Switch("Notifications", checked=notifications),
            Text(notifications, fmt=lambda value: "Notifications: %s" % ("on" if value else "off")),
            Switch("Compact layout", checked=compact),
            Text(compact, fmt=lambda value: "Layout: %s" % ("compact" if value else "comfortable")),
            Slider(max=100, progress=volume).fill_width(),
            Text(volume, fmt=lambda value: "Alert volume: %s%%" % value),
        ]).padding(18).fill_width(),
    ).padding(20).fill()


app.run()
print("UI_EXAMPLE_43_OK", flush=True)
