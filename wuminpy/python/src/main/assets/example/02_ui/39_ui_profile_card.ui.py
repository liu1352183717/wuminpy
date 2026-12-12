"""A reusable profile card with a status line and actions."""

from wumin.context import show_toast
from wumin_ui import App, Button, Card, HStack, Spacer, Text, VStack


app = App()


@app
def page():
    avatar = Text("A").text_size(28).text_color("#FFFFFF").gravity(17)
    avatar.size(64, 64).background_color("#176B87")

    details = VStack(
        Text("Alex Chen").text_size(20).text_color("#17324D"),
        Text("Product designer"),
        Text("Available for new projects").text_color("#197A5B"),
    ).padding(12, 0, 0, 0).weight(1)

    actions = HStack(
        Button("Message", on_click=lambda _view: show_toast("Message Alex")),
        Spacer(width=8),
        Button("Follow", on_click=lambda _view: show_toast("Following Alex")),
    ).fill_width()

    return VStack(
        Text("Profile card").text_size(14).text_color("#607181"),
        Spacer(height=8),
        Card(children=[
            HStack(avatar, details).fill_width(),
            Spacer(height=16),
            actions,
        ]).padding(20).fill_width(),
    ).padding(20).fill()


app.run()
print("UI_EXAMPLE_39_OK", flush=True)
