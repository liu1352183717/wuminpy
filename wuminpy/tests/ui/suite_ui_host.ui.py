"""Host initialization, injected Activity ownership and precompiled callbacks."""
import json
import traceback

from wumin import android_context
from wumin.ui import App, Column, State, Text
from wumin.util.context import (
    get_current_activity,
    get_current_script_id,
    get_script_config,
    get_script_choreographer,
    get_script_display_metrics,
    get_script_refresh_hz,
)

checks = []


def check(name, passed, **details):
    checks.append(dict(name=name, ok=bool(passed), **details))


def take_event(host, target):
    """Remove one synthetic lifecycle tuple before App can consume it."""
    with host.events._cond:
        items = host.events._items
        if target in items:
            items.remove(target)
            return True
        return False


def proxy_identity(proxy):
    # The ref is typed as HostCallback (an interface), so member lookup has no
    # getClass; Object.toString carries the runtime UiCallback class name.
    return str(getattr(proxy, "__proxy__"))


def proxy_class(proxy):
    return proxy_identity(proxy).split("@", 1)[0]


marker = State("host-suite")
page = Column(Text(marker))
app = App(page, progressive=False)


async def exercise():
    try:
        host = app.host
        script_id = get_current_script_id()
        timings = dict(getattr(host, "init_timings", {}) or {})

        proxies = (host._runner, host._frame_runner, host._sink, host._back)
        check("precompiled_proxy_class", all(
            proxy_class(proxy) == "com.wumin.python.PythonSubclassFactory$UiCallback"
            for proxy in proxies),
            proxies=[proxy_class(p) for p in proxies])
        check("proxy_instances_distinct", len({
            proxy_identity(proxy) for proxy in proxies}) == 4)
        check("host_init_keys", all(key in timings for key in (
            "context", "handler", "proxy_class", "proxy_instances",
            "choreographer", "set_sink", "total")), timings=timings)

        activity = get_current_activity(required=True)
        check("injected_activity_identity", activity is android_context
              and script_id is not None, script_id=script_id)
        check("owns_current_task", bool(activity.ownsScriptWindow(script_id)))
        check("rejects_other_task", not activity.ownsScriptWindow("not-" + str(script_id)))

        clock = get_script_choreographer(activity)
        check("cached_choreographer",
              clock is not None and host._choreographer is not None
              and bool(clock.equals(host._choreographer))
              and bool(clock.equals(activity.getScriptChoreographer())),
              clock=str(clock))

        res = activity.getResources()
        expected_config = res.getConfiguration()
        expected_metrics = res.getDisplayMetrics()
        check("signed_config_and_metrics",
              get_script_config(activity) == (
                  int(expected_config.uiMode), int(expected_config.orientation))
              and get_script_display_metrics(activity) == (
                  float(expected_metrics.density),
                  float(expected_metrics.scaledDensity)),
              config=get_script_config(activity))
        expected_rate = float(
            activity.getWindowManager().getDefaultDisplay().getRefreshRate())
        got_rate = get_script_refresh_hz(activity)
        check("signed_refresh_rate",
              got_rate is not None and abs(got_rate - expected_rate) < 0.001,
              got=got_rate, expected=expected_rate)

        check("main_runnable", host.run_sync(lambda: 12345) == 12345)
        saved = host.take_saved_state()
        check("saved_state_binding", saved is None or isinstance(saved, str),
              saved=saved)

        host.run_sync(lambda: host._frame_runner.__proxy__.doFrame(424242))
        check("frame_callback_dispatch", host.frame_time_ns == 424242,
              frame_time_ns=host.frame_time_ns)

        host.run_sync(lambda: host._sink.__proxy__.onEvent("host_probe", "payload"))
        check("sink_callback_dispatch", take_event(
            host, ("lifecycle", "host_probe", "payload")))
        host.run_sync(lambda: host._sink.__proxy__.onEvent("host_probe_null", None))
        check("sink_null_payload", take_event(
            host, ("lifecycle", "host_probe_null", "")))

        host.run_sync(lambda: host._back.__proxy__.run())
        check("back_callback_dispatch", take_event(host, ("lifecycle", "back", "")))
    except BaseException:
        check("exception", False, error=traceback.format_exc())
    finally:
        app.stop()


app.on_create(lambda: app.launch(exercise()))
app.run()
with open("/sdcard/PYScripts/ui_suite_host.json", "w", encoding="utf-8") as f:
    json.dump(checks, f, ensure_ascii=False)
