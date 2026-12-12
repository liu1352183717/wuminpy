# -*- coding: utf-8 -*-
"""快速开关界面：建页 → 300ms 后自动关闭，写入一条记录。"""
import json
import time

from wumin_ui.app import App
from wumin_ui.layouts import VStack
from wumin_ui.widgets import Text, Button
from wumin.bridge import JavaClass
from wumin.proxy import JavaProxyMeta

t0 = time.perf_counter()
app = App()
@app
def page():
    return VStack(Text("open-close"), Button("x")).fill_width() \
        .background_color("#F4F6F8")


app.run()
open("/sdcard/PYScripts/open_close.log", "a").write("run\n")


class Close(JavaClass("java.lang.Runnable"), metaclass=JavaProxyMeta):
    def run(self):
        open("/sdcard/PYScripts/open_close.log", "a").write(
            "run ok %.1fms\n" % ((time.perf_counter() - t0) * 1000))
        app.finish()


JavaClass("android.os.Handler")(JavaClass("android.os.Looper").getMainLooper()).postDelayed(Close(), 300)
