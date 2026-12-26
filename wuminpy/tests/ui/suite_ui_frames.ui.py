"""FrameScheduler regressions: budget mapping, priority, EMA, deferral, cancel.

Run through MCP ``python_run`` like the other suites; results are written to
/sdcard/PYScripts/ui_suite_frames.json.
"""
import json
import threading
import time
import traceback

from wumin.ui import App, Column, Text
from wumin.ui.frame import (
    FrameScheduler,
    PRIORITY_HIGH,
    PRIORITY_LOW,
    PRIORITY_NORMAL,
    budget_for_refresh,
)
from wumin.ui.host import get_host

results = []


def check(name, ok, **details):
    results.append(dict(name=name, ok=bool(ok), **details))


def _burn(ms):
    end = time.perf_counter() + ms / 1000.0
    while time.perf_counter() < end:
        pass


class _DummyHost:
    destroyed = False

    def _request_frame_callback(self):
        return True


app = App(Column(Text("frames")))


def test_scheduler_unit():
    check(
        "budget_for_refresh",
        budget_for_refresh(60) == 8.0
        and budget_for_refresh(90) == 5.0
        and budget_for_refresh(120) == 3.0
        and budget_for_refresh(144) == 3.0
        and budget_for_refresh(50) == 8.0,
    )
    sched = FrameScheduler(_DummyHost(), refresh_hz=60.0)
    sched.set_refresh_rate(120.0)
    check("refresh_rate_updates_budget", sched.budget_ms == 3.0)
    sched.set_refresh_rate(90.0)
    check("refresh_rate_90_budget", sched.budget_ms == 5.0)
    sched.set_refresh_rate(60.0)

    # EMA learning: expected cost is history * 0.7 + current * 0.3.
    sched.schedule(lambda: _burn(4.0), key="ema")
    sched.run_frame()
    first = sched._costs["ema"]
    sched.schedule(lambda: _burn(1.0), key="ema")
    sched.run_frame()
    second = sched._costs["ema"]
    check(
        "ema_cost_learning",
        2.0 < first < 12.0 and 1.5 < second < first,
        first=round(first, 3),
        second=round(second, 3),
    )

    # An expected-cost task is deferred when another task already consumed
    # the budget, then runs on the following frame (starvation guard).
    sched = FrameScheduler(_DummyHost(), refresh_hz=120.0)
    sched._costs["big"] = 2.0
    ran = []
    sched.schedule(lambda: (_burn(1.4), ran.append("quick1")), key="q")
    sched.schedule(lambda: ran.append("big"), key="big")
    sched.run_frame()
    deferred = "big" not in ran and sched.pending_count == 1 and sched.deferred >= 1
    sched.run_frame()
    check(
        "cost_deferral_and_starvation_guard",
        deferred and "big" in ran and sched.executed == 2,
        ran=ran,
        deferred=deferred,
        pending=sched.pending_count,
    )

    # Owner cancellation removes pending tasks.
    sched = FrameScheduler(_DummyHost(), refresh_hz=60.0)
    owner = object()
    hit = []
    sched.schedule(lambda: hit.append(1), owner=owner)
    sched.schedule(lambda: hit.append(2), owner=owner)
    cancelled = sched.cancel_owner(owner)
    sched.run_frame()
    check("owner_cancel", cancelled == 2 and not hit and not sched.has_work)


def test_host_scheduler(host):
    tags = []
    done = threading.Event()

    def make(tag):
        def run():
            tags.append(tag)
            if len(tags) >= 3:
                done.set()
        return run

    accepted = [
        host.post_frame(make("low"), priority=PRIORITY_LOW, key="p-low"),
        host.post_frame(make("high"), priority=PRIORITY_HIGH, key="p-high"),
        host.post_frame(make("normal"), priority=PRIORITY_NORMAL, key="p-normal"),
    ]
    done.wait(1.0)
    check(
        "host_priority_order",
        all(accepted) and tags == ["high", "normal", "low"],
        tags=tags,
        accepted=accepted,
    )
    stats = host.frame_stats()
    check(
        "host_frame_stats",
        stats["refresh_hz"] > 0
        and stats["budget_ms"] >= 2.0
        and stats["frames"] >= 1
        and "p-high" in stats["costs"],
        refresh_hz=stats["refresh_hz"],
        budget_ms=stats["budget_ms"],
        frames=stats["frames"],
        costs=list(stats["costs"].keys()),
    )
    owner = object()
    cancelled_hit = []
    host.post_frame(lambda: cancelled_hit.append(1), owner=owner, priority="high")
    removed = host.cancel_frame_owner(owner)
    time.sleep(0.06)
    check("host_frame_cancel_owner", removed == 1 and not cancelled_hit, removed=removed)


def exercise():
    host = get_host()
    started = time.perf_counter()
    try:
        test_scheduler_unit()
        test_host_scheduler(host)
    except Exception:
        check("exception", False, error=traceback.format_exc())
    finally:
        check("elapsed_ms", True, total_ms=round(1000 * (time.perf_counter() - started), 1))
        app.stop()


app.on_create(lambda: app.delay(0.3, exercise))
app.run()
with open("/sdcard/PYScripts/ui_suite_frames.json", "w", encoding="utf-8") as out:
    json.dump(results, out, ensure_ascii=False)
