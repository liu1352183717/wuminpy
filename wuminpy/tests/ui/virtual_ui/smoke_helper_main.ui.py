"""Virtual-screen smoke: imports _vd_smoke_helper; the runner rewrites the helper between runs
to prove every run gets a fresh interpreter (module cache is not reused)."""

from wumin.ui import App, Text
import _vd_smoke_helper as helper

app = App()


@app
def page():
    return Text("HELPER:" + helper.VALUE)


app.run()
