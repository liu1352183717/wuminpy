"""Time keyed For updates on a detached native container, excluding layout/draw."""
import json
import statistics
import time
import traceback

from wumin.ui import App, For, State, Text

app = App(Text("For update benchmark"))
result = {"samples_ms": {}, "warmup": 2}


def exercise():
    try:
        for _ in range(8):
            items = State([])
            rows = For(items, lambda n: Text(str(n)), key=lambda n: n)
            rows._mount_tree()
            try:
                for name, values in (
                    ("load", list(range(200))),
                    ("append", list(range(250))),
                    ("trim", list(range(200))),
                    ("replace", list(range(300, 500))),
                    ("edit", [*range(300, 400), -1, *range(401, 500)]),
                    ("clear", []),
                ):
                    start = time.perf_counter_ns()
                    items.set(values)
                    elapsed = (time.perf_counter_ns() - start) / 1e6
                    result["samples_ms"].setdefault(name, []).append(round(elapsed, 3))

                    def verify():
                        assert rows.view.getChildCount() == len(values), name
                        if values:
                            for i in (0, 100, len(values) - 1):
                                assert str(rows.view.getChildAt(i).getText()) == str(values[i]), name

                    app.host.run_sync(verify)
                    assert rows._item_values == values, name
            finally:
                rows._dispose_subtree()
            time.sleep(.02)
        result["median_ms"] = {
            k: round(statistics.median(v[result["warmup"]:]), 3)
            for k, v in result["samples_ms"].items()
        }
    except BaseException:
        result["error"] = traceback.format_exc()
    finally:
        app.stop()


app.on_create(lambda: app.delay(.25, exercise))
app.run()
with open("/sdcard/PYScripts/ui_for_bench.json", "w", encoding="utf-8") as out:
    json.dump(result, out)
