"""Device regressions for ordered writes, reactive bindings and label construction."""
import json
import time
import traceback

from wumin.ui import App, Button, Card, Column, Computed, For, Input, Row, Spacer, State, Text, batch, dp, stats
from wumin.ui.host import get_host
from wumin.ui.view import get_widget_by_key

results = []


def check(name, ok, **details):
    results.append(dict(name=name, ok=bool(ok), **details))


class CountedText(Text):
    writes = 0

    def _apply_prop_main(self, name, value, initial=False):
        if not initial and name == "text":
            self.writes += 1
        super()._apply_prop_main(name, value, initial)


count = State(0)
label = CountedText(count)
app = App(Column(label))


def exercise_batches(host):
    from wumin.jtypes import jint, jint_array, jobject_array
    from wumin.ui.view import _ViewFactory

    before = stats()["leaf_batch"]["calls"]
    state = State("title")
    label = Text(state)
    field = Input("initial", hint="hint", width="96dp")
    button = Button("ok", text_color="#223344")
    gap = Spacer(width="5dp")
    row = Row(Text("prefix"), spacing="3dp")
    row._mount_tree()
    row.add_all([label, field, button, gap])
    check("mixed_batch", stats()["leaf_batch"]["calls"] == before + 1 and host.run_sync(
        lambda: row.view.getChildCount() == 5
        and str(row.view.getChildAt(1).getText()) == "title"
        and str(field.view.getHint()) == "hint"
        and str(field.view.getText()) == "initial"
        and field.view.getLayoutParams().width == dp(96)
        and label.view.getLayoutParams().leftMargin == dp(3)
        and gap.view.getLayoutParams().width == dp(5)
        and int(button.view.getCurrentTextColor()) & 0xffffffff == 0xff223344))
    state.set("changed")
    field.set_prop("text", "edited")
    check("mixed_rebind", host.run_sync(lambda: str(label.view.getText()) == "changed"
          and str(field.view.getText()) == "edited"))
    # Force a failure after the first addView, with existing children in place.
    def rollback():
        try:
            _ViewFactory.appendLeaves(row.view, jint_array([0, -2, -2, -1, 0, 99, -2, -2, -1, 0]),
                                      jobject_array(["first", None, None, None], "java.lang.String"), jint(0))
        except Exception:
            return row.view.getChildCount() == 5
        return False
    check("mixed_rollback", host.run_sync(rollback))
    row._dispose_subtree()
    check("mixed_release", not state._subs and get_widget_by_key(label._key) is None)

    custom = CountedText("custom")
    clickable = Button("event", on_click=lambda: None)
    fallback = Row(custom, clickable, Input("", weight=1))
    fallback._mount_tree()
    check("mixed_fallback", stats()["leaf_batch"]["calls"] == before + 1
          and host.run_sync(lambda: clickable.view.hasOnClickListeners()))
    labels = [Text("initial") for _ in range(140)]
    group = Column(*labels)
    group._mount_tree()
    baseline = stats()["update_batch"]["setters"]
    seen = []
    with batch():
        for item in labels:
            item.set_prop("text", "old")
            item.set_prop("text", "first")
        host.post(lambda: seen.append(str(labels[-1].view.getText())))
        for i, item in enumerate(labels):
            item.set_prop("text", None if i == 0 else str(i))
            item.set_prop("text_color", "#336699")
        custom.set_prop("text", "changed")
        seen.append(host.run_sync(lambda: str(labels[-1].view.getText())))
    applied = stats()["update_batch"]["setters"] - baseline
    check("ordered_bulk_setters", seen == ["first", "139"] and custom.writes == 1
          and applied == 420 and host.run_sync(lambda: str(labels[0].view.getText()) == ""
          and int(labels[-1].view.getCurrentTextColor()) & 0xffffffff == 0xff336699),
          seen=seen, applied=applied)
    group._dispose_subtree()
    fallback._dispose_subtree()


