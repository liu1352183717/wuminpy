"""UI host bridge: Android Activity <-> Python script thread.

The script runs on a Python thread (see PythonUIActivity).  All UI mutations are
posted to a single FIFO queue drained on the Android main thread by one reusable
Java Runnable proxy; lifecycle and input events come back through a Python
event queue and are handled by :class:`wumin.ui.app.App` on the script thread.
"""

import collections
import threading
import time
import traceback

from wumin.bridge import JavaClass
from wumin.proxy import JavaProxyMeta
from wumin.util.context import get_current_activity, get_application_context
from .frame import (
    FrameScheduler,
    PRIORITY_HIGH,
    PRIORITY_LOW,
    PRIORITY_NORMAL,
)

Handler = JavaClass("android.os.Handler")
Looper = JavaClass("android.os.Looper")
Runnable = JavaClass("java.lang.Runnable")
UiEventSink = JavaClass("com.wumin.ui.UiEventSink")
FrameCallback = JavaClass("android.view.Choreographer$FrameCallback")
Choreographer = JavaClass("android.view.Choreographer")


class _UiProxy(Runnable, UiEventSink, FrameCallback, metaclass=JavaProxyMeta):
    """One generated Java proxy class, reused for every host role.

    DexMaker's ``ProxyBuilder`` caches the generated class by (super class,
    interfaces), so only the first instance pays class generation.  Keeping the
    Runnable and UiEventSink interfaces on the *same* Python class removes the
    two extra proxy-class generations (Runnable + UiEventSink instead of
    FrameCallback + Runnable + UiEventSink) that dominated host startup.
    """

    def __init__(self):
        # Proxy classes must be instantiated with no Python constructor args:
        # ``JavaProxyMeta.__call__`` forwards args to the Java super constructor.
        self._host = None
        self._role = ""

    def run(self):
        host = self._host
        if host is None:
            return
        role = self._role
        if role == "main":
            host._drain_main()
        elif role == "back":
            host.events.put(("lifecycle", "back", ""))

    def onEvent(self, name, payload):
        host = self._host
        if host is not None:
            host.events.put(
                ("lifecycle", str(name), "" if payload is None else str(payload))
            )

    def doFrame(self, frame_time_nanos):
        host = self._host
        if host is not None:
            host._on_frame(int(frame_time_nanos))


class EventQueue:
    """Thread-safe event queue with blocking wait and timeout."""

    def __init__(self):
        self._cond = threading.Condition()
        self._items = collections.deque()

    def put(self, item):
        if len(item) == 4 and item[0] == "ui":
            # Snapshot before crossing from Android to the script event loop.
            from .view import get_widget_by_key
            widget = get_widget_by_key(item[1])
            if widget is None:
                return
            stamp = widget._binding_stamp()
            if stamp is False:
                return
            item = (*item, stamp)
        with self._cond:
            self._items.append(item)
            self._cond.notify_all()

    def get(self, timeout=None):
        with self._cond:
            if not self._items:
                self._cond.wait(timeout)
            if self._items:
                return self._items.popleft()
            return None

    def empty(self):
        with self._cond:
            return not self._items

    def clear(self):
        with self._cond:
            self._items.clear()


