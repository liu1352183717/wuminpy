"""Stability regressions: 50x back / page switch / theme switch cycles.

Run through MCP ``python_run`` like the other suites; results are written to
/sdcard/PYScripts/ui_suite_stability.json.
"""
import json
import time
import traceback

from wumin.ui import App, Column, Page, Router, State, Text, Theme, get_theme, set_theme
from wumin.ui.host import get_host

results = []


def check(name, ok, **details):
    results.append(dict(name=name, ok=bool(ok), **details))


status = State("boot")
app = App(Column(Text(status)))


def _exercise():
    host = get_host()
    started = time.perf_counter()
    try:
        events = []

        def detail(params):
            key = params["id"]
            return Page(
                Text(str(key)),
                on_show=lambda: events.append(("show", key)),
                on_hide=lambda: events.append(("hide", key)),
                on_destroy=lambda: events.append(("destroy", key)),
                on_save_state=lambda: key,
            )

        routes = {"/a": lambda params: detail({"id": "a"}), "/b": detail}
        nav = Router(routes, initial="/a")
        nav._mount_tree()
        nav.start()
        host.sync()
        cleanups_before = len(nav.scope._cleanups)

        # 50x push + back: hooks strictly ordered, scope fully released.
        bad_cycles = []
        cycle_ms = []
        for i in range(50):
            t0 = time.perf_counter()
            events.clear()
            handle = nav.push("/b", {"id": "b-%d" % i})
            nav.back()
            host.sync()
            expected = [
                ("hide", "a"),
                ("show", "b-%d" % i),
                ("hide", "b-%d" % i),
                ("destroy", "b-%d" % i),
                ("show", "a"),
            ]
            if events != expected or nav.stack_depth != 1 or not handle.is_done():
                bad_cycles.append((i, list(events)))
            cycle_ms.append((time.perf_counter() - t0) * 1000.0)
        host.sync()
        check(
            "back_50_cycles_ordered",
            not bad_cycles and len(nav.scope._cleanups) == cleanups_before,
            bad=bad_cycles[:3],
            depth=nav.stack_depth,
            max_cycle_ms=round(max(cycle_ms), 2),
            mean_cycle_ms=round(sum(cycle_ms) / len(cycle_ms), 2),
        )

        # 50x replace: stack stays bounded and cleanups return to baseline.
        bad_switch = []
        for i in range(50):
            events.clear()
            nav.replace("/b" if i % 2 == 0 else "/a", {"id": "r-%d" % i})
            host.sync()
            if nav.stack_depth != 1 or len(events) < 2:
                bad_switch.append((i, list(events)))
        check(
            "switch_page_50_cycles",
            not bad_switch and len(nav.scope._cleanups) == cleanups_before
            and bad_switch == [],
            bad=bad_switch[:3],
            depth=nav.stack_depth,
            cleanups=len(nav.scope._cleanups),
        )
        nav._dispose_subtree()

        # 50x theme switch: bound text color follows theme with no growth.
        label = Text("theme", color="@on_surface")
        holder = Column(label)
        holder._prepare_tree()
        host.run_sync(lambda: holder._build_tree_main(None))
        holder._bind_reactive_tree()
        sub_before = label._theme_unsub
        bad_theme = []
        for i in range(50):
            mode = "dark" if i % 2 == 0 else "light"
            set_theme(Theme(mode=mode, primary="#6750A4"))
            host.sync()
            actual = host.run_sync(lambda: int(label.view.getCurrentTextColor())) & 0xFFFFFF
            expected = get_theme().resolve_color("@on_surface") & 0xFFFFFF
            if actual != expected:
                bad_theme.append((i, actual, expected))
        set_theme(Theme(mode="light", primary="#6750A4"))
        host.sync()
        check(
            "theme_switch_50_cycles",
            not bad_theme
            and sub_before is not None
            and label._theme_unsub is sub_before,
            bad=bad_theme[:3],
            watched=sub_before is not None,
        )
        holder._dispose_subtree()
        check("theme_cleanup_released", label._theme_unsub is None)
    except Exception:
        check("exception", False, error=traceback.format_exc())
    finally:
        check(
            "elapsed_ms",
            True,
            total_ms=round(1000 * (time.perf_counter() - started), 1),
        )
        app.stop()


app.on_create(lambda: app.delay(0.3, _exercise))
app.run()
with open("/sdcard/PYScripts/ui_suite_stability.json", "w", encoding="utf-8") as out:
    json.dump(results, out, ensure_ascii=False)