def exercise_extended_updates(host):
    widgets = [Text("init%d" % i, width="40dp", height="20dp", margin="1dp")
               for i in range(10)]
    widgets.append(Button("go", text_color="#010203", background="#040506"))
    widgets.append(Input("in", hint="hint"))
    group = Column(*widgets, spacing="3dp", width="220dp")
    group._mount_tree()
    before = stats()["update_batch"].copy()
    with batch():
        for i, widget in enumerate(widgets):
            widget.set_prop("background", "#102030" if i % 2 else "#405060")
            widget.set_prop("alpha", 0.25 + i * 0.04)
            widget.set_prop("visibility", "gone" if i % 3 == 0 else
                            "invisible" if i % 3 == 1 else "visible")
            widget.set_prop("padding", "4dp 5dp")
            widget.set_prop("width", "80dp")
            widget.set_prop("height", "30dp")
            widget.set_prop("margin", "6dp 7dp")
            widget.set_prop("text_color", "#112233")
            if type(widget) is not Input:
                widget.set_prop("text", "v%d" % i)
    host.sync()
    after = stats()["update_batch"]

    def inspect():
        errors = []
        for i, widget in enumerate(widgets):
            view = widget._view
            lp = view.getLayoutParams()
            want_text = "in" if type(widget) is Input else "v%d" % i
            want_alpha = 0.25 + i * 0.04
            want_vis = (8, 4, 0)[i % 3]
            want_bg = (0xff405060 if i % 2 == 0 else 0xff102030)
            got = {
                "text": str(view.getText()),
                "color": int(view.getCurrentTextColor()) & 0xffffffff,
                "bg": int(view.getBackground().getColor()) & 0xffffffff,
                "alpha": round(float(view.getAlpha()), 3),
                "vis": int(view.getVisibility()),
                "pad": (int(view.getPaddingLeft()), int(view.getPaddingTop()),
                        int(view.getPaddingRight()), int(view.getPaddingBottom())),
                "lp": (int(lp.width), int(lp.height)),
                "margin": (int(lp.leftMargin), int(lp.topMargin),
                           int(lp.rightMargin), int(lp.bottomMargin)),
            }
            want = {
                "text": want_text, "color": 0xff112233, "bg": want_bg,
                "alpha": round(want_alpha, 3), "vis": want_vis,
                "pad": (dp(4), dp(5), dp(4), dp(5)), "lp": (dp(80), dp(30)),
                "margin": (dp(6), dp(7) + (dp(3) if i > 0 else 0), dp(6), dp(7)),
            }
            if got != want:
                errors.append({"index": i, "got": got, "want": want})
        return errors

    errors = host.run_sync(inspect)
    expected_ops = 10 * 9 + 9 + 8  # Input text stays on its editable path.
    check("extended_bulk_updates", not errors and after["calls"] == before["calls"] + 1
          and after["setters"] == before["setters"] + expected_ops,
          errors=errors[:2], before=before, after=after, expected=expected_ops)

    # Booleans used to return raw ints while the batch encoder expected
    # jint.value. Check both Android results and that no batch fell back.
    flags = [True, False, 4, 8, 0, "hide", "visible", "invisible"]
    with batch():
        for widget, value in zip(widgets, flags):
            widget.set_prop("visibility", value)
    host.sync()
    actual = host.run_sync(lambda: [int(w.view.getVisibility()) for w in widgets[:8]])
    check("boolean_visibility_batched", actual == [0, 8, 4, 8, 0, 8, 0, 4]
          and stats()["update_batch"]["setters"] == after["setters"] + 8, actual=actual)

    split_before = stats()["update_batch"].copy()
    typed = widgets[-1]
    with batch():
        for widget in widgets[:8]:
            widget.set_prop("background", "#778899")
        typed.set_prop("text", "typed")
        for widget in widgets[:8]:
            widget.set_prop("alpha", 0.5)
    host.sync()
    split_after = stats()["update_batch"]
    check("extended_update_order",
          split_after["calls"] == split_before["calls"] + 2
          and split_after["setters"] == split_before["setters"] + 16
          and host.run_sync(lambda: str(typed._view.getText()) == "typed"
              and abs(float(widgets[0]._view.getAlpha()) - 0.5) < 1e-4
              and (int(widgets[0]._view.getBackground().getColor()) & 0xffffffff) == 0xff778899),
          before=split_before, after=split_after)

    fallback_before = stats()["update_batch"].copy()
    with batch():
        for i, widget in enumerate(widgets[:8]):
            widget.set_prop("text", "fallback%d" % i)
            widget.set_prop("alpha", "bad-number" if i == 0 else 0.75)
    host.sync()
    fallback_after = stats()["update_batch"]
    check("extended_invalid_fallback",
          fallback_after == fallback_before
          and host.run_sync(lambda: str(widgets[0]._view.getText()) == "fallback0"
              and abs(float(widgets[0]._view.getAlpha()) - 0.5) < 1e-4
              and abs(float(widgets[1]._view.getAlpha()) - 0.75) < 1e-4),
          before=fallback_before, after=fallback_after)
    group._dispose_subtree()
    check("extended_release", get_widget_by_key(group._key) is None)