class UiHost:
    """Per-Activity UI host."""

    def __init__(self, activity=None):
        t_begin = time.perf_counter()
        self.init_timings = {}

        def _lap(name, mark):
            now = time.perf_counter()
            self.init_timings[name] = round((now - mark) * 1000.0, 3)
            return now

        mark = t_begin
        self.activity = activity if activity is not None else get_current_activity(required=True)
        if self.activity is None:
            raise RuntimeError("No Python UI Activity is available in this process")
        self._app_context = None
        mark = _lap("context", mark)
        self.handler = Handler(Looper.getMainLooper())
        self.main_looper_id = self._looper_id(Looper.getMainLooper())
        mark = _lap("handler", mark)
        self._density = None
        self._scaled_density = None
        self.events = EventQueue()
        # A process can host more than one UI run (virtual-screen debugging
        # restarts the script in the same :ui_virtual process). Listener
        # proxies cached by the previous run are tied to its released Java
        # object table and must not be reused.
        from . import events as _events
        _events.reset_for_new_host()
        self._lock = threading.Lock()
        self._actions = []
        self._scheduled = False
        self._frame_scheduled = False
        self._frame_pending = False
        self._refresh_checked = False
        # Build all Java proxy classes on the script thread: doing this on the
        # Android main thread during attach costs tens of milliseconds of
        # first-frame time.
        self._runner = _UiProxy()
        self._runner._host = self
        self._runner._role = "main"
        mark = _lap("proxy_class", mark)
        self._frame_runner = _UiProxy()
        self._frame_runner._host = self
        self._frame_runner._role = "frame"
        self._sink = _UiProxy()
        self._sink._host = self
        self._sink._role = "sink"
        self._back = _UiProxy()
        self._back._host = self
        self._back._role = "back"
        mark = _lap("proxy_instances", mark)
        self.destroyed = False
        self.frame_time_ns = None
        self._choreographer = self.run_sync(Choreographer.getInstance)
        self.frame_scheduler = FrameScheduler(self)
        mark = _lap("choreographer", mark)
        self.activity.setUiEventSink(self._sink)
        mark = _lap("set_sink", mark)
        self.init_timings["total"] = round((mark - t_begin) * 1000.0, 3)

    @property
    def app_context(self):
        if self._app_context is None:
            self._app_context = get_application_context()
        return self._app_context

    def _load_density(self):
        if self._density is None:
            try:
                dm = self.activity.getResources().getDisplayMetrics()
                self._density = float(dm.density)
                self._scaled_density = float(dm.scaledDensity)
            except Exception:
                self._density = 1.0
                self._scaled_density = 1.0

    @property
    def density(self):
        self._load_density()
        return self._density

    @density.setter
    def density(self, value):
        self._density = value

    @property
    def scaled_density(self):
        self._load_density()
        return self._scaled_density

    @scaled_density.setter
    def scaled_density(self, value):
        self._scaled_density = value

    def _on_frame(self, frame_time_nanos):
        self.frame_time_ns = frame_time_nanos
        frame_started = time.perf_counter()
        with self._lock:
            self._frame_pending = False
            flush_actions = self._frame_scheduled
        if not self._refresh_checked:
            self._refresh_checked = True
            try:
                display = self.activity.getWindowManager().getDefaultDisplay()
                self.frame_scheduler.set_refresh_rate(float(display.getRefreshRate()))
            except Exception:
                pass
        if flush_actions:
            self._drain_main(from_frame=True)
        self.frame_scheduler.run_frame(frame_time_nanos, frame_started)

    def _request_frame_callback(self):
        """Request one Choreographer callback shared by props and frame tasks."""
        if self.destroyed:
            return False
        with self._lock:
            if self.destroyed or self._frame_pending:
                return True
            self._frame_pending = True
        try:
            self._choreographer.postFrameCallback(self._frame_runner)
        except BaseException:
            with self._lock:
                self._frame_pending = False
            traceback.print_exc()
            return False
        return True

    def enable_back_handler(self):
        """Intercept the Android back button and report it as a lifecycle event."""
        try:
            self.activity.setBackHandler(True, self._back)
        except Exception:
            traceback.print_exc()

    @staticmethod
    def _looper_id(looper):
        try:
            return str(looper.toString()) if looper is not None else ""
        except Exception:
            return ""

    def is_main_thread(self):
        # A different thread may be draining this host. Check the caller's looper.
        try:
            current = Looper.myLooper()
            if current is None:
                return False
            return self._looper_id(current) == self.main_looper_id
        except Exception:
            return False

    # ---- main-thread action queue ----

    def post(self, fn):
        """Queue an action for the Android main thread (asynchronous, FIFO)."""
        if self.destroyed:
            return
        frame = current_batch()
        if frame is not None and frame.host is self:
            frame.post(fn)
            return
        self._enqueue(fn)

    def post_prop(self, widget, prop, value):
        """Coalesce consecutive writes until vsync or the next ordered action."""
        if self.destroyed:
            return
        frame = current_batch()
        if frame is not None and frame.host is self:
            _append_prop(frame.actions, widget, prop, value)
            return
        with self._lock:
            if self.destroyed:
                return
            _append_prop(self._actions, widget, prop, value)
            if self._scheduled or self._frame_scheduled:
                return
            self._frame_scheduled = True
        if not self._request_frame_callback():
            with self._lock:
                if not self._scheduled:
                    self._frame_scheduled = False
            self._enqueue(lambda: None)

    def _enqueue(self, fn):
        """Post directly, bypassing thread-local batches, including during flush."""
        with self._lock:
            if self.destroyed:
                raise RuntimeError("UI host is closed")
            self._actions.append(fn)
            if self._scheduled:
                return
            self._scheduled = True
        try:
            if not self.handler.post(self._runner):
                raise RuntimeError("Android main handler rejected UI action")
        except BaseException:
            with self._lock:
                self._scheduled = False
            raise

    def run_sync(self, fn, timeout=15.0):
        """Run *fn* after all preceding writes, including the current batch."""
        if self.destroyed:
            raise RuntimeError("UI host is closed")
        on_main = self.is_main_thread()
        if on_main:
            # Commit the pending property group before a native read. Never
            # recursively drain arbitrary Handler callbacks during a bind.
            with self._lock:
                pending = (self._actions.pop(0) if self._actions and
                           isinstance(self._actions[0], _PropertyUpdates) else None)
            if pending:
                pending()
        frame = current_batch()
        if frame is not None and frame.host is self:
            frame.flush(inline=on_main)
        if on_main:
            return fn()
        done = threading.Event()
        box = [None, None, False]

        def action():
            try:
                box[0] = fn()
            except BaseException as exc:  # noqa: BLE001 - propagated to caller
                box[1] = exc
            finally:
                box[2] = True
                done.set()

        self._enqueue(action)
        if not done.wait(timeout):
            raise TimeoutError("timeout waiting for Android main thread")
        if box[1] is not None:
            raise box[1]
        return box[0]

    def sync(self):
        """Barrier: wait until all previously posted UI actions have run."""
        self.run_sync(lambda: None)

    def _drain_main(self, from_frame=False):
        # Detach a snapshot under the lock. A running producer cannot keep the
        # main thread in this callback indefinitely or mutate an active batch.
        with self._lock:
            if from_frame:
                self._frame_scheduled = False
            else:
                self._scheduled = False
            actions, self._actions = self._actions, []
            if self.destroyed and not self._scheduled:
                self._runner._host = None
        _run_actions(actions)

    # ---- helpers ----

    def post_event(self, *event):
        self.events.put(event)

    def post_callback(self, fn, *args):
        """Run *fn* on the script/UI event-loop thread (safe from Android callbacks)."""
        self.events.put(("callback", fn, args))

    def post_frame(self, fn, priority=PRIORITY_NORMAL, owner=None, key=None):
        """Queue *fn* in the unified frame scheduler.

        Returns ``True`` when accepted, matching the old boolean API.
        """
        task = self.frame_scheduler.schedule(
            fn, priority=priority, owner=owner, key=key
        )
        return task is not None

    def cancel_frame_owner(self, owner):
        """Cancel every pending frame task owned by *owner*."""
        return self.frame_scheduler.cancel_owner(owner)

    def frame_stats(self):
        return self.frame_scheduler.stats()

    def _drain_frame_tasks(self):
        self.frame_scheduler.run_frame()

    def finish_activity(self):
        try:
            self.run_sync(lambda: self.activity.finish())
        except Exception:
            pass

    def take_saved_state(self):
        """Return the JSON snapshot restored after a process recreation, if any."""
        try:
            # The snapshot is written before this script thread starts (on a
            # recreated Activity it is restored in onCreate), so a direct field
            # read avoids a full main-thread round trip during startup.
            value = self.activity.takeUiSavedState()
        except Exception:
            try:
                value = self.run_sync(lambda: self.activity.takeUiSavedState())
            except Exception:
                return None
        if value is None:
            return None
        return str(value)

    def set_saved_state(self, value):
        """Persist the JSON snapshot in the Activity for onSaveInstanceState."""
        try:
            self.run_sync(lambda: self.activity.setUiSavedState(value))
        except Exception:
            traceback.print_exc()

    def close(self):
        if self.destroyed:
            return
        with self._lock:
            self.destroyed = True
            if not self._scheduled:
                self._actions.clear()
                self._runner._host = None
            # The native proxy registry can outlive this host. In-flight Android
            # events must neither retain the Activity nor enter a new event loop.
            self._sink._host = None
            self._back._host = None
            remove_frame = self._frame_pending
            self._frame_scheduled = False
            self._frame_pending = False
            proxy = self._frame_runner
            self._frame_runner = None
        scheduler = self.frame_scheduler
        if scheduler is not None:
            scheduler.clear()
        if proxy is not None:
            proxy._host = None
        if remove_frame and proxy is not None:
            try:
                self._choreographer.removeFrameCallback(proxy)
            except Exception:
                pass
        try:
            self.activity.clearUiEventSink()
        except Exception:
            pass
        try:
            self.activity.setBackHandler(False, None)
        except Exception:
            pass
        self.events.clear()


