"""Multi-step form driven by State."""

from wumin.context import show_toast
from wumin_ui import App, Button, HStack, Input, State, Text, VStack


app = App()


@app
def page():
    step = State(0)
    form = {}

    def render(current):
        form.clear()
        if current == 0:
            form["view"] = VStack(children=[
                Text("Step 1: Name").text_size(22),
                Input(hint="Name").fill_width(),
            ])
        else:
            form["view"] = VStack(children=[
                Text("Step 2: Email").text_size(22),
                Input(hint="Email").fill_width(),
            ])

    container = VStack()

    def update(current):
        container.clear_children()
        if current == 0:
            container.add_child(Text("Step 1: Name").text_size(22))
            container.add_child(Input(hint="Name").fill_width())
        else:
            container.add_child(Text("Step 2: Email").text_size(22))
            container.add_child(Input(hint="Email").fill_width())

    step.bind(update)

    def next_step(_view=None):
        if step.value == 0:
            step.set(1)
        else:
            show_toast("Done")

    return VStack(children=[
        Text("Step Form").text_size(24),
        container,
        HStack(children=[
            Button("Back", on_click=lambda _view: step.set(max(0, step.value - 1))),
            Button("Next", on_click=next_step),
        ]),
    ]).padding(24).fill()


app.run()