def exercise_reactive_batches(host):
    source = State(0)
    evaluations = [0]

    def calculate():
        evaluations[0] += 1
        return source() * 2

    twice = Computed(calculate)
    seen = []
    twice.subscribe(seen.append)
    label = Text(twice, text_color="#112233")
    holder = Row(label)
    holder._mount_tree()
    evaluations[0] = 0
    observed = []
    with batch():
        for i in range(1, 51):
            source.set(i)
        inside_evals = evaluations[0]
        inside_seen = list(seen)
        host.post(lambda: observed.append(str(label.view.getText())))
    host.sync()
    check("reactive_batch_coalesces",
          inside_evals == 0 and inside_seen == [] and evaluations[0] == 1
          and seen == [100] and observed == ["100"]
          and host.run_sync(lambda: str(label.view.getText())) == "100",
          evaluations=evaluations[0], seen=seen, observed=observed)
    with batch():
        source.set(60)
        host.post(lambda: observed.append(str(label.view.getText())))
        source.set(70)
    host.sync()
    check("reactive_batch_read_barrier",
          seen == [100, 120, 140] and observed == ["100", "120"]
          and host.run_sync(lambda: str(label.view.getText())) == "140",
          seen=seen, observed=observed)
    holder._dispose_subtree()
    twice.dispose()


def exercise_batch_boundaries(host):
    import threading
    from wumin.ui import animation
    from wumin.ui.scheduler import Scheduler

    x = State(0)
    with batch():
        x.set(1)
        y = Computed(lambda: x() * 2)
        x.set(0)
    check("computed_mid_batch", x() == y() == 0)
    with batch():
        x.set(1)
        worker = threading.Thread(target=x.set, args=(2,))
        worker.start()
        worker.join(3)
        x.set(0)
    check("worker_during_batch", not worker.is_alive() and x() == y() == 0)
    y.dispose()

    # No pre-existing event loop in this scheduler, even on a warmed App.
    sched = Scheduler(host)
    ran = []
    barrier = threading.Barrier(2)
    owner = threading.get_ident()

    def register(i):
        barrier.wait(timeout=3)
        sched.call_later(0, lambda: ran.append((i, threading.get_ident())))

    import asyncio
    previous = asyncio.get_event_loop()
    try:
        workers = [threading.Thread(target=register, args=(i,)) for i in range(2)]
        for worker in workers:
            worker.start()
        for worker in workers:
            worker.join(3)
        deferred = sched._loop is None
        sched.pump()
        sched.pump()
        check("concurrent_first_timers", deferred and sorted(ran) == [(0, owner), (1, owner)], ran=ran)
    finally:
        sched.close()
        asyncio.set_event_loop(previous)

    alpha = State(1.0)
    target = Text("fade", alpha=alpha)
    target._mount_tree()
    try:
        with batch():
            alpha.set(.8)
            with animation(duration=30) as fade:
                alpha.set(.5)
            alpha.set(.3)
        host.sync()
        check("reactive_animation_boundary", fade._entries == [(target, "alpha", .5)],
              recorded=len(fade._entries))
    finally:
        target._dispose_subtree()

    for reactive in (False, True):
        axis, gap = State("horizontal"), State("12px")
        if reactive:
            child = Column(Spacer(), Spacer(), orientation=axis, spacing=gap)
        else:
            child = Column(Spacer(), Spacer())
            child.set_prop("orientation", axis())
            child.set_prop("gap", gap())
        root = Column(child)
        before = stats()["nested_batch"]["calls"]
        root._mount_tree()
        try:
            def snapshot():
                params = child.view.getChildAt(1).getLayoutParams()
                return (child.view.getOrientation(), params.leftMargin, params.topMargin)

            initial = host.run_sync(snapshot)
            check("nested_layout_" + ("reactive" if reactive else "plain"),
                  stats()["nested_batch"]["calls"] == before + 1 and initial == (0, 12, 0),
                  actual=initial)
            if reactive:
                with batch():
                    axis.set("vertical")
                    gap.set("6px")
                changed = host.run_sync(snapshot)
                check("nested_layout_update", changed == (1, 0, 6), actual=changed)
        finally:
            root._dispose_subtree()


