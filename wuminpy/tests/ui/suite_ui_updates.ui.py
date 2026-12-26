"""Device regressions for ordered writes, reactive bindings and label construction."""
import json
import time
import traceback

from wumin.ui import App, Column, For, Row, State, Text, batch, dp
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

    repeated = State([1, 1, 2])
    rows = For(repeated, lambda v: Text(str(v)), key=lambda value, index: value)
    rows._mount_tree()
    originals = list(rows._children)
    repeated.set([1, 2])
    check("for_duplicate_key", rows._children == [originals[0], originals[2]]
          and originals[1]._disposed)
    rows._dispose_subtree()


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
    except Exception:
        check("exception", False, error=traceback.format_exc())
    finally:
        app.stop()


app.on_create(lambda: app.delay(0.3, exercise))
app.run()
with open("/sdcard/PYScripts/ui_suite_updates.json", "w", encoding="utf-8") as out:
    json.dump(results, out, ensure_ascii=False)
