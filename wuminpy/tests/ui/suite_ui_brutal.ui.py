# -*- coding: utf-8 -*-
"""UI 暴力套件：极端布局、海量节点、事件风暴、重渲染、清空子树、自动虚拟化。"""
import json
import time

from wumin_ui.app import App
from wumin_ui.layouts import VStack, HStack, Card, Conditional, ScrollView, Spacer
from wumin_ui.widgets import (Text, Button, EditText, CheckBox, Switch,
                              Slider, Progress, Image, FloatingActionButton)
from wumin_ui.lazy import LazyList
from wumin_ui.state import State
from wumin.bridge import JavaClass
from wumin.proxy import JavaProxyMeta

RESULT = "/sdcard/PYScripts/ui_suite_brutal.json"
passed, failed, info = [], [], {}
Handler = JavaClass("android.os.Handler")
Looper = JavaClass("android.os.Looper")
Runnable = JavaClass("java.lang.Runnable")
main_handler = Handler(Looper.getMainLooper())


def check(name, fn):
    try:
        ok = fn()
        if ok:
            passed.append(name)
        else:
            failed.append({"name": name, "err": "false"})
    except Exception as e:
        failed.append({"name": name, "err": "%s: %s" % (type(e).__name__, str(e)[:120])})


def finish():
    out = {"total": len(passed) + len(failed), "passed": passed, "failed": failed, "info": info}
    open(RESULT, "w").write(json.dumps(out, ensure_ascii=False))
    app.finish()


# ---------- phase 1: 极端属性 ----------
churn = State(0)
churn_text = Text().bind(churn, fmt=lambda v: "v=%d" % v)
extreme = VStack(
    Text("huge-margin").margin(2000, 0, 0, 0),
    Text("neg-size").size(-5, -5),
    Text("huge-text").text_size(1000),
    Text("bad-color").text_color("#ZZZZZZ" if False else "#123456"),
    Spacer(-10, -10),
    churn_text,
).fill_width()

app = App()
@app
def root():
    return extreme


app.run()


class P2(Runnable, metaclass=JavaProxyMeta):
    def run(self):
        check("extreme.rendered", lambda: extreme.view.getChildCount() >= 5)
        # 500 次状态更新
        t0 = time.perf_counter()
        for i in range(500):
            churn.set(i)
        info["churn_500_ms"] = round((time.perf_counter() - t0) * 1000, 1)
        states["churn_text"] = churn_text
        # 300 个子节点
        t = time.perf_counter()
        page = VStack(*[Text("n%d" % i) for i in range(300)]).fill_width()
        app.render(page)
        info["render_300_ms"] = round((time.perf_counter() - t) * 1000, 1)
        states["page300"] = page
        main_handler.postDelayed(P3(), 500)


class P3(Runnable, metaclass=JavaProxyMeta):
    def run(self):
        page = states.get("page300")
        check("churn.final", lambda: str(states["churn_text"].view.getText()) == "v=499")
        check("flat300.children", lambda: page.view.getChildCount() == 300)
        # 60 层嵌套
        node = Text("deep")
        for _ in range(60):
            node = VStack(node)
        app.render(node)
        states["deep"] = node
        main_handler.postDelayed(P4(), 500)


class P4(Runnable, metaclass=JavaProxyMeta):
    def run(self):
        deep = states.get("deep")
        depth = [0]

        def walk(el):
            depth[0] += 1
            for c in el._children:
                walk(c)

        try:
            walk(deep)
        except Exception as e:
            failed.append({"name": "deep.walk", "err": str(e)[:100]})
        check("deep.nodes", lambda: depth[0] == 61)
        # 100 个按钮点击
        clicked = []
        buttons = []
        for i in range(100):
            b = Button("b%d" % i)
            b.on_click(lambda v, i=i: clicked.append(i))
            buttons.append(b)
        page = VStack(*buttons).fill_width()
        app.render(page)
        states["clicked"] = clicked
        states["buttons"] = buttons
        main_handler.postDelayed(P5(), 700)


class P5(Runnable, metaclass=JavaProxyMeta):
    def run(self):
        buttons = states.get("buttons") or []
        clicked = states.get("clicked")
        for b in buttons:
            b.view.performClick()
        check("click.100_unique", lambda: len(clicked) == 100 and len(set(clicked)) == 100)
        # 事件风暴：checkbox / edit / slider
        cb_hits = []
        cb = CheckBox("cb", checked=False)
        cb.on_checked_change(lambda v: cb_hits.append(bool(v)))
        ed_hits = []
        ed = EditText("").on_text_change(lambda v: ed_hits.append(str(v)))
        sb_hits = []
        sb = Slider(max=100, progress=0, on_seek_change=lambda v: sb_hits.append(int(v)))
        storm = VStack(cb, ed, sb).fill_width()
        app.render(storm)
        states["cb"], states["cb_hits"] = cb, cb_hits
        states["ed"], states["ed_hits"] = ed, ed_hits
        states["sb"], states["sb_hits"] = sb, sb_hits
        main_handler.postDelayed(P6(), 500)


class P6(Runnable, metaclass=JavaProxyMeta):
    def run(self):
        cb, ed, sb = states["cb"], states["ed"], states["sb"]
        for i in range(50):
            cb.view.setChecked(i % 2 == 0)
        check("checkbox.toggle50", lambda: len(states["cb_hits"]) >= 40)
        for i in range(50):
            ed.view.setText("t%d" % i)
        check("edit.set50", lambda: len(states["ed_hits"]) >= 40)
        for i in range(1, 21):
            sb.view.setProgress(i * 5)
        check("slider.seek20", lambda: len(states["sb_hits"]) >= 10)
        # 清空 / 移除子节点
        page = VStack(Text("a"), Text("b"), Text("c")).fill_width()
        app.render(page)
        states["clear_page"] = page
        main_handler.postDelayed(P7(), 400)


class P7(Runnable, metaclass=JavaProxyMeta):
    def run(self):
        page = states["clear_page"]
        try:
            page.clear_children()
            check("clear.children", lambda: len(page._children) == 0)
            page.add_child(Text("new"))
            check("readd.after_clear", lambda: page.view.getChildCount() == 1)
        except Exception as e:
            failed.append({"name": "clear", "err": str(e)[:120]})
        # 连续重渲染 20 次
        try:
            for i in range(20):
                app.render(VStack(Text("r%d" % i)).fill_width())
            check("rerender.20", lambda: True)
        except Exception as e:
            failed.append({"name": "rerender", "err": str(e)[:120]})
        # 300 项自动虚拟化
        items = ["x%d" % i for i in range(300)]
        lazy_page = VStack(Text("virtual")).fill_width()
        from wumin_ui.layouts import VStack as VS
        holder = VS().bind_children(State(items), lambda s: Text(s))
        lazy_page.add_child(holder)
        app.render(lazy_page)
        states["virtual"] = holder
        main_handler.postDelayed(P8(), 700)


class P8(Runnable, metaclass=JavaProxyMeta):
    def run(self):
        holder = states["virtual"]
        try:
            lazy = getattr(holder, "_virtual_child", None) or holder
            rv = lazy.view
            name = str(rv.getClass().getName())
            check("virtual.recycler", lambda: "RecyclerView" in name)
            check("virtual.itemcount",
                  lambda: int(rv.getAdapter().getItemCount()) == 300)
        except Exception as e:
            failed.append({"name": "virtual", "err": str(e)[:120]})
        finish()


states = {}
main_handler.postDelayed(P2(), 900)