def exercise_nested_batches(host):
    from wumin.jtypes import jint, jint_array, jobject_array
    from wumin.ui.view import _ViewFactory

    class ReferenceText(Text):
        pass

    class ReferenceButton(Button):
        pass

    class ReferenceInput(Input):
        pass

    class ReferenceSpacer(Spacer):
        pass

    class ReferenceRow(Row):
        pass

    class ReferenceCard(Card):
        pass

    bound = State("head")

    def build(label, button, edit, spacer, row, card):
        return Card(
            row(label(bound, text_color="#112233"), button("Go", text_color="#445566",
                background="#778899"), spacer(width="8dp"), spacing="2dp"),
            label("footer", text_color="#AABBCC"), padding="6dp", radius="10dp",
            card_color="#F0F1F2", stroke_color="#334455", stroke_width="2dp",
            spacing="3dp", width="220dp", key="nested-card",
        )

    def row_pair(row, label, edit):
        return row(label("label", width="40dp", text_color="#123456"),
                   edit("value", hint="hint", width="80dp"), label("tail"),
                   padding="5dp", spacing="4dp", width="200dp")

    nested = Column(
        build(Text, Button, Input, Spacer, Row, Card),
        row_pair(Row, Text, Input), key="nested-root",
    )
    reference = Column(
        build(ReferenceText, ReferenceButton, ReferenceInput, ReferenceSpacer,
              ReferenceRow, ReferenceCard),
        row_pair(ReferenceRow, ReferenceText, ReferenceInput),
    )
    nested._mount_tree()
    reference._mount_tree()
    snap = stats()["nested_batch"]
    check("nested_batch_counters", snap["calls"] >= 1 and snap["roots"] >= 2
          and snap["nodes"] >= 10, nested=snap)

    def facts(widget):
        def read():
            view = widget._view
            lp = view.getLayoutParams()
            name = type(widget).__name__.replace("Reference", "")
            name = {"Text": "TextView", "Input": "EditText"}.get(name, name)
            fill = None
            if name == "Card":
                fill = int(view.getBackground().getColor().getDefaultColor()) & 0xffffffff
            elif name == "Button":
                fill = int(view.getBackground().getColor()) & 0xffffffff
            facts = {
                "type": name,
                "text": str(view.getText()) if hasattr(view, "getText") else None,
                "hint": str(view.getHint()) if hasattr(view, "getHint") else None,
                "color": (int(view.getCurrentTextColor()) & 0xffffffff)
                         if hasattr(view, "getCurrentTextColor") else None,
                "fill": fill,
                "padding": (int(view.getPaddingLeft()), int(view.getPaddingTop()),
                            int(view.getPaddingRight()), int(view.getPaddingBottom())),
                "lp": (None if lp is None else
                       (int(lp.width), int(lp.height), int(lp.leftMargin),
                        int(lp.topMargin), int(lp.rightMargin), int(lp.bottomMargin))),
                "orientation": int(view.getOrientation()) if hasattr(view, "getOrientation") else None,
                "radius": float(view.getBackground().getCornerRadius())
                          if type(widget).__name__.endswith("Card") else None,
            }
            return facts
        return host.run_sync(read)

    def tree_diffs(left, right, path="root"):
        found = []
        left_facts, right_facts = facts(left), facts(right)
        if left_facts != right_facts:
            found.append({"path": path, "fast": left_facts, "slow": right_facts})
        if len(left._children) != len(right._children):
            found.append({"path": path, "child_count": (len(left._children), len(right._children))})
        for index, (a, b) in enumerate(zip(left._children, right._children)):
            found.extend(tree_diffs(a, b, "%s/%d" % (path, index)))
        return found

    diffs = tree_diffs(nested, reference)
    check("nested_batch_parity", not diffs, diffs=diffs[:3])
    card = nested._children[0]
    inner = card._children[0]
    check("nested_spacing_margins", host.run_sync(lambda:
          inner._view.getLayoutParams().topMargin == 0
          and card._children[1]._view.getLayoutParams().topMargin == dp(3)
          and inner._children[0]._view.getLayoutParams().leftMargin == 0
          and inner._children[1]._view.getLayoutParams().leftMargin == dp(2)
          and inner._children[2]._view.getLayoutParams().leftMargin == dp(2)))
    state_text = inner._children[0]
    bound.set("updated")
    host.sync()
    check("nested_reactive", host.run_sync(lambda: str(state_text._view.getText()) == "updated"))
    card.set_prop("radius", "14dp")
    card.set_prop("padding", "9dp")
    state_text.set_prop("text_color", "#010203")
    host.sync()
    check("nested_dynamic_update", host.run_sync(lambda:
          float(card._view.getBackground().getCornerRadius()) == float(dp(14))
          and int(card._view.getPaddingLeft()) == dp(9)
          and (int(state_text._view.getCurrentTextColor()) & 0xffffffff) == 0xff010203))
    fallback_before = stats()["nested_batch"]["calls"]
    fallback = Column(Card(Text("weighted", weight=1)))
    fallback._mount_tree()
    check("nested_fallback", stats()["nested_batch"]["calls"] == fallback_before
          and host.run_sync(lambda: float(fallback._children[0]._children[0]._view.getLayoutParams().weight) == 1.0))

    def rollback_tree():
        count = nested._view.getChildCount()
        specs = [0, -1, -2, -2, -16777216] + [0] * 10 + [99, -1, -2, -2, -16777216] + [0] * 10
        try:
            _ViewFactory.appendTree(nested._view, jint_array(specs),
                                    jobject_array(["first", None, None, None], "java.lang.String"),
                                    jint(0))
        except Exception:
            return nested._view.getChildCount() == count
        return False

    check("nested_rollback", host.run_sync(rollback_tree))
    nested._dispose_subtree()
    reference._dispose_subtree()
    fallback._dispose_subtree()
    check("nested_release", not bound._subs and get_widget_by_key(card._key) is None)


