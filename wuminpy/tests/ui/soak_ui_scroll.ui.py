# -*- coding: utf-8 -*-
"""Long-running 10k-row LazyColumn scroll soak with periodic memory samples.

Config: /sdcard/PYScripts/ui_soak_scroll_cfg.json {"seconds": 1800, "items": 10000}
Result: /sdcard/PYScripts/ui_soak_scroll_result.json
"""
import gc
import json
import os
import time
import traceback

from wumin.ui import App, LazyColumn, Page, State, Text, diag_get, get_host, sleep
from wumin.jtypes import jint

CFG_PATH = "/sdcard/PYScripts/ui_soak_scroll_cfg.json"
RESULT_PATH = "/sdcard/PYScripts/ui_soak_scroll_result.json"

try:
    with open(CFG_PATH, "r", encoding="utf-8") as f:
        CFG = json.load(f)
except Exception:
    CFG = {}

DURATION = float(CFG.get("seconds", 1800))
ITEM_COUNT = int(CFG.get("items", 10000))
SAMPLE_INTERVAL = float(CFG.get("sample_interval", 30.0))

items = State([(i, "item-%d" % i, "subtitle %d" % i) for i in range(ITEM_COUNT)])


def build_root():
    lazy = LazyColumn(
        items,
        lambda item: Text("%s  %s" % (item[1], item[2])),
        key=lambda item: item[0],
        initial_batch="auto",
        padding="4dp",
    )
    return Page(lazy)


app = App()
app.route("/", initial=True)(lambda params: build_root())


def _sample(tag, cycles, jumps):
    gc.collect()
    data = {
        "tag": tag,
        "t": round(time.perf_counter() - STARTED, 2),
        "cycles": cycles,
        "jumps": jumps,
        "rss_kb": None,
        "threads": None,
        "fds": None,
        "gc_objects": len(gc.get_objects()),
        "diag": None,
    }
    try:
        with open("/proc/self/status", "r") as f:
            for line in f:
                if line.startswith("VmRSS:"):
                    data["rss_kb"] = int(line.split()[1])
                elif line.startswith("Threads:"):
                    data["threads"] = int(line.split()[1])
    except Exception as exc:
        data["proc_error"] = repr(exc)
    try:
        data["fds"] = len(os.listdir("/proc/self/fd"))
    except Exception as exc:
        data["fd_error"] = repr(exc)
    try:
        data["diag"] = diag_get()
    except Exception as exc:
        data["diag_error"] = repr(exc)
    return data


async def drive():
    global STARTED
    STARTED = time.perf_counter()
    host = get_host()
    # Find the LazyColumn widget from the root tree.
    def _find_lazy(widget):
        if isinstance(widget, LazyColumn):
            return widget
        for child in getattr(widget, "_children", []):
            found = _find_lazy(child)
            if found is not None:
                return found
        return None

    current = app.router.current
    root = current[2] if isinstance(current, tuple) else current
    lazy = _find_lazy(root)
    if lazy is None:
        raise RuntimeError("LazyColumn not found")
    samples = [_sample("start", 0, 0)]
    errors = []
    cycles = 0
    jumps = 0
    next_sample = SAMPLE_INTERVAL
    last_jump_pos = 0
    while time.perf_counter() - STARTED < DURATION:
        try:
            # Scroll a page-sized amount, then occasionally jump to exercise recycling.
            dy = 180 if cycles % 2 == 0 else -120
            host.run_sync(lambda: lazy.view.scrollBy(jint(0), jint(dy)))
            if cycles % 20 == 19:
                jumps += 1
                if jumps % 2 == 1:
                    pos = (last_jump_pos + 2371) % ITEM_COUNT
                else:
                    pos = (ITEM_COUNT - 1 - ((jumps * 97) % ITEM_COUNT))
                last_jump_pos = pos
                lazy.scroll_to(pos)
            cycles += 1
        except Exception:
            errors.append(traceback.format_exc())
            if len(errors) > 10:
                break
        now = time.perf_counter() - STARTED
        if now >= next_sample:
            samples.append(_sample("t%d" % len(samples), cycles, jumps))
            next_sample = now + SAMPLE_INTERVAL
        await sleep(0.05)
    host.sync()
    samples.append(_sample("end", cycles, jumps))
    payload = {
        "duration_seconds": round(time.perf_counter() - STARTED, 2),
        "configured_seconds": DURATION,
        "items": ITEM_COUNT,
        "cycles": cycles,
        "jumps": jumps,
        "errors": errors,
        "samples": samples,
        "final_diag": diag_get(),
    }
    with open(RESULT_PATH, "w", encoding="utf-8") as out:
        json.dump(payload, out, ensure_ascii=False)
    app.stop()


async def main_flow():
    try:
        await drive()
    except Exception:
        with open(RESULT_PATH, "w", encoding="utf-8") as out:
            json.dump({"errors": [traceback.format_exc()], "samples": []}, out, ensure_ascii=False)
        app.stop()


def start():
    app.launch(main_flow)


app.on_create(start)
app.run()
