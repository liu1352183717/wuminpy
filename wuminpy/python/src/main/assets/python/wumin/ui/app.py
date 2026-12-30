"""Unified Wumin UI application host.

A script creates one :class:`App` (or decorates a builder with ``@app``) and lets
the Android host Activity drive it.  All UI mutation runs on the Android main
thread through :class:`wumin.ui.host.UiHost`; lifecycle and input events arrive
through :class:`UiEventSink` and are processed in order on the script thread.
"""

from __future__ import annotations

import json
import math
import sys
import time
from collections.abc import Callable

from . import _errors
from .host import UiHost, reset_host, set_host
from .scope import Scope, pop_scope, push_scope
from .state import Computed, State
from .theme import get_theme, set_theme
from .view import Widget, _MountBatch, get_widget_by_event_id

__all__ = ["App", "run_ui", "LifecycleEvent"]

_LIFECYCLE_HOOKS = ("create", "start", "resume", "pause", "stop", "destroy", "back")


def _set_script_content_view(activity, view, lp):
    from wumin.util.context import call_script_window

    handled, _ = call_script_window(
        activity, "setScriptContentView",
        "(Landroid/view/View;Landroid/view/ViewGroup$LayoutParams;)V", view, lp)
    if not handled:
        activity.setScriptContentView(view, lp)


def _notify_destroy_handled(activity):
    from wumin.util.context import call_script_window

    handled, _ = call_script_window(activity, "notifyUiDestroyHandled", "()V")
    if not handled:
        activity.notifyUiDestroyHandled()


class LifecycleEvent:
    """Small wrapper describing an Android lifecycle event."""

    __slots__ = ("name", "payload")

    def __init__(self, name: str, payload: str = ""):
        self.name = name
        self.payload = payload

    def __repr__(self):
        return "LifecycleEvent(%r, %r)" % (self.name, self.payload)


def _json_safe(value, depth=0):
    """Return a JSON-serializable copy of *value*, or raise TypeError."""
    if depth > 16:
        raise TypeError("state nesting too deep")
    if value is None or isinstance(value, (bool, int, str)):
        return value
    if isinstance(value, float):
        if not math.isfinite(value):
            raise TypeError("non-finite float")
        return value
    if isinstance(value, (list, tuple)):
        return [_json_safe(item, depth + 1) for item in value]
    if isinstance(value, dict):
        out = {}
        for key, item in value.items():
            out[str(key)] = _json_safe(item, depth + 1)
        return out
    raise TypeError("unsupported state value: %r" % (type(value).__name__,))


def _safe_mapping(mapping):
    out = {}
    if not isinstance(mapping, dict):
        return out
    for key, value in mapping.items():
        try:
            out[str(key)] = _json_safe(value)
        except Exception:
            pass
    return out