_host = None
_host_lock = threading.Lock()


# ---- batch transactions ----

_batch_local = threading.local()


def _batch_stack():
    stack = getattr(_batch_local, "stack", None)
    if stack is None:
        stack = []
        _batch_local.stack = stack
    return stack


def current_batch():
    """Return the active UI batch frame for the current thread, or None."""
    stack = _batch_stack()
    return stack[-1] if stack else None


class _PropertyUpdates(dict):
    """One contiguous group of property setters. A callback ends the group."""

    def __call__(self):
        for widget, prop, value in self.values():
            if widget._disposed or widget._view is None:
                continue
            try:
                widget._apply_prop_main(prop, value, initial=False)
            except Exception:
                traceback.print_exc()


def _append_prop(actions, widget, prop, value):
    if not actions or not isinstance(actions[-1], _PropertyUpdates):
        actions.append(_PropertyUpdates())
    updates = actions[-1]
    key = (id(widget), prop)
    # Last-write ordering matters for setters affecting the same native state.
    updates.pop(key, None)
    updates[key] = (widget, prop, value)


def _run_actions(actions):
    for action in actions:
        try:
            action()
        except BaseException:
            traceback.print_exc()


class _MergedAction:
    """A callable in a batch frame that can be replaced by a later update.

    Used by structural widgets (``For``) to coalesce several list changes in
    one explicit transaction while keeping their position relative to ordered
    callback/read barriers.
    """

    __slots__ = ("key", "fn")

    def __init__(self, key, fn):
        self.key = key
        self.fn = fn

    def __call__(self):
        self.fn()


