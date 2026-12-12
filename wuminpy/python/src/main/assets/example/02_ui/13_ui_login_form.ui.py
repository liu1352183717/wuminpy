"""Login form with state-backed input handling."""

from wumin.context import show_toast
from wumin_ui import App, Button, Input, Text, VStack


app = App()


@app
def page():
    username = Input(hint="user@example.com").fill_width()
    password = Input(hint="password").password(True).fill_width()

    def submit(_view=None):
        name = username.text() or "anonymous"
        show_toast("Welcome, %s" % name)

    return VStack(children=[
        Text("Login Form").text_size(22).text_color(0xFF202124),
        Text("Username").text_size(13).text_color(0xFF5F6368),
        username,
        Text("Password").text_size(13).text_color(0xFF5F6368),
        password,
        Button("Submit", on_click=submit).fill_width(),
    ]).padding(24).fill()


app.run()
