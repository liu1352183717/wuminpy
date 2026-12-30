"""Measure eager versus explicit-batch reactive propagation inside a UI process."""
import json
import statistics
import time
import traceback

from wumin.ui import App, Column, Computed, State, Text, batch

BURST = 800
WIDGETS = 80
ROUNDS = 6
WARMUP = 2

graph_source = State(0)
graph_calls = {"left": 0, "right": 0, "total": 0}


def left_fn():
    graph_calls["left"] += 1
    return graph_source() * 2


def right_fn():
    graph_calls["right"] += 1
    return graph_source() * 3


def total_fn():
    graph_calls["total"] += 1
    return left() + right()


left = Computed(left_fn)
right = Computed(right_fn)
graph_total = Computed(total_fn)
graph_direct = []
graph_changes = []
graph_source.subscribe(graph_direct.append)
graph_total.subscribe(graph_changes.append)

ui_source = State(0)
ui_double = Computed(lambda: ui_source() * 2)
labels = [Text(ui_double, text_color="#112233") for _ in range(WIDGETS)]
app = App(Column(*labels), progressive=False)
result = {}


def exercise():
    graph_ms, graph_evals, graph_notifies = [], [], []
    ui_ms = []
    try:
        for round_index in range(ROUNDS):
            graph_source.set(0)
            ui_source.set(0)
            app.host.sync()
            before_calls = dict(graph_calls)
            graph_direct.clear()
            graph_changes.clear()
            started = time.perf_counter_ns()
            with batch():
                for value in range(1, BURST + 1):
                    graph_source.set(value)
            graph_ms.append(round((time.perf_counter_ns() - started) / 1e6, 3))
            graph_evals.append({k: graph_calls[k] - before_calls[k] for k in before_calls})
            graph_notifies.append([len(graph_direct), len(graph_changes)])

            app.host.sync()
            started = time.perf_counter_ns()
            with batch():
                for value in range(1, BURST + 1):
                    ui_source.set(value)
            app.host.sync()
            ui_ms.append(round((time.perf_counter_ns() - started) / 1e6, 3))
            assert app.host.run_sync(lambda: str(labels[-1].view.getText())) == str(BURST * 2)
        graph_median = statistics.median(graph_ms[WARMUP:])
        result.update({
            "burst": BURST,
            "widgets": WIDGETS,
            "rounds": ROUNDS,
            "warmup": WARMUP,
            "graph_ms": graph_ms,
            "graph_median_ms": graph_median,
            "graph_evals_last": graph_evals[-1],
            "graph_notifies_last": graph_notifies[-1],
            "ui_ms": ui_ms,
            "ui_median_ms": statistics.median(ui_ms[WARMUP:]),
            "ui_text": app.host.run_sync(lambda: str(labels[-1].view.getText())),
        })
    except BaseException:
        result["error"] = traceback.format_exc()
    finally:
        try:
            print(json.dumps(result))
            with open("/sdcard/PYScripts/ui_reactivity_bench.json", "w", encoding="utf-8") as out:
                json.dump(result, out, ensure_ascii=False)
        finally:
            app.stop()


app.on_create(lambda: app.delay(.25, exercise))
app.run()
