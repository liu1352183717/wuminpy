"""Startup benchmark page for the rebuilt Wumin UI framework.

Configuration is read from /sdcard/PYScripts/ui_startup_cfg.json:
    {"mode": "progressive", "scene": "texts", "run": 0, "budget_ms": 8.0}

Each run appends one JSON line to /sdcard/PYScripts/ui_startup_runs.jsonl with
stage timestamps (ms since App creation) and progressive mount statistics.
The scene is built lazily inside the @app builder so root construction time is
included in the measured "prepare"/"attach"/"mount_done" stages.
"""

import time

SCRIPT_ENTRY_MS = time.time_ns() / 1e6

import json
import sys

_TRACK_IMPORTS = ("traceback", "inspect", "dataclasses", "typing", "asyncio")
_BEFORE_UI = [name for name in _TRACK_IMPORTS if name in sys.modules]
IMPORT_START = time.perf_counter()
from wumin.ui import App, Button, Card, Column, Input, Row, Spacer, Text, launch, sleep
IMPORT_MS = (time.perf_counter() - IMPORT_START) * 1000
_AFTER_UI = [name for name in _TRACK_IMPORTS if name in sys.modules]

CFG_PATH = "/sdcard/PYScripts/ui_startup_cfg.json"
OUT_PATH = "/sdcard/PYScripts/ui_startup_runs.jsonl"


def _read_cfg():
    try:
        with open(CFG_PATH, "r", encoding="utf-8") as f:
            return json.load(f)
    except Exception as exc:
        return {"mode": "progressive", "scene": "texts", "run": -1, "cfg_error": str(exc)}


_CFG = _read_cfg()
MODE = _CFG.get("mode", "progressive")
SCENE = _CFG.get("scene", "texts")
RUN = _CFG.get("run", -1)
BUDGET = float(_CFG.get("budget_ms", 8.0))
ASYNC_PROBE = _CFG.get("async_probe", False)
BUILD_TRACE = []
MEASURE_VIEWPORT = SCENE in ("scroll_form", "lazy_form", "batch_form", "auto_form")


def _build_scrollable():
    from wumin.ui import LazyColumn, Scroll
    global viewport, content
    trace = {"scene": SCENE, "rows_built": 0}
    BUILD_TRACE.append(trace)

    def row(i):
        trace["rows_built"] += 1
        return Row(Text("Field %d" % i), Input("", hint="value", width="120dp"), padding="4dp")

    items = list(range(60))
    if SCENE != "scroll_form":
        content = viewport = LazyColumn(items, row, key=lambda i: i, retain_inputs=True,
                                        initial_batch=("auto" if SCENE == "auto_form" else
                                                       3 if SCENE == "batch_form" else 0),
                                        height=0, weight=1)
    else:
        content = Column(*(row(i) for i in items))
        viewport = Scroll(content, height=0, weight=1)
    return Column(Text("Form"), viewport, height="match")


def _build_texts():
    t0 = time.perf_counter()
    items = [Text("row-%d" % i) for i in range(300)]
    t1 = time.perf_counter()
    root = Column(Text("loading"), *items)
    t2 = time.perf_counter()
    BUILD_TRACE.append({
        "scene": "texts",
        "items_ms": round((t1 - t0) * 1000.0, 3),
        "container_ms": round((t2 - t1) * 1000.0, 3),
        "widgets": len(items) + 2,
    })
    return root


def _build_form():
    t0 = time.perf_counter()
    items = []
    for i in range(60):
        items.append(
            Row(
                Text("Field %d" % i),
                Input("", hint="value", width="120dp"),
                padding="4dp",
            )
        )
    root = Column(Text("Form"), *items)
    BUILD_TRACE.append({
        "scene": "form",
        "build_ms": round((time.perf_counter() - t0) * 1000.0, 3),
        "widgets": len(items) * 3 + 2,
    })
    return root


def _build_mixed():
    t0 = time.perf_counter()
    items = [Text("Mixed")]
    for i in range(30):
        items.append(
            Card(
                Row(Text("Card %d" % i), Button("Open"), Spacer(width="8dp")),
                padding="8dp",
            )
        )
    root = Column(*items)
    BUILD_TRACE.append({
        "scene": "mixed",
        "build_ms": round((time.perf_counter() - t0) * 1000.0, 3),
        "widgets": (len(items) - 1) * 5 + 2,
    })
    return root


def _build():
    if MEASURE_VIEWPORT:
        return _build_scrollable()
    if SCENE == "form":
        return _build_form()
    if SCENE == "mixed":
        return _build_mixed()
    return _build_texts()