class _BatchFrame:
    __slots__ = ("host", "actions", "_merged", "_segment")

    def __init__(self, host):
        self.host = host
        self.actions = []
        self._merged = {}
        self._segment = 0

    def post(self, fn):
        # A plain callback/read boundary ends the current coalescing group.
        self.actions.append(fn)
        self._segment += 1

    def post_merged(self, key, fn):
        """Append or replace a coalescible action in the current segment."""
        lookup = (self._segment, key)
        action = self._merged.get(lookup)
        if action is not None:
            action.fn = fn
            return
        action = _MergedAction(key, fn)
        self.actions.append(action)
        self._merged[lookup] = action

    def flush(self, inline=False):
        if not self.actions:
            return
        actions, self.actions = self.actions, []
        self._merged = {}
        self._segment += 1
        if inline:
            _run_actions(actions)
        else:
            self.host._enqueue(lambda: _run_actions(actions))


class UiBatch:
    """Context manager that coalesces posted UI actions into one main-thread pass.

    Usage::

        with ui.batch():
            count.set(1)
            name.set("x")

    Property updates of the same widget/property keep only the last value and
    custom ``post`` calls keep FIFO order.  Nested batches join the outer one.
    """

    __slots__ = ("_host", "_frame", "_outer")

    def __init__(self, host=None):
        self._host = host
        self._frame = None
        self._outer = None

    def __enter__(self):
        stack = _batch_stack()
        host = self._host
        if host is None:
            if stack:
                host = stack[-1].host
            else:
                host = get_host()
        self._outer = stack[-1] if stack else None
        if self._outer is not None and self._outer.host is host:
            # nested batches join the outer frame
            self._frame = self._outer
        else:
            self._outer = None
            self._frame = _BatchFrame(host)
        stack.append(self._frame)
        return self

    def __exit__(self, exc_type, exc, tb):
        stack = _batch_stack()
        if stack and stack[-1] is self._frame:
            stack.pop()
        if self._frame is not None and self._outer is None:
            try:
                self._frame.flush()
            except BaseException:
                traceback.print_exc()
                if exc_type is None:
                    raise
        return False


def batch(host=None):
    """Create a coalescing UI transaction context manager."""
    return UiBatch(host)


def set_host(host):
    global _host
    with _host_lock:
        _host = host
        # A new Activity/host may carry a different density or font scale.
        _system_metrics.clear()
    return host


def get_host():
    if _host is None:
        raise RuntimeError("UI host is not initialized; use App().run() inside a .ui.py script")
    return _host


def reset_host():
    global _host
    with _host_lock:
        old = _host
        _host = None
        _system_metrics.clear()
    if old is not None:
        try:
            old.close()
        except Exception:
            pass


def post_to_main(fn):
    get_host().post(fn)


def on_main_thread(fn):
    return get_host().run_sync(fn)


def sync_main():
    get_host().sync()


_system_metrics = {}


def _system_metric(name, fallback):
    cached = _system_metrics.get(name)
    if cached is not None:
        return cached
    try:
        dm = JavaClass("android.content.res.Resources").getSystem().getDisplayMetrics()
        value = float(getattr(dm, name))
    except Exception:
        # Don't cache fallbacks: the bridge may not be ready during very early
        # imports, and a stale fallback would persist for the whole process.
        return fallback
    _system_metrics[name] = value
    return value


def dp(value):
    """Density-independent pixels -> integer pixels.

    Works before ``App.run()`` (falls back to system display metrics) so
    widgets can be constructed at import time.
    """
    host = _host
    if host is not None:
        try:
            density = host.density
        except Exception:
            density = _system_metric("density", 3.0)
    else:
        density = _system_metric("density", 3.0)
    return int(round(float(value) * density))


def sp(value):
    """Scaled pixels -> integer pixels."""
    host = _host
    if host is not None:
        try:
            density = host.scaled_density
        except Exception:
            density = _system_metric("scaledDensity", 3.0)
    else:
        density = _system_metric("scaledDensity", 3.0)
    return int(round(float(value) * density))
