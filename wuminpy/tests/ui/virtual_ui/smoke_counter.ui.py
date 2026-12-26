"""Virtual-screen smoke UI: two buttons + a label, used by run_virtual_ui_smoke.py.

Also proves the virtual host is the *real* wumin.android_context (not the
Application): resources._task_id must be set so on_exit()/auto cleanup work.
"""

import wumin
import wumin.util.resources as _resources
from wumin.ui import App, Button, HStack, State, Text, VStack

_ctx_name = wumin.android_context.getClass().getSimpleName()
_task_ok = bool(_resources._task_id)

app = App()


@app
def page():
    count = State(0)
    label = Text("0").fill_width()

    def update(delta):
        count.update(lambda value: value + delta)
        label.text(str(count.value))

    return VStack(children=[
        Text("VD_SMOKE").text_size(24),
        Text("CTX:%s TASK:%s" % (_ctx_name, "ok" if _task_ok else "none")),
        label.text_size(28),
        HStack(children=[
            Button("-1", on_click=lambda _view: update(-1)),
            Button("+1", on_click=lambda _view: update(1)),
        ]),
    ]).padding(24).fill()


app.run()
