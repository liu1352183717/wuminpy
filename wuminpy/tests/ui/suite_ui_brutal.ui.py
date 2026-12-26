"""Exercise deep and wide trees, state bursts, native events, and list recycling."""
import json
import time
import traceback

from wumin.bridge import JavaClass
from wumin.ui import App, Button, CheckBox, Column, EditText, LazyList, Slider, State, Text
from wumin.ui.layouts import Spacer
from wumin.ui.scheduler import sleep

RESULT = "/sdcard/PYScripts/ui_suite_brutal.json"
results = []


def check(name, ok, **details):
    results.append(dict(name=name, ok=bool(ok), **details))


root = Column().fill()
app = App(root)


def render(widget):
    root.clear()
    root.add(widget)


async def exercise():
    try:
        main = app.host.run_sync
        churn = State(0)
        label = Text().bind(churn, fmt=lambda v: "v=%d" % v)
        extreme = Column(
            Text("huge-margin").margin((2000, 0, 0, 0)),
            Text("neg-size").size(-5, -5),
            Text("huge-text").text_size(1000),
            Text("color").text_color("#123456"),
            Spacer(width=-10, height=-10),
            label,
        ).fill_width()
        render(extreme)
        check("extreme.rendered", main(lambda: extreme.view.getChildCount()) == 6)
        start = time.perf_counter()
        for i in range(500):
            churn.set(i)
        check("churn.final", main(lambda: str(label.view.getText())) == "v=499",
              churn_500_ms=round(1000 * (time.perf_counter() - start), 1))
        start = time.perf_counter()
        flat = Column(*(Text("n%d" % i) for i in range(300)))
        render(flat)
        check("flat300.children", main(lambda: flat.view.getChildCount()) == 300,
              render_300_ms=round(1000 * (time.perf_counter() - start), 1))
        deep = Text("deep")
        for _ in range(60):
            deep = Column(deep)
        render(deep)
        check("deep.nodes", sum(1 for w in deep._iter_tree() if w._mounted) == 61)
        clicked = []
        buttons = [Button("b%d" % i).on_click(lambda v, i=i: clicked.append(i))
                   for i in range(100)]
        render(Column(*buttons))
        main(lambda: [button.view.performClick() for button in buttons])
        await sleep(.35)
        check("click.100_unique", sorted(clicked) == list(range(100)), count=len(clicked))

        toggles, edits, seeks = [], [], []
        cb = CheckBox("cb", checked=False).on_checked_change(toggles.append)
        ed = EditText("").on_text_change(edits.append)
        sb = Slider(max=100, progress=0, on_seek_change=seeks.append)
        render(Column(cb, ed, sb))

        def fire_events():
            for i in range(50):
                cb.view.setChecked(i % 2 == 0)
                ed.view.setText("t%d" % i)
            # setProgress is a model write. Drive the native user-input path.
            key = JavaClass("android.view.KeyEvent")
            for _ in range(20):
                sb.view.onKeyDown(22, key(0, 22))

        main(fire_events)
        await sleep(.4)
        check("checkbox.toggle50", len(toggles) == 50, count=len(toggles))
        check("edit.set50", len(edits) >= 50 and edits[-1] == "t49", count=len(edits))
        check("slider.seek20", len(seeks) >= 10, count=len(seeks))

        row = Column(Text("a"), Text("b"), Text("c"))
        render(row)
        row.clear()
        check("clear.children", not row._children and main(lambda: row.view.getChildCount()) == 0)
        row.add(Text("new"))
        check("readd.after_clear", main(lambda: row.view.getChildCount()) == 1)
        pages = [Column(Text("r%d" % i)) for i in range(20)]
        for page in pages:
            render(page)
        check("rerender.20", all(p._disposed for p in pages[:-1]) and pages[-1]._mounted)
        lazy = LazyList(State(list(range(300))), lambda i: Text(str(i))).fill()
        render(lazy)
        await sleep(.4)
        check("virtual.recycler", main(lambda: "RecyclerView" in str(lazy.view.getClass().getName())))
        check("virtual.itemcount", main(lambda: lazy.view.getAdapter().getItemCount()) == 300)
        check("virtual.bounded", 0 < len(lazy._controller._views) < 300)
    except BaseException:
        check("exception", False, error=traceback.format_exc())
    finally:
        app.stop()


app.on_create(lambda: app.launch(exercise()))
app.run()
with open(RESULT, "w", encoding="utf-8") as out:
    json.dump(results, out, ensure_ascii=False)