if MEASURE_VIEWPORT:
    from wumin.bridge import JavaClass
    from wumin.proxy import JavaProxyMeta

    class _ViewportDraw(JavaClass("android.view.ViewTreeObserver$OnDrawListener"), metaclass=JavaProxyMeta):
        def onDraw(self):
            if "viewport_ready" in app._timings or content._view is None:
                return
            height = int(viewport._view.getHeight())
            count = int(content._view.getChildCount())
            if height <= 0 or not count:
                return
            last = content._view.getChildAt(count - 1)
            if int(last.getBottom()) >= height and int(last.getChildCount()) >= (
                    2 if SCENE == "scroll_form" else 1):
                app._mark("viewport_ready")
                BUILD_TRACE[0].update(rows_at_fill=count, viewport_px=height)

    listener = _ViewportDraw()

    class _BenchApp(App):
        _previous_ns = None
        _max_gap_ns = 0
        _viewport_gap_ms = None

        def _schedule_first_frame(self, host):
            super()._schedule_first_frame(host)
            self.root._view.getViewTreeObserver().addOnDrawListener(listener)
            host.post_frame(self._sample_viewport)

        def _sample_viewport(self):
            # RecyclerView can still be filling rows after mount_done.
            now = self.host.frame_time_ns
            if self._previous_ns is not None:
                self._max_gap_ns = max(self._max_gap_ns, now - self._previous_ns)
            self._previous_ns = now
            if "viewport_ready" in self._timings:
                self._viewport_gap_ms = self._max_gap_ns / 1e6
            else:
                self.host.post_frame(self._sample_viewport)
else:
    _BenchApp = App


APP_ENTRY_MS = time.time_ns() / 1e6
app = _BenchApp(
    title="Startup Bench",
    measure_startup=True,
    progressive=(MODE != "sync"),
    adaptive_mount=(MODE == "adaptive"),
    mount_budget_ms=BUDGET,
)


def _report():
    try:
        t = app.startup_timings()
        payload = {
            "run": RUN,
            "scene": SCENE,
            "mode": MODE,
            "budget_ms": BUDGET,
            "async_probe": ASYNC_PROBE,
            "cfg_error": _CFG.get("cfg_error"),
            "timestamp": time.time(),
            "script_entry_ms": SCRIPT_ENTRY_MS,
            "app_entry_ms": APP_ENTRY_MS,
            "ui_import_ms": IMPORT_MS,
            "imports_before_ui": _BEFORE_UI,
            "imports_after_ui": _AFTER_UI,
            "imports_at_report": [name for name in _TRACK_IMPORTS if name in sys.modules],
            "build_trace": list(BUILD_TRACE),
        }
        payload.update(t)
        if t.get("mount_error") or not t.get("frame_stats", {}).get("complete"):
            payload["error"] = t.get("mount_error") or "startup measurement incomplete"
        if MEASURE_VIEWPORT:
            app.host.run_sync(lambda: app.root._view.getViewTreeObserver().removeOnDrawListener(listener))
            if app._viewport_gap_ms is None:
                payload["error"] = payload.get("error") or "viewport never filled"
            else:
                payload["frame_stats"]["viewport_max_gap_ms"] = app._viewport_gap_ms
        with open(OUT_PATH, "a", encoding="utf-8") as f:
            f.write(json.dumps(payload, ensure_ascii=False) + "\n")
        print("STARTUP_RUN " + json.dumps(payload, ensure_ascii=False))
    except Exception:
        import traceback
        traceback.print_exc()
    finally:
        try:
            app.stop()
        except Exception:
            import traceback
            traceback.print_exc()


@app
def page():
    return _build()


@app.on_create
def _on_create():
    deadline = time.monotonic() + 10.0

    def complete():
        probe = app._startup_probe
        filled = not MEASURE_VIEWPORT or app._viewport_gap_ms is not None
        job = app._mount_job
        return (time.monotonic() >= deadline or (job is not None and job.error is not None)
                or (filled and probe is not None and probe.complete))

    def poll_frame():
        if complete() or not app.host.post_frame(poll_frame):
            app.host.post_callback(_report)

    async def waiter():
        while not complete():
            await sleep(0.05)
        _report()

    # The measurement itself must not create an event loop in synchronous apps.
    if ASYNC_PROBE:
        launch(waiter())
    elif not app.host.post_frame(poll_frame):
        app.host.post_callback(_report)


app.run()
