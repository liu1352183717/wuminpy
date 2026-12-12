"""A multi-step form using one stateful body renderer."""

from wumin.context import show_toast
from wumin_ui import App, Button, Card, Input, State, Text, VStack


app = App()


@app
def page():
    step = State(1)
    name = State("")
    email = State("")
    body = VStack().fill_width()

    def next_step(_view=None):
        if step.value == 1 and not name.value.strip():
            show_toast("Enter your name")
            return
        if step.value == 2 and "@" not in email.value:
            show_toast("Enter a valid email")
            return
        step.set(min(step.value + 1, 3))

    def previous_step(_view=None):
        step.set(max(step.value - 1, 1))

    def render(current):
        body.clear_children()
        if current == 1:
            content = Card(children=[
                Text("Your name").text_size(20),
                Input(name, hint="Name").fill_width(),
            ]).padding(18).fill_width()
        elif current == 2:
            content = Card(children=[
                Text("Contact details").text_size(20),
                Input(email, hint="Email").fill_width(),
            ]).padding(18).fill_width()
        else:
            content = Card(children=[
                Text("Ready to submit").text_size(20),
                Text(name, fmt=lambda value: "Name: %s" % value),
                Text(email, fmt=lambda value: "Email: %s" % value),
                Button("Submit", on_click=lambda _view: show_toast("Submitted")),
            ]).padding(18).fill_width()
        body.add_child(content)

    step.subscribe(render, immediate=True)

    return VStack(
        Text("Create your profile").text_size(26).text_color("#17324D"),
        Text(step, fmt=lambda value: "Step %s of 3" % value).text_color("#176B87"),
        body,
        Button("Back", on_click=previous_step).fill_width(),
        Button("Continue", on_click=next_step).fill_width(),
    ).padding(20).fill()


app.run()
print("UI_EXAMPLE_44_OK", flush=True)
