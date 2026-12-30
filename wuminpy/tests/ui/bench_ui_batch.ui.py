"""Run inside a UI process. Measure construction separately from Android layout/draw."""
import json
import statistics
import time
import traceback

from wumin.ui import App, Button, Card, Column, Input, Row, Spacer, Text, batch, stats

app = App(Text("UI mount and setter measurement"))
# Set to True to verify bool visibility stays on the same bulk setter path.
BOOL_VISIBILITY = False
result = {}
CASES = {
    "form": lambda: Column(*[Row(Text("Field %s" % i), Input("", hint="value", width="120dp"),
                                 padding="4dp") for i in range(30)]),
    "mixed": lambda: Column(*[Card(Row(Text("item"), Button("Open"), Spacer(width="8dp")),
                                   padding="8dp") for _ in range(20)]),
    "text": lambda: Column(*[Text("abc") for _ in range(200)]),
    "input": lambda: Column(*[Input("test", hint="value") for _ in range(30)]),
}


def measure(key, fn):
    start = time.perf_counter_ns()
    fn()
    result.setdefault(key, []).append(round((time.perf_counter_ns() - start) / 1e6, 3))


def exercise():
    try:
        for _ in range(8):
            for key, make in CASES.items():
                root = make()
                root._prepare_tree()
                try:
                    app.host.run_sync(lambda: measure(key, lambda: root._build_tree_main(None)))
                    if key == "text":
                        def update():
                            with batch():
                                for index, widget in enumerate(root._children):
                                    widget.set_prop("text", str(index))
                                    widget.set_prop("text_color", "#009688")
                            app.host.run_sync(lambda: None)

                        measure("update", update)
                        assert app.host.run_sync(lambda: str(root._children[-1].view.getText())) == "199"

                        def update_extended():
                            with batch():
                                for index, widget in enumerate(root._children):
                                    widget.set_prop("background", "#009688" if index % 2 else "#336699")
                                    widget.set_prop("alpha", 1.0)
                                    widget.set_prop("visibility", index % 2 == 0 if BOOL_VISIBILITY else "visible")
                                    widget.set_prop("padding", "4dp")
                                    widget.set_prop("width", "120dp")
                                    widget.set_prop("height", "32dp")
                                    widget.set_prop("margin", "2dp")
                            app.host.run_sync(lambda: None)

                        measure("update_extended", update_extended)
                        assert app.host.run_sync(lambda:
                            float(root._children[-1].view.getAlpha()) == 1.0
                            and int(root._children[-1].view.getLayoutParams().height) > 0
                            and int(root._children[-1].view.getVisibility()) == (8 if BOOL_VISIBILITY else 0))
                finally:
                    root._dispose_subtree()
                time.sleep(.015)
        result["median_ms"] = {key: round(statistics.median(values[2:]), 3)
                               for key, values in result.items()}
        result["bool_visibility"] = BOOL_VISIBILITY
        result["stats"] = stats()
    except BaseException:
        result["error"] = traceback.format_exc()
    finally:
        try:
            print(json.dumps(result))
            with open("/sdcard/PYScripts/ui_batch_bench.json", "w", encoding="utf-8") as output:
                json.dump(result, output)
        finally:
            app.stop()


app.on_create(lambda: app.delay(.25, exercise))
app.run()
