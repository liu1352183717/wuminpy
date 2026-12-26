"""Virtual-screen smoke: native dialogs fail fast with a clear message (no BadToken crash);
snackbar is allowed and uses the Presentation decorView instead of findViewById."""

from wumin.ui import App, Text, confirm, snackbar

app = App()


@app
def page():
    try:
        confirm("title", "message")
    except RuntimeError as exc:
        msg = "DIALOG_GUARD:" + str(exc)
    else:
        msg = "DIALOG_GUARD:MISSING"
    try:
        snackbar("hello")
        snack = "ok"
    except Exception as exc:  # noqa: BLE001 - reported in the label for the smoke
        snack = "err:" + str(exc)
    return Text(msg + " | SNACK:" + snack)


app.run()
