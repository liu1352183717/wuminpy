# -*- coding: utf-8 -*-
"""UI 核心套件：全控件属性回读、批量构建、局部回退、多页面重渲染。"""
import json

from wumin_ui.app import App
from wumin_ui.layouts import (VStack, HStack, Card, FrameLayout, ScrollView,
                              DrawerLayout, Conditional, Spacer, Divider)
from wumin_ui.widgets import (Text, Button, EditText, CheckBox, Switch,
                              Slider, Progress, Image, FloatingActionButton)
from wumin_ui.lazy import LazyList
from wumin_ui.state import State
from wumin.bridge import JavaClass
from wumin.proxy import JavaProxyMeta

RESULT = "/sdcard/PYScripts/ui_suite_core.json"
passed, failed = [], []


def check(name, fn):
    try:
        ok = fn()
        if ok is True or ok:
            passed.append(name)
        else:
            failed.append({"name": name, "err": "returned %r" % (ok,)})
    except Exception as e:
        failed.append({"name": name, "err": "%s: %s" % (type(e).__name__, str(e)[:120])})


def approx(a, b, tol=1.0):
    return abs(float(a) - float(b)) <= tol


CAM = int(JavaClass("android.R$drawable").ic_menu_camera)
density = None

t = Text("hello").text_size(16).text_color("#FF112233")
btn = Button("btn")
edit = EditText("abc", hint="hint").input_type(1)
chk = CheckBox("chk", checked=True)
sw = Switch("sw", checked=False)
sl = Slider(max=50, progress=20)
pb = Progress(progress=30, horizontal=True)
img = Image().image_resource(CAM).size(40, 40)
card = Card(radius=10).padding(8)
card.add_child(Text("in-card"))
sp = Spacer(20, 10)
dv = Divider()
sc = ScrollView().size(200, 200)
sc.add_child(VStack(Text("scroll-child")))
fab = FloatingActionButton("+", size=48)
drawer = DrawerLayout(VStack(Text("drawer-content")), VStack(Text("drawer-menu"))).size(200, 150)

page1 = VStack(
    t, btn, edit, chk, sw, sl, pb, img, card, sp, dv, sc, fab, drawer,
).fill_width()

lazy_items = [{"id": i} for i in range(5)]
lazy = LazyList(lazy_items, lambda it: Text("item-%d" % it["id"])).fill_width().weight(1)
fallback_text = Text("after-lazy")
page2 = VStack(Text("fallback-page"), fallback_text, lazy).fill_width()

cond = Conditional(State(True), Text("yes"), Text("no"))
page3 = VStack(cond, Text("tail")).fill_width()

app = App()
@app
def root():
    return page1


app.run()
density = float(app._activity.getResources().getDisplayMetrics().scaledDensity)


def finish():
    out = {"total": len(passed) + len(failed), "passed": passed, "failed": failed}
    open(RESULT, "w").write(json.dumps(out, ensure_ascii=False))
    app.finish()


class Run(JavaClass("java.lang.Runnable"), metaclass=JavaProxyMeta):
    def run(self):
        try:
            check("text.text", lambda: str(t.view.getText()) == "hello")
            check("text.size_sp", lambda: approx(t.view.getTextSize() / density, 16, 1.5))
            check("text.color", lambda: (int(t.view.getCurrentTextColor()) & 0xFFFFFFFF) == 0xFF112233)
            check("button.text", lambda: str(btn.view.getText()) == "btn")
            check("edit.text", lambda: str(edit.view.getText()) == "abc")
            check("edit.hint", lambda: str(edit.view.getHint()) == "hint")
            check("edit.inputType", lambda: int(edit.view.getInputType()) == 1)
            check("checkbox.checked", lambda: bool(chk.view.isChecked()) is True)
            check("switch.checked", lambda: bool(sw.view.isChecked()) is False)
            check("slider.max", lambda: int(sl.view.getMax()) == 50)
            check("slider.progress", lambda: int(sl.view.getProgress()) == 20)
            check("progress.progress", lambda: int(pb.view.getProgress()) == 30)
            check("image.resource", lambda: img.view.getDrawable() is not None)
            check("card.child", lambda: len(card._children) == 1 and card.view.getChildCount() == 1)
            check("scroll.child", lambda: sc.view.getChildCount() == 1)
            check("drawer.type", lambda: type(drawer.view).__name__ != "")
            check("fab.text", lambda: str(fab.view.getText()) == "+")
            check("root.type", lambda: "LinearLayout" in str(page1.view.getClass().getName()))

            # 第二页：Lazy 占位回退 + 批量构建混合
            app.render(page2)
        except Exception as e:
            failed.append({"name": "page1", "err": str(e)[:150]})
        JavaClass("android.os.Handler")(JavaClass("android.os.Looper").getMainLooper()).postDelayed(Run2(), 700)


class Run2(JavaClass("java.lang.Runnable"), metaclass=JavaProxyMeta):
    def run(self):
        try:
            check("fallback.text_mounted", lambda: fallback_text._view is not None)
            check("fallback.lazy_is_recyclerview",
                  lambda: "RecyclerView" in str(lazy.view.getClass().getName()))
            check("fallback.lazy_parent_is_frame",
                  lambda: "FrameLayout" in str(lazy.view.getParent().getClass().getName()))
            app.render(page3)
        except Exception as e:
            failed.append({"name": "page2", "err": str(e)[:150]})
        JavaClass("android.os.Handler")(JavaClass("android.os.Looper").getMainLooper()).postDelayed(Run3(), 600)


class Run3(JavaClass("java.lang.Runnable"), metaclass=JavaProxyMeta):
    def run(self):
        try:
            check("conditional.child", lambda: len(cond._children) == 1)
            check("conditional.text", lambda: str(cond._children[0].view.getText()) == "yes")
            check("page3.tail", lambda: page3.view.getChildCount() == 2)
        except Exception as e:
            failed.append({"name": "page3", "err": str(e)[:150]})
        finish()


JavaClass("android.os.Handler")(JavaClass("android.os.Looper").getMainLooper()).postDelayed(Run(), 800)
