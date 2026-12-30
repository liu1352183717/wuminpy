"""Run both equal-length helper revisions with the same timestamp and a real A cache."""

import os
from pathlib import Path
import py_compile

from wumin.ui import App, Text

source = Path(__file__).with_name("_vd_smoke_helper.py")
os.utime(source, (1700000000, 1700000000))
import _vd_smoke_helper as helper

if helper.VALUE == "A":
    py_compile.compile(str(source), doraise=True,
                       invalidation_mode=py_compile.PycInvalidationMode.TIMESTAMP)

app = App()


@app
def page():
    return Text("HELPER:" + helper.VALUE)


app.run()