def exercise_rows(host):
    class Broken(Text):
        def _after_build_main(self):
            raise ValueError("test mount failure")

    def factory(item):
        if item is None:
            return None
        if item == "broken":
            return Broken(item, key="row-a")
        return Text(item, key="row-" + item)

    def contents():
        return host.run_sync(lambda: [
            (str(rows.view.getChildAt(i).getText()),
             rows.view.getChildAt(i).getLayoutParams().topMargin)
            for i in range(rows.view.getChildCount())
        ])

    items = State([None, "a", "b", "c"])
    empty = Text("empty")
    rows = For(items, factory, key=lambda item: item, empty=empty, spacing="2dp")
    rows._mount_tree()
    original = list(rows._children)
    items.set(["c", "a", "b"])
    check("for_reorder", contents() == [("c", 0), ("a", dp(2)), ("b", dp(2))]
          and rows._children == [original[2], original[0], original[1]])
    items.set(["a", "d", "b"])
    check("for_replace", original[2]._disposed and rows._children[0] is original[0]
          and contents() == [("a", 0), ("d", dp(2)), ("b", dp(2))])
    try:
        rows._rebuild(["new", "broken"])
    except ValueError:
        pass
    check("for_rollback", contents() == [("a", 0), ("d", dp(2)), ("b", dp(2))]
          and get_widget_by_key("row-a") is original[0] and get_widget_by_key("row-new") is None)
    items.set([])
    items.set(["a"])
    items.set([])
    check("for_repeat_empty", contents() == [("empty", 0)])
    rows._dispose_subtree()
    check("for_cleanup", empty._disposed and not items._subs)

    # A fresh text suffix can use one native append. Check old identities,
    # spacing, key registration and rollback through the same path.
    items = State(["first"])
    rows = For(items, factory, key=lambda x: x, spacing="2dp")
    rows._mount_tree()
    first = rows._children[0]
    names = [str(i) for i in range(10)]
    start = stats()["text_batch"]["calls"]
    items.set(["first", *names])
    check("for_batch_append", rows._children[0] is first
          and contents() == [("first", 0)] + [(n, dp(2)) for n in names]
          and stats()["text_batch"]["calls"] == start + 1)
    items.set(["first"])
    check("for_trim_suffix", rows._children == [first] and contents() == [("first", 0)]
          and all(get_widget_by_key("row-" + n) is None for n in names))
    items.set(names)
    check("for_batch_replace", first._disposed and contents()[0] == ("0", 0)
          and stats()["text_batch"]["calls"] == start + 2)
    previous = contents()
    old = rows._children[:]
    rows._factory = lambda n: Text(n, width="bad-dimension", key="row-" + n)
    failed = False
    try:
        rows._rebuild(["bad" + n for n in names])
    except ValueError:
        failed = True
    check("for_batch_rollback", failed and rows._children == old and contents() == previous
          and all(get_widget_by_key("row-" + n) is w for n, w in zip(names, old)))
    items.set([])
    check("for_clear_suffix", not contents() and all(w._disposed for w in old))
    rows._dispose_subtree()

    repeated = State([1, 1, 2])
    rows = For(repeated, lambda v: Text(str(v)), key=lambda value, index: value)
    rows._mount_tree()
    originals = list(rows._children)
    repeated.set([1, 2])
    check("for_duplicate_key", rows._children == [originals[0], originals[2]]
          and originals[1]._disposed)
    rows._dispose_subtree()


