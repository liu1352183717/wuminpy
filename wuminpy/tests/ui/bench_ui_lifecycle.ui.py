"""Time native construction separately from preparation, then verify app.stop()."""
import json
import time
import traceback

from wumin.ui import App, Column, Page, Router, Text
from wumin.ui.host import get_host


samples = []
events = []
errors = []


def measure(n):
    host = get_host()
    now = time.perf_counter
    start = now()
    tree = Column(*(Text("item " + str(i)) for i in range(n)))
    tree._prepare_tree()
    prepared = now()

    def build():
        t = now()
        tree._build_tree_main(None)
        return now() - t

    elapsed = host.run_sync(build)
    tree._bind_reactive_tree()
    bound = now()
    tree._dispose_subtree()
    host.sync()
    end = now()
    samples.append({
        "n": n,
        "prepare_ms": round((prepared - start) * 1000, 1),
        "main_build_ms": round(elapsed * 1000, 1),
        "dispose_ms": round((end - bound) * 1000, 1),
    })


def run():
    try:
        for n in (15, 100, 300, 300, 300):
            measure(n)
    except Exception:
        errors.append(traceback.format_exc())
    finally:
        app.stop()


router = Router({"/": lambda _: Page(
    Text("UI benchmark"),
    on_destroy=lambda: events.append("page"),
)})
app = App(router)
app.on_create(lambda: app.delay(0.4, run))
app.on_destroy(lambda: events.append("app"))
app.run()
if sorted(events) != ["app", "page"] or not router._disposed:
    errors.append("incomplete teardown: %r" % events)
result = {"samples": samples, "events": events, "errors": errors}
print("UI_LIFECYCLE_BENCH", json.dumps(result))
with open("/sdcard/PYScripts/ui_bench_lifecycle.json", "w", encoding="utf-8") as f:
    json.dump(result, f)
