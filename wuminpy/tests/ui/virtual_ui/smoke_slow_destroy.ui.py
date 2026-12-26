"""Slow on_destroy probe: writes start/done markers; verifies cleanup timeout is not cut at 500ms."""
import time

from wumin.ui import App, Text, VStack

MARK = "/storage/emulated/0/Android/data/com.wumin.wuminpy/files/_vd_destroy_test.log"


def mark(text):
    with open(MARK, "a") as f:
        f.write(text + "\n")


app = App()


@app
def page():
    return VStack(children=[Text("SLOW_DESTROY")]).padding(16).fill()


@app.on_destroy
def _bye():
    mark("start")
    time.sleep(1.3)
    mark("done")


app.run()
