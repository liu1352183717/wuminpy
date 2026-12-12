"""Slider and progress bar binding."""

from wumin_ui import App, Progress, Slider, State, Text, VStack


app = App()


@app
def page():
    value = State(30)
    label = Text("30%").fill_width()
    progress = Progress(progress=value.value)
    slider = Slider(max=100, progress=value.value)

    def update(current):
        label.text("%s%%" % current)
        progress.progress(current)

    value.bind(update)
    slider.on_seek_change(lambda current, _from_user: value.set(current))

    return VStack(children=[
        Text("Progress").text_size(24),
        label,
        progress.fill_width(),
        slider.fill_width(),
    ]).padding(24).fill()


app.run()