def exercise_structure_order(host):
    from wumin.ui import Show

    flag, items = State(True), State([])
    show = Show(flag, Text("visible"))
    rows = For(items, Text)
    text = Text("init")
    parent = Column(show, rows, text)
    parent._mount_tree()

    def read_all():
        labels = [str(rows.view.getChildAt(i).getText())
                  for i in range(rows.view.getChildCount())]
        return int(show.view.getVisibility()), labels, str(text.view.getText())

    def closed():
        with batch():
            flag.set(False)
            items.set(["a"])
            text.text("closed")
        return host.run_sync(read_all)

    def sequential():
        with batch():
            items.set(["b"])
        items.set(["c"])
        return host.run_sync(read_all)

    def inline():
        with batch():
            host.post(lambda: text.text("callback"))
            text.text("tail")
            return host.run_sync(read_all)

    try:
        during = host.run_sync(closed)
        check("closed_mixed_batch", during == host.run_sync(read_all) == (8, ["a"], "closed"),
              during=during)
        during = host.run_sync(sequential)
        check("direct_after_deferred_for", during == host.run_sync(read_all)
              and during[1] == rows._item_values == items.get() == ["c"], during=during)
        during = host.run_sync(inline)
        check("inline_callback_read", during == host.run_sync(read_all)
              and during[2] == text.get_prop("text") == "callback", during=during)
        seen = []
        with batch():
            items.set(["first"])
            flag.set(True)
            host.post(lambda: seen.append(read_all()))
            items.set(["last"])
            flag.set(False)
        end = host.run_sync(read_all)
        check("structure_callback_boundary", seen == [(0, ["first"], "callback")]
              and end == (8, ["last"], "callback"), seen=seen, end=end)
    finally:
        parent._dispose_subtree()


def exercise_host_order(host):
    import threading

    text = Text("init")
    text._mount_tree()

    def read_text():
        return str(text.view.getText())

    def batch_read():
        text.text("first")
        with batch():
            text.text("second")
        return host.run_sync(read_text)

    check("closed_batch_main_read", host.run_sync(batch_read) == "second")
    reached = threading.Event()
    seen = []

    def barrier():
        worker = threading.Thread(target=lambda: text.text("future"))
        worker.start()
        worker.join(1)
        seen.append(host.run_sync(read_text))
        reached.set()

    with batch():
        text.text("before")
        host.post(barrier)
        text.text("after")
    check("nested_read_does_not_steal_writes", reached.wait(2) and seen == ["before"]
          and host.run_sync(read_text) == text.get_prop("text") == "future", seen=seen)

    other = Text("empty")
    other._mount_tree()
    for mode in ("plain", "closed", "inline"):
        host.run_sync(lambda: other.view.setText("empty"))

        def contend():
            def publish():
                text.text("external")
                other.text("deferred")

            worker = threading.Thread(target=publish)
            worker.start()
            worker.join(1)
            if worker.is_alive():
                raise RuntimeError("contended writer did not finish")
            if mode == "plain":
                text.text(mode)
            else:
                with batch():
                    text.text(mode)
                    if mode == "inline":
                        return host.run_sync(read_text), str(other.view.getText())
            return host.run_sync(read_text), str(other.view.getText())

        during = host.run_sync(contend)
        after = host.run_sync(lambda: (read_text(), str(other.view.getText())))
        check("contended_read_" + mode, during == (mode, "empty") and after == (mode, "deferred")
              and text.get_prop("text") == mode, during=during, after=after)
    other._dispose_subtree()

    def block_main():
        def worker():
            try:
                host.run_sync(lambda: seen.append("late"), timeout=0)
            except TimeoutError:
                seen.append("timeout")

        thread = threading.Thread(target=worker)
        thread.start()
        thread.join(1)

    seen.clear()
    host.run_sync(block_main)
    host.sync()
    check("timeout_drops_unstarted_work", seen == ["timeout"], seen=seen)
    text._dispose_subtree()