class App:
    """Application entry point for a ``.ui.py`` script."""

    def __init__(self, root=None, *, title=None, theme=None, on_back=None, routes=None,
    initial_route=None, progressive=None, mount_budget_ms=None,
                 adaptive_mount=False, measure_startup=False):
        self._t_born = time.perf_counter()
        self._timings = {}
        if root is not None and not isinstance(root, Widget) and not callable(root):
            raise TypeError("App root must be a Widget or a callable returning a Widget")
        self._root_builder = root
        self._root = None
        self._routes = dict(routes or {})
        self._initial_route = initial_route
        self._router = None
        self._guards = []
        self.title = title
        if theme is not None:
            try:
                set_theme(theme)
            except Exception:
                _errors.print_error()
        self.theme = get_theme()
        self._host = None
        self._scheduler = None
        self._scope = Scope("app:" + type(self).__name__)
        self._hooks: dict[str, list[Callable]] = {}
        self._running = False
        self._closed = False
        self._destroyed = False
        self._stop_requested = False
        self._finish_deadline = None
        self._restored_router = None
        self._progressive = progressive
        self._mount_budget_ms = None if mount_budget_ms is None else float(mount_budget_ms)
        self._adaptive_mount = adaptive_mount
        self._mount_job = None
        self._measure_startup = measure_startup
        self._startup_probe = None
        if on_back is not None:
            self.on_back(on_back)
        self._mark("app_init")

    # ---- startup timing (benchmark/diagnostics; never required by UI logic) ----

    def _mark(self, name):
        if name not in self._timings:
            self._timings[name] = (time.perf_counter() - self._t_born) * 1000.0

    def startup_timings(self):
        """Return stage timestamps (ms since App creation) and mount statistics."""
        out = {
            "timings_ms": dict(self._timings),
            "progressive": self._mount_job is not None,
            "host_init": dict(getattr(self._host, "init_timings", {}) or {}),
        }
        job = self._mount_job
        if self._startup_probe is not None:
            out["frame_stats"] = self._startup_probe.stats()
        if job is not None:
            try:
                out["mount_stats"] = dict(job.stats)
                out["mount_error"] = None if getattr(job, "error", None) is None else str(job.error)
            except Exception:
                pass
        return out

    def _on_mount_done(self, job=None):
        self._mark("mount_done")

    def _schedule_first_frame(self, host):
        """Record the time of the next Choreographer frame after attach."""
        if "first_frame" in self._timings:
            return
        def mark_frame():
            self._mark("first_frame")
            # Start draw/frame diagnostics after the first-frame mark so
            # measurement does not inflate the metric it reports.
            if self._measure_startup:
                try:
                    from .startup import StartupProbe
                    if self._startup_probe is None:
                        self._startup_probe = StartupProbe(self, host).prepare()
                    self._startup_probe.start()
                    self._mark("probe_started")
                except Exception:
                    _errors.print_error()
                    if self._startup_probe is not None:
                        self._startup_probe.close()
        if not host.post_frame(mark_frame):
            self._mark("first_frame")
            return
        self._mark("frame_scheduled")

    # ---- theme ----

    @property
    def theme(self):
        return self._theme

    @theme.setter
    def theme(self, value):
        if value is None:
            self._theme = get_theme()
        else:
            try:
                self._theme = set_theme(value)
            except Exception:
                _errors.print_error()
                self._theme = get_theme()

    def set_theme(self, theme):
        """Switch the active theme; widgets using '@token' props refresh live."""
        self.theme = theme
        return self

    # ---- decorator / builder ----

    def __call__(self, builder):
        """Support ``@app`` decorating a function that returns the root widget."""
        if not callable(builder):
            raise TypeError("@app expects a callable returning a Widget")
        self._root_builder = builder
        return builder

    @property
    def root(self):
        return self._root

    @root.setter
    def root(self, value):
        if value is not None and not isinstance(value, Widget):
            raise TypeError("App.root must be a Widget")
        self._root_builder = value
        self._root = value

    def route(self, path, *, initial=False):
        """Register a page builder for *path*; usable as ``@app.route("/")``."""
        path = str(path)

        def decorator(builder):
            if not callable(builder):
                raise TypeError("route builder must be callable")
            self._routes[path] = builder
            if initial or self._initial_route is None:
                self._initial_route = path
            return builder

        return decorator

    def add_route(self, path, builder):
        return self.route(path)(builder)

    def add_guard(self, guard):
        """Register a navigation guard before or after ``app.run()``."""
        if not callable(guard):
            raise TypeError("route guard must be callable")
        self._guards.append(guard)
        if self._router is not None:
            self._router.add_guard(guard)
        return self

    @property
    def router(self):
        return self._router

    @property
    def host(self):
        if self._host is None or self._host.destroyed:
            raise RuntimeError("App is not running")
        return self._host

    @property
    def activity(self):
        return self.host.activity

    @property
    def scope(self):
        """Application-scoped cleanup and task scope."""
        return self._scope

    def on_cleanup(self, fn):
        return self._scope.add_close(fn)

    def launch(self, awaitable_or_fn, *args, **kwargs):
        return self._scope.launch(awaitable_or_fn, *args, **kwargs)

    def delay(self, seconds, fn, *args):
        return self._scope.delay(seconds, fn, *args)

    def interval(self, seconds, fn, *args, immediate=False):
        return self._scope.interval(seconds, fn, *args, immediate=immediate)

    def watch(self, source, callback, immediate=True):
        return self._scope.watch(source, callback, immediate=immediate)

    # ---- lifecycle hooks ----

    def _add_hook(self, name, fn=None):
        if name not in _LIFECYCLE_HOOKS:
            raise ValueError("unknown lifecycle hook: %s" % (name,))
        if fn is None:

            def decorator(func):
                if not callable(func):
                    raise TypeError("lifecycle hook must be callable")
                self._hooks.setdefault(name, []).append(func)
                return func

            return decorator
        if not callable(fn):
            raise TypeError("lifecycle hook must be callable")
        self._hooks.setdefault(name, []).append(fn)
        return fn

    def on(self, name, fn=None):
        """Register a lifecycle hook, usable as a decorator or direct call."""
        return self._add_hook(name, fn)

    def on_create(self, fn=None):
        return self._add_hook("create", fn)

    def on_start(self, fn=None):
        return self._add_hook("start", fn)

    def on_resume(self, fn=None):
        return self._add_hook("resume", fn)

    def on_pause(self, fn=None):
        return self._add_hook("pause", fn)

    def on_stop(self, fn=None):
        return self._add_hook("stop", fn)

    def on_destroy(self, fn=None):
        return self._add_hook("destroy", fn)

    def on_back(self, fn=None):
        """Back handler; return ``True`` to consume the press."""
        return self._add_hook("back", fn)

    def _invoke_hooks(self, name, *args):
        for fn in list(self._hooks.get(name, ())):
            try:
                fn(*args)
            except BaseException:
                _errors.print_error()

    # ---- lifecycle loop ----

    def run(self, host=None):
        self._start_host(host)
        try:
            self._mount(self._host)
            self._loop(self._host)
        finally:
            self._finish_host()

    def _start_host(self, host=None):
        if self._running:
            raise RuntimeError("App is already running")
        if self._closed:
            raise RuntimeError("App has already finished")
        from .host import current_host
        if current_host() is not None:
            raise RuntimeError("A UI host is already running; use a child window")
        self._mark("run_enter")
        if host is None:
            host = UiHost()
        self._running = True
        self._host = host
        host.app_scope = self._scope
        self._mark("host_created")
        host.enable_back_handler()
        self._mark("back_ready")
        set_host(host)
        from .scheduler import Scheduler, set_scheduler

        scheduler = Scheduler(host)
        self._scheduler = scheduler
        set_scheduler(scheduler)
        push_scope(self._scope)
        self._mark("host_ready")

    def _finish_host(self):
        from .scheduler import set_scheduler
        if not self._running:
            return
        try:
            if not self._destroyed:
                self._handle_lifecycle(self._host, "destroy", "")
        finally:
            pop_scope(self._scope)
            if self._scheduler is not None:
                self._scheduler.close()
            set_scheduler(None)
            self._scheduler = None
            try:
                self._scope.dispose()
            except BaseException:
                _errors.print_error()
            self._running = False
            self._closed = True
            reset_host()
            self._host = None

    def _attach_root_main(self, host, root, lp, *, progressive=False):
        _set_script_content_view(host.activity, root._view, lp)

    def _mount(self, host):
        self._mark("mount_start")
        self._restore_saved_snapshot(host)
        self._mark("state_restored")
        builder = self._root_builder
        if builder is None and not self._routes:
            raise RuntimeError(
                "App has no root component; pass root= or decorate a builder with @app"
            )
        if builder is None:
            from .router import Router

            root = Router(routes=self._routes, initial=self._initial_route)
        else:
            self._mark("builder_start")
            root = builder if isinstance(builder, Widget) else builder()
        if not isinstance(root, Widget):
            raise TypeError("@app builder must return a Widget, got %r" % (type(root).__name__,))
        self._mark("root_built")
        router_module = sys.modules.get(__package__ + ".router")
        router_type = getattr(router_module, "Router", None)
        if router_type is not None and isinstance(root, router_type):
            Router = router_type
            for path, route_builder in self._routes.items():
                root.routes.setdefault(path, route_builder)
            if self._initial_route is not None:
                root.initial = self._initial_route
            for guard in self._guards:
                root.add_guard(guard)
            self._router = root
        elif self.title is not None:
            # Show the App title as a real top bar.  PythonUIActivity uses a
            # full-screen NoActionBar theme, so Activity.setTitle() alone only
            # changes the task label and is invisible in the page itself.
            from .layouts import Column
            from .widgets import Text

            title_bar = Text(
                str(self.title),
                text_size="20sp",
                text_color="@on_surface",
                background="@surface",
                padding="14dp",
                width="match_parent",
            )
            root._plain["width"] = "match_parent"
            root._plain["height"] = "0dp"
            root._plain["weight"] = 1
            root = Column(
                title_bar,
                root,
                spacing="0dp",
                width="match_parent",
                height="match_parent",
                background="@surface",
            )
        # App teardown must detach the native root before disposing it.
        with _MountBatch((root,), cleanup=False) as batch:
            self._root = root
            self._mount_root(host, root, batch)
        if self._router is not None:
            restored = False
            if self._restored_router is not None:
                try:
                    restored = bool(self._router.restore_stack(self._restored_router))
                except BaseException:
                    _errors.print_error()
                    restored = False
                self._restored_router = None
            if not restored:
                self._router.start()
        if self.title is not None:
            host.run_sync(lambda: host.activity.setTitle(str(self.title)))

    def _mount_root(self, host, root, batch):
        batch.prepare()
        self._mark("prepare")
        if self._measure_startup:
            try:
                from .startup import StartupProbe
                self._startup_probe = StartupProbe(self, host).prepare()
                self._mark("probe_prepared")
            except Exception:
                _errors.print_error()
                self._startup_probe = None
        from .mount import _start_reserved, count_widgets, is_progressive_container

        use_progressive = (
            self._progressive is True
            or (
                self._progressive is None
                and self._router is None
                and is_progressive_container(root)
                and count_widgets(root) >= 120
            )
        )
        if use_progressive:
            batch.bind()
            self._mark("bind")

            def attach_root():
                lp = root._make_root_lp_main()
                self._mark("attach_lp")
                self._attach_root_main(host, root, lp, progressive=True)
                self._mark("attach")
                self._schedule_first_frame(host)
                self._mark("attach_probe")

            budget_ms = (
                self._mount_budget_ms
                if self._mount_budget_ms is not None
                else host.frame_scheduler.budget_ms
            )
            self._mount_job = _start_reserved(
                root,
                budget_ms=budget_ms,
                adaptive=self._adaptive_mount,
                on_done=self._on_mount_done,
                on_error=lambda job, exc: self.stop(),
                attach=attach_root,
            )
            self._mark("progressive_started")
        else:
            def mount_main():
                root._build_tree_main(None)
                lp = root._make_root_lp_main()
                self._mark("attach_lp")
                self._attach_root_main(host, root, lp)
                self._mark("attach")
                self._schedule_first_frame(host)
                self._mark("attach_probe")
            host.run_sync(mount_main)
            batch.bind()
            self._mark("bind")
            self._mark("mount_done")

    def _loop(self, host):
        scheduler = self._scheduler
        while not self._destroyed:
            # finish() is asynchronous. Keep the sink alive for pause/stop/destroy,
            # but do not wait forever if the host fails to deliver onDestroy.
            if self._finish_deadline is not None:
                timeout = self._finish_deadline - time.monotonic()
                if timeout <= 0:
                    break
            elif scheduler is not None:
                scheduler.pump()
                timeout = scheduler.next_timeout(0.5)
            else:
                timeout = 0.5
            item = host.events.get(timeout=timeout)
            if item is None:
                continue
            kind = item[0]
            if self._stop_requested and (kind != "lifecycle" or item[1] == "back"):
                continue
            if kind == "lifecycle":
                name = item[1] if len(item) > 1 else ""
                payload = item[2] if len(item) > 2 else ""
                self._handle_lifecycle(host, name, payload)
            elif kind == "ui":
                if len(item) < 4:
                    continue
                event_id, event_name, value = item[1], item[2], item[3]
                widget = get_widget_by_event_id(event_id)
                if widget is None or widget._disposed:
                    continue
                try:
                    widget._dispatch_event(event_name, value, item[4] if len(item) > 4 else None)
                except BaseException:
                    _errors.print_error()
            elif kind == "callback":
                fn = item[1]
                args = item[2] if len(item) > 2 else ()
                try:
                    fn(*args)
                except BaseException:
                    _errors.print_error()

    def _handle_lifecycle(self, host, name, payload):
        if name == "configuration":
            host.configuration_changed()
            return
        if name == "destroy":
            if self._destroyed:
                return
            self._destroyed = True
            self._stop_requested = True
            self._invoke_hooks("destroy")
            self._teardown(host)
            return
        if name == "back":
            hooks = list(self._hooks.get("back", ()))
            consumed = False
            if self._router is not None:
                try:
                    consumed = bool(self._router.on_system_back())
                except BaseException:
                    _errors.print_error()
            for fn in hooks:
                try:
                    if fn() is True:
                        consumed = True
                except BaseException:
                    _errors.print_error()
            if not consumed:
                self.stop()
            return
        if name in _LIFECYCLE_HOOKS:
            if self._startup_probe is not None and name in ("resume", "pause"):
                self._startup_probe.resumed = name == "resume"
            self._invoke_hooks(name)
            if name in ("pause", "stop"):
                self._persist_state(host)

    def _restore_saved_snapshot(self, host):
        raw = host.take_saved_state()
        if not raw:
            return
        try:
            saved = json.loads(str(raw))
        except Exception:
            _errors.print_error()
            return
        if not isinstance(saved, dict):
            return
        from .state import restore_persisted_state

        states = saved.get("states")
        if isinstance(states, dict):
            restore_persisted_state(states)
        router_state = saved.get("router")
        if isinstance(router_state, dict):
            self._restored_router = router_state

    def _snapshot_payload(self):
        from .state import export_persisted_state

        payload = {"version": 1, "states": _safe_mapping(export_persisted_state())}
        if self._router is not None:
            try:
                raw = self._router.export_state()
            except BaseException:
                _errors.print_error()
                raw = None
            if isinstance(raw, dict):
                stack = []
                for entry in raw.get("stack") or ():
                    if not isinstance(entry, dict):
                        continue
                    path = entry.get("path")
                    if path is None:
                        continue
                    item = {"path": str(path), "params": _safe_mapping(entry.get("params") or {})}
                    if "state" in entry:
                        try:
                            item["state"] = _json_safe(entry["state"])
                        except TypeError:
                            pass
                    stack.append(item)
                saved = _safe_mapping(raw.get("saved") or {})
                if stack:
                    payload["router"] = {"stack": stack, "saved": saved}
        return payload

    def _persist_state(self, host):
        try:
            payload = self._snapshot_payload()
            text = json.dumps(payload, ensure_ascii=False)
            host.set_saved_state(text)
        except BaseException:
            _errors.print_error()

    def save_state(self):
        """Snapshot current persistent states and route stack for restoration."""
        host = self._host
        if host is None or host.destroyed:
            return False
        self._persist_state(host)
        return True

    def _teardown(self, host):
        probe = self._startup_probe
        if probe is not None:
            try:
                host.run_sync(probe.close)
            except Exception:
                _errors.print_error()
        job = self._mount_job
        self._mount_job = None
        if job is not None:
            try:
                job.cancel()
            except Exception:
                _errors.print_error()
        self._router = None
        root = self._root
        if root is None:
            try:
                _notify_destroy_handled(host.activity)
            except Exception:
                _errors.print_error()
            return
        try:
            if root._view is not None:
                host.run_sync(lambda: self._detach_root_main(root))
        except BaseException:
            _errors.print_error()
        try:
            root._dispose_subtree()
        except BaseException:
            _errors.print_error()
        try:
            _notify_destroy_handled(host.activity)
        except Exception:
            _errors.print_error()

    @staticmethod
    def _detach_root_main(root):
        view = root._view
        if view is None:
            return
        try:
            parent = view.getParent()
            if parent is not None:
                parent.removeView(view)
        except Exception:
            _errors.print_error()

    def stop(self):
        """Close the UI from any thread (finishes the host Activity)."""
        if self._stop_requested:
            return
        self._stop_requested = True
        self._finish_deadline = time.monotonic() + 3.0
        host = self._host
        if host is not None:
            host.finish_activity()


def run_ui(builder, *, title=None, theme=None, on_back=None):
    """Convenience helper: run *builder* as a root component and block."""
    App(builder, title=title, theme=theme, on_back=on_back).run()
