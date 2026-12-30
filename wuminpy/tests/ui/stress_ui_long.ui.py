"""Long-running stability/stress driver for the wumin.ui core.

Config: /sdcard/PYScripts/ui_stress_cfg.json {"seconds": 120}
Result: /sdcard/PYScripts/ui_stress_result.json

The script cycles page push/back, list mutation, state updates and theme
switches on the UI thread, sampling Python/heap/diagnostic counters. External
drivers may send HOME/start, rotation and rapid relaunch while it runs.
"""
import gc
import json
import os
import time
import traceback

from wumin.ui import (
    App,
    Column,
    For,
    Page,
    Router,
    State,
    Text,
    Theme,
    Widget,
    get_host,
    get_widget_by_key,
    set_theme,
    diag_get,
)

CFG_PATH = "/sdcard/PYScripts/ui_stress_cfg.json"
RESULT_PATH = "/sdcard/PYScripts/ui_stress_result.json"

try:
    with open(CFG_PATH, "r", encoding="utf-8") as f:
        CFG = json.load(f)
except Exception:
    CFG = {}

DURATION = float(CFG.get("seconds", 120))

items = State([("row-%d" % i, "v0") for i in range(120)])


def build_detail(params):
    key = params["id"]
    return Page(Text("detail-" + str(key)), on_destroy=lambda: None)


def build_list(params):
    rows = For(
        items,
        lambda item: Text(item[1], key="r-" + item[0]),
        key=lambda item: item[0],
    )
    return Page(Column(Text("list"), rows))


routes = {"/home": build_list, "/detail": build_detail}
router = Router(routes, initial="/home")


def _proc_stats():
    out = {}
    try:
        with open("/proc/self/status", "r") as f:
            for line in f:
                if line.startswith("VmRSS:"):
                    out["rss_kb"] = int(line.split()[1])
                elif line.startswith("Threads:"):
                    out["threads"] = int(line.split()[1])
    except Exception as exc:
        out["proc_error"] = repr(exc)
    try:
        out["fds"] = len(os.listdir("/proc/self/fd"))
    except Exception as exc:
        out["fd_error"] = repr(exc)
    return out


def _sample():
    gc.collect()
    widgets = sum(1 for o in gc.get_objects() if issubclass(type(o), Widget))
    data = {
        "t": round(time.perf_counter() - started, 2),
        "gc_objects": len(gc.get_objects()),
        "widgets": widgets,
        "diag": diag_get(),
    }
    data.update(_proc_stats())
    return data


async def drive():
    global started
    from wumin.ui import sleep

    host = get_host()
    router = app.router
    home = router.current
    errors = []
    samples = []
    cycles = 0
    refreshes = 0
    started = time.perf_counter()
    next_sample = 0.0
    while time.perf_counter() - started < DURATION:
        try:
            handle = router.push("/detail", {"id": cycles})
            host.sync()
            if cycles % 7 == 0:
                cur = list(items.get())
                index = cycles % len(cur)
                # Never mutate a row shared with the previous State snapshot.
                value = "v%d" % (cycles + 1)
                cur[index] = (cur[index][0], value)
                items.set(cur)
                row = get_widget_by_key("r-" + cur[index][0])
                actual = host.run_sync(lambda: str(row.view.getText()))
                if actual != value:
                    raise AssertionError("stale row %d: %r != %r" % (index, actual, value))
                refreshes += 1
            if cycles % 9 == 0:
                set_theme(Theme(mode="dark" if (cycles // 9) % 2 == 0 else "light"))
                host.sync()
            router.back()
            host.sync()
            if not handle.is_done() or router.current is not home or router.stack_depth != 1:
                raise AssertionError("route did not return to the original page")
            cycles += 1
        except Exception:
            errors.append(traceback.format_exc())
            if len(errors) > 10:
                break
        now = time.perf_counter() - started
        if now >= next_sample:
            # Do not count every previous diagnostic dictionary as live app
            # objects in the next GC sample. Strings are not tracked by GC.
            samples.append(json.dumps(_sample()))
            next_sample = now + 5.0
        await sleep(0.002)
    return {"cycles": cycles, "refreshes": refreshes, "errors": errors,
            "samples": [json.loads(sample) for sample in samples]}


app = App(router)


def finish(result):
    payload = dict(
        duration_seconds=DURATION,
        cycles=result["cycles"],
        refreshes=result.get("refreshes", 0),
        errors=result["errors"],
        samples=result["samples"],
    )
    with open(RESULT_PATH, "w", encoding="utf-8") as out:
        json.dump(payload, out, ensure_ascii=False)
    app.stop()


def start():
    async def run():
        try:
            result = await drive()
        except Exception:
            result = {"cycles": 0, "errors": [traceback.format_exc()], "samples": []}
        finish(result)

    app.launch(run)


app.on_create(start)
app.run()