def read():
    return str(label.view.getText())


def exercise():
    host = get_host()
    try:
        # Keep a real main-thread action between writes to the same property.
        sequence = []
        with batch():
            count.set(10)
            host.post(lambda: sequence.append(read()))
            with batch():
                count.set(20)
                sequence.append(host.run_sync(read, timeout=1))
            count.set(30)
        sequence.append(host.run_sync(read))
        check("ordered_nested_batch", sequence == ["10", "20", "30"], values=sequence)

        def on_main():
            with batch():
                count.set(40)
                return host.run_sync(read)
        check("inline_batch_barrier", host.run_sync(on_main) == "40")

        label.writes = 0
        started = time.perf_counter()
        for i in range(2000):
            count.set(i)
        value = host.run_sync(read)
        elapsed = round(1000 * (time.perf_counter() - started), 1)
        check("coalesced_burst", value == "1999" and 0 < label.writes < 2000,
              writes=label.writes, elapsed_ms=elapsed)

        # A property-only burst must reach the view without a read or sync.
        label.writes = 0
        count.set(2001)
        deadline = time.monotonic() + 1.0
        while not label.writes and time.monotonic() < deadline:
            time.sleep(0.01)
        check("automatic_frame", label.writes == 1 and host.run_sync(read) == "2001")

        source = State("bound")
        rebound = Text("old")
        rebound.set_prop("text", source)
        app._root.add(rebound)
        check("pre_mount_binding", host.run_sync(lambda: str(rebound.view.getText())) == "bound")
        for _ in range(50):
            rebound.set_prop("text", lambda: source.get())
        check("one_dependency", len(source._subs) == 1 and len(rebound._computed) == 1)
        rebound.set_prop("text", "fixed")
        source.set("stale")
        check("detached_dependency", not source._subs and not rebound._computed
              and host.run_sync(lambda: str(rebound.view.getText())) == "fixed")

        class Custom(Text):
            def _after_build_main(self):
                self._view.setText("custom")

        def labels():
            return [Text(str(i), width="32dp", text_color="#336699", text_size="13sp")
                    for i in range(9)]

        first = labels()
        first[1].set_prop("text", source)
        custom = Custom("original")
        clickable = Text("click", on_click=lambda: None)
        parent = Column(*first, custom, clickable, *labels(), spacing="3dp")
        parent._mount_tree()
        source.set("changed")
        def inspect():
            v = first[1].view
            return (parent.view.getChildCount() == 20
                    and str(v.getText()) == "changed"
                    and get_widget_by_key(first[1]._key) is first[1]
                    and v.getLayoutParams().width == dp(32)
                    and v.getLayoutParams().topMargin == dp(3)
                    and first[0].view.getLayoutParams().topMargin == 0
                    and (v.getCurrentTextColor() & 0xffffffff) == 0xff336699
                    and str(parent.view.getChildAt(9).getText()) == "custom"
                    and clickable.view.hasOnClickListeners()
                    and str(parent.view.getChildAt(19).getText()) == "8")
        check("mixed_label_runs", host.run_sync(inspect))
        parent._dispose_subtree()
        check("batch_disposal", not source._subs and get_widget_by_key(first[1]._key) is None)

        row = Row(Text("prefix"), spacing="2dp")
        row._mount_tree()
        extra = labels()
        row.add_all(extra)
        check("dynamic_row", host.run_sync(lambda: row.view.getChildCount() == 10
              and extra[0].view.getLayoutParams().leftMargin == dp(2)))
        row._dispose_subtree()
        exercise_rows(host)
        exercise_batches(host)
        exercise_extended_updates(host)
        exercise_reactive_batches(host)
        exercise_nested_batches(host)
        exercise_batch_boundaries(host)
        exercise_host_order(host)
        exercise_structure_order(host)
    except Exception:
        check("exception", False, error=traceback.format_exc())
    finally:
        app.stop()


app.on_create(lambda: app.delay(0.3, exercise))
app.run()
with open("/sdcard/PYScripts/ui_suite_updates.json", "w", encoding="utf-8") as out:
    json.dump(results, out, ensure_ascii=False)
