# -*- coding: utf-8 -*-
"""UI 核心套件：全控件属性回读、批量构建、局部回退、多页面重渲染。"""
import json

from wumin.ui.app import App
from wumin.ui.layouts import (VStack, Card, FrameLayout, Scroll, Spacer, Divider)
from wumin.ui.dynamic import Show
from wumin.ui.router import Scaffold
from wumin.ui.widgets import (Text, Button, EditText, CheckBox, Switch,
                              Slider, Progress, Image, FloatingActionButton)
from wumin.ui.lazy import LazyList
from wumin.ui.state import State
from wumin.bridge import JavaClass
from wumin.ui.scheduler import sleep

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
sp = Spacer(width=20, height=10)
dv = Divider()
sc = Scroll().size(200, 200)
sc.add_child(VStack(Text("scroll-child")))
fab = FloatingActionButton("+", size=48)
drawer = Scaffold(VStack(Text("drawer-content")), drawer=VStack(Text("drawer-menu")), drawer_width=120).size(200, 150)

page1 = VStack(
    t, btn, edit, chk, sw, sl, pb, img, card, sp, dv, sc, fab, drawer,
).fill_width()

lazy_items = [{"id": i} for i in range(5)]
lazy = LazyList(lazy_items, lambda it: Text("item-%d" % it["id"])).fill_width().weight(1)
fallback_text = Text("after-lazy")
page2 = VStack(Text("fallback-page"), fallback_text, FrameLayout(lazy).fill_width().weight(1)).fill_width()

visible = State(True)
cond = Show(visible, Text("yes"))
page3 = VStack(cond, Text("tail")).fill_width()

root = VStack(page1).fill()
app = App(root, progressive=False)


def check_controls():
    density = app.host.scaled_density
    check("text.text", lambda: str(t.view.getText()) == "hello")
    check("text.size_sp", lambda: approx(t.view.getTextSize() / density, 16, 1.5))
    check("text.color", lambda: (int(t.view.getCurrentTextColor()) & 0xFFFFFFFF) == 0xFF112233)

    def update_colors():
        t.text_color(0xFFFFFFFF)
        t.background_color("#E01F2933")
        app.host.sync()
        return (int(t.view.getCurrentTextColor()) == -1 and
                (int(t.view.getBackground().getColor()) & 0xFFFFFFFF) == 0xE01F2933)

    check("text.live_argb", update_colors)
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
    check("drawer.type", lambda: "DrawerLayout" in str(drawer._drawer_root.view.getClass().getName()))
    check("fab.text", lambda: str(fab.view.getText()) == "+")
    check("root.type", lambda: "LinearLayout" in str(page1.view.getClass().getName()))



async def exercise():
    try:
        host = app.host
        host.run_sync(check_controls)
        root.clear()
        root.add(page2)
        await sleep(.3)
        check("fallback.text_mounted", lambda: fallback_text._view is not None)
        check("fallback.lazy_is_recyclerview", lambda: host.run_sync(
            lambda: "RecyclerView" in str(lazy.view.getClass().getName())))
        check("fallback.lazy_parent_is_frame", lambda: host.run_sync(
            lambda: "FrameLayout" in str(lazy.view.getParent().getClass().getName())))
        root.clear()
        root.add(page3)
        check("conditional.child", lambda: len(cond._children) == 1)
        check("conditional.text", lambda: host.run_sync(
            lambda: str(cond._children[0].view.getText()) == "yes"))
        check("page3.tail", lambda: host.run_sync(lambda: page3.view.getChildCount() == 2))
        visible.set(False)
        check("conditional.hidden", lambda: host.run_sync(lambda: cond.view.getVisibility() == 8))
    except Exception as exc:
        failed.append({"name": "exercise", "err": repr(exc)})
    finally:
        app.stop()


app.on_create(lambda: app.launch(exercise()))
app.run()
with open(RESULT, "w", encoding="utf-8") as out:
    json.dump({"passed": passed, "failed": failed}, out, ensure_ascii=False)
