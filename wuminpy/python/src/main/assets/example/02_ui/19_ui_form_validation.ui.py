"""Form validation and user feedback."""

from wumin.context import show_toast
from wumin_ui import App, Button, Input, Text, VStack


app = App()


@app
def page():
    name = Input(hint="Name").fill_width()
    email = Input(hint="Email").fill_width()

    def submit(_view=None):
        name_value = name.text().strip()
        email_value = email.text().strip()
        if not name_value:
            show_toast("Name is required")
            return
        if "@" not in email_value:
            show_toast("Email is invalid")
            return
        show_toast("Welcome %s" % name_value)

    return VStack(children=[
        Text("Form Validation").text_size(24),
        name,
        email,
        Button("Submit", on_click=submit).fill_width(),
    ]).padding(24).fill()


app.run()
