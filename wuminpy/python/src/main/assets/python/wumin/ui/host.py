"""UI host bridge: Android Activity <-> Python script thread.

The script runs on a Python thread (see PythonUIActivity).  All UI mutations are
posted to a single FIFO queue drained on the Android main thread by one reusable
Java Runnable proxy; lifecycle and input events come back through a Python
event queue and are handled by :class:`wumin.ui.app.App` on the script thread.
"""

import collections
import threading
import time

from wumin.bridge import JavaClass
from wumin.proxy import JavaProxyMeta
from wumin.util.context import (
    bind_script_window,
    call_script_window,
    get_application_context,
    get_current_activity,
    get_script_choreographer,
    get_script_display_metrics,
    get_script_refresh_hz,
)
from . import _errors
from . import state as _state
from .frame import (
    FrameScheduler,
    PRIORITY_HIGH,
    PRIORITY_LOW,
    PRIORITY_NORMAL,
)

Handler = JavaClass("android.os.Handler")
Looper = JavaClass("android.os.Looper")
_HostCallback = JavaClass("com.wumin.ui.UiEventSink$HostCallback")
Choreographer = JavaClass("android.view.Choreographer")


class _UiProxy(_HostCallback, metaclass=JavaProxyMeta):
    """Each role owns a distinct callback backed by the same compiled class."""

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
            # item[1] is the widget's internal event id, not its user-visible key.
            from .view import get_widget_by_event_id
            widget = get_widget_by_event_id(item[1])
            if widget is None or widget._disposed:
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


class _SyncCall:
    """Only the winner of the queue claim can execute or cancel the call."""

    __slots__ = ("host", "fn", "done", "result", "error")

    def __init__(self, host, fn):
        self.host = host
        self.fn = fn
        self.done = threading.Event()
        self.result = self.error = None

    def cancel_locked(self, error):
        self.fn = None
        self.error = error
        self.done.set()

    def __call__(self):
        with self.host._lock:
            if self not in self.host._waiting:
                return
            self.host._waiting.remove(self)
            fn, self.fn = self.fn, None
        try:
            self.result = fn()
        except BaseException as exc:
            self.error = exc
        finally:
            self.done.set()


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
        self._queued_structures = {}
        self._waiting = set()
        self._dispatch = threading.local()
        self._scheduled = False
        self._frame_scheduled = False
        self._frame_pending = False
        self._refresh_checked = False
        # Each instance stays scoped to this script. Keep separate owners so
        # close() can detach listeners and cancel queued work independently.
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
        # The Activity captures the main thread's Choreographer before START.
        # Presentation and floating windows can still resolve it on main.
        self._choreographer = get_script_choreographer(self.activity)
        if self._choreographer is None:
            self._choreographer = self.run_sync(Choreographer.getInstance)
        self.frame_scheduler = FrameScheduler(self)
        mark = _lap("choreographer", mark)
        set_sink = bind_script_window(self.activity, "setUiEventSink", "(Ljava/lang/Object;)V")
        if set_sink is not None:
            set_sink(self._sink)
        else:
            self.activity.setUiEventSink(self._sink)
        mark = _lap("set_sink", mark)
        self.init_timings["total"] = round((mark - t_begin) * 1000.0, 3)

    @property
    def app_context(self):
        if self._app_context is None:
            self._app_context = get_application_context()
        return self._app_context

    def configuration_changed(self):
        self._density = self._scaled_density = None
        _system_metrics.clear()
        from .theme import reapply_theme
        reapply_theme()

    def _load_density(self):
        if self._density is None:
            metrics = get_script_display_metrics(self.activity)
            if metrics is not None:
                self._density, self._scaled_density = metrics
                return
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
                rate = get_script_refresh_hz(self.activity)
                if rate is None:
                    display = self.activity.getWindowManager().getDefaultDisplay()
                    rate = float(display.getRefreshRate())
                self.frame_scheduler.set_refresh_rate(rate)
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
            _errors.print_error()
            return False
        return True

    def enable_back_handler(self):
        """Intercept the Android back button and report it as a lifecycle event."""
        try:
            set_back = bind_script_window(self.activity, "setBackHandler", "(ZLjava/lang/Object;)V")
            if set_back is not None:
                set_back(True, self._back)
            else:
                self.activity.setBackHandler(True, self._back)
        except Exception:
            _errors.print_error()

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

    def _current_frame(self):
        frame = current_batch()
        return frame if frame is not None and frame.host is self else None

    def post(self, fn):
        """Queue an action for the Android main thread (asynchronous, FIFO)."""
        if self.destroyed:
            return
        _state.flush_reactive_updates()
        frame = self._current_frame()
        if frame is not None:
            frame.post(fn)
            return
        self._enqueue(fn)

    def update_structure(self, owner, apply, value, *, immediate=False):
        """Order a structural update with property writes and explicit reads.

        Eager lists keep building on the caller thread unless a previous
        batch for the same owner is queued or already in a drain snapshot.
        """
        if self.destroyed or owner._disposed:
            return False
        frame = self._current_frame()
        key = id(owner)
        if immediate and frame is None:
            with self._lock:
                queued = key in self._queued_structures
            if not queued:
                apply(value)
                return False
        scope = getattr(self._dispatch, "scope", None)
        action = _StructureUpdate(owner, apply, value, scope)
        if frame is not None:
            frame.post_merged(action)
        else:
            self._enqueue(actions=[action])
            if immediate:
                self.sync()
        return True

    def post_prop(self, widget, prop, value):
        """Coalesce consecutive writes until vsync or the next ordered action."""
        if self.destroyed:
            return
        _state.flush_reactive_updates()
        frame = self._current_frame()
        scope = getattr(self._dispatch, "scope", None)
        if frame is not None:
            _append_prop(frame.actions, widget, prop, value, scope)
            return
        with self._lock:
            if self.destroyed:
                return
            _append_prop(self._actions, widget, prop, value, scope)
            if self._scheduled or self._frame_scheduled:
                return
            self._frame_scheduled = True
        if not self._request_frame_callback():
            with self._lock:
                if not self._scheduled:
                    self._frame_scheduled = False
            self._enqueue(lambda: None)

    def _enqueue(self, fn=None, *, actions=None):
        """Publish a complete batch atomically, preserving property groups."""
        with self._lock:
            if self.destroyed:
                raise RuntimeError("UI host is closed")
            if not self._scheduled:
                # Handler.post only schedules the Runnable. The drain takes
                # this same lock, so a rejection cannot publish orphan work.
                if not self.handler.post(self._runner):
                    raise RuntimeError("Android main handler rejected UI action")
                self._scheduled = True
            if actions:
                for action in actions:
                    if isinstance(action, _StructureUpdate):
                        self._queued_structures[action.key] = action
                self._actions.extend(actions)
            if fn is not None:
                if isinstance(fn, _SyncCall):
                    self._waiting.add(fn)
                self._actions.append(fn)

    def run_sync(self, fn, timeout=15.0):
        """Run *fn* after all preceding writes, including the current batch."""
        _state.flush_reactive_updates()
        if self.destroyed:
            raise RuntimeError("UI host is closed")
        on_main = self.is_main_thread()
        frame = self._current_frame()
        if on_main:
            # A nested read belongs to the active callback. Never steal work
            # submitted to the next snapshot by another producer.
            scope = getattr(self._dispatch, "scope", None)
            with self._lock:
                pending = _take_read_updates(self._actions, scope, frame)
            if pending:
                self._run_actions(pending)
            if frame is not None and frame.actions:
                self._run_actions(frame.take())
                # Inline callbacks may publish additional writes into this
                # still-open transaction. Keep arbitrary callbacks queued.
                if frame.actions:
                    followup = _take_read_updates(frame.actions, None, None)
                    if followup:
                        frame.end_segment()
                        self._run_actions(followup)
            if self.destroyed:
                raise RuntimeError("UI host is closed")
            return fn()
        call = _SyncCall(self, fn)
        # Publish the write set and the read under one lock. Another producer
        # cannot slip a write between the end of a batch and its reader.
        self._enqueue(call, actions=frame.take() if frame is not None else None)
        if not call.done.wait(timeout):
            with self._lock:
                if call in self._waiting:
                    self._waiting.remove(call)
                    call.cancel_locked(TimeoutError("timeout waiting for Android main thread"))
                elif not call.done.is_set():
                    raise TimeoutError("Android main thread action already running at timeout")
        if call.error is not None:
            raise call.error
        return call.result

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
        self._run_actions(actions)

    def _run_actions(self, actions):
        previous = getattr(self._dispatch, "scope", None)
        try:
            for action in actions:
                if self.destroyed:
                    break
                self._dispatch.scope = object()
                try:
                    action()
                except BaseException:
                    _errors.print_error()
                finally:
                    if isinstance(action, _StructureUpdate):
                        with self._lock:
                            if self._queued_structures.get(action.key) is action:
                                del self._queued_structures[action.key]
        finally:
            self._dispatch.scope = previous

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
            def _finish():
                handled, _ = call_script_window(self.activity, "finish", "()V")
                if not handled:
                    self.activity.finish()

            self.run_sync(_finish)
        except Exception:
            pass

    def take_saved_state(self):
        """Return the JSON snapshot restored after a process recreation, if any."""
        try:
            # The snapshot is written before this script thread starts (on a
            # recreated Activity it is restored in onCreate), so a direct field
            # read avoids a full main-thread round trip during startup.
            handled, value = call_script_window(
                self.activity, "takeUiSavedState", "()Ljava/lang/String;")
            if not handled:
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
            def _save():
                handled, _ = call_script_window(
                    self.activity, "setUiSavedState", "(Ljava/lang/String;)V", value)
                if not handled:
                    self.activity.setUiSavedState(value)

            self.run_sync(_save)
        except Exception:
            _errors.print_error()

    def close(self):
        if self.destroyed:
            return
        with self._lock:
            self.destroyed = True
            self._scheduled = False
            self._runner._host = None
            actions, self._actions = self._actions, []
            self._queued_structures.clear()
            for call in self._waiting:
                call.cancel_locked(RuntimeError("UI host is closed"))
            self._waiting.clear()
            # The native proxy registry can outlive this host. In-flight Android
            # events must neither retain the Activity nor enter a new event loop.
            self._sink._host = None
            self._back._host = None
            remove_frame = self._frame_pending
            self._frame_scheduled = False
            self._frame_pending = False
            proxy = self._frame_runner
            self._frame_runner = None
        actions.clear()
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
            clear_sink = bind_script_window(self.activity, "clearUiEventSink", "()V")
            if clear_sink is not None:
                clear_sink()
            else:
                self.activity.clearUiEventSink()
        except Exception:
            pass
        try:
            set_back = bind_script_window(self.activity, "setBackHandler", "(ZLjava/lang/Object;)V")
            if set_back is not None:
                set_back(False, None)
            else:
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


_MIN_UPDATE_BATCH = 8
_UPDATE_BATCH_LIMIT = 256
_OP_TEXT = 1
_OP_TEXT_COLOR = 2
_OP_BACKGROUND = 3
_OP_ALPHA = 4
_OP_VISIBILITY = 5
_OP_PADDING = 6
_OP_WIDTH = 7
_OP_HEIGHT = 8
_OP_MARGIN = 9
_BATCH_INFO = None
_PROPERTY_BATCH = None


def _batch_info():
    global _BATCH_INFO
    if _BATCH_INFO is None:
        from .widgets import Button, EditText, ImageView, TextView
        from .layouts import (
            Card, Column, Divider, FrameLayout, HorizontalScroll,
            RelativeLayout, Row, Scroll, Spacer,
        )
        generic = frozenset((
            TextView, Button, EditText, ImageView, Card, Column, Row, Spacer,
            FrameLayout, RelativeLayout, Scroll, HorizontalScroll, Divider,
        ))
        _BATCH_INFO = ((TextView, Button), (TextView, Button, EditText),
                       Card, generic, (Column, Row, Card))
    return _BATCH_INFO


def _batch_op_code(widget, prop, value):
    """Return a Java op only when every setter effect matches the normal path."""
    text_types, color_types, card_type, generic, linear_parents = _batch_info()
    cls = type(widget)
    if prop == "text":
        if (cls in text_types and not widget._events
                and (value is None or type(value) in (str, int, float, bool))):
            return _OP_TEXT
        return 0
    if prop == "text_color":
        return _OP_TEXT_COLOR if cls in color_types else 0
    if cls not in generic:
        return 0
    if prop == "background":
        # Card owns a combined GradientDrawable style; FAB/Chip subclasses are
        # already excluded by the exact-type check above.
        return 0 if cls is card_type else _OP_BACKGROUND
    if prop == "alpha":
        return _OP_ALPHA
    if prop == "visibility":
        return _OP_VISIBILITY
    if prop == "padding":
        return _OP_PADDING
    if prop in ("width", "height", "margin"):
        parent = widget._parent
        if parent is None or type(parent) not in linear_parents or parent._view is None:
            return 0
        return _OP_WIDTH if prop == "width" else _OP_HEIGHT if prop == "height" else _OP_MARGIN
    return 0


def _apply_one(widget, prop, value):
    if widget._disposed or widget._view is None:
        return
    try:
        widget._apply_prop_main(prop, value, initial=False)
    except Exception:
        _errors.print_error()


def _flush_text_updates(run):
    if len(run) >= _MIN_UPDATE_BATCH:
        from . import build_stats
        from .layouts import _TextBatch
        from .props import color_int, text_value
        from wumin.jtypes import jint_array, jobject_array

        # Finish conversion before touching Android. Invalid values fall back
        # to the normal per-setter error handling, with no duplicate writes.
        try:
            views, texts, colors = [], [], []
            for widget, prop, value in run:
                if widget._disposed or widget._view is None:
                    continue
                views.append(widget._view)
                if prop == "text":
                    texts.append(text_value(value))
                    colors.append(0)
                else:
                    texts.append(None)
                    colors.append(color_int(value))
            args = (jobject_array(views, "android.widget.TextView"),
                    jobject_array(texts, "java.lang.String"), jint_array(colors))
        except Exception:
            pass
        else:
            _TextBatch.update(*args)
            build_stats.record_update_batch(len(views))
            return
    for item in run:
        _apply_one(*item)


def _legacy_text_run(run):
    from .widgets import Button, TextView
    for widget, prop, value in run:
        if not (type(widget) in (TextView, Button) and not widget._events
                and prop in ("text", "text_color")
                and (value is None or type(value) in (str, int, float, bool))):
            return False
    return True


def _flush_property_updates(run, codes):
    """Send mixed plain properties in one strongly typed Java call."""
    global _PROPERTY_BATCH
    from . import build_stats
    from .props import color_int, margins_tuple, size_value, text_value, visibility_int
    from wumin.jtypes import jfloat_array, jint_array, jobject_array

    try:
        views, ops, values, floats, texts, insets = [], [], [], [], [], []
        layout_updates = []
        for (widget, prop, value), op in zip(run, codes, strict=True):
            if widget._disposed or widget._view is None:
                continue
            views.append(widget._view)
            ops.append(op)
            values.append(0)
            floats.append(0.0)
            texts.append(None)
            insets.extend((0, 0, 0, 0))
            index = len(values) - 1
            if op == _OP_TEXT:
                texts[index] = text_value(value)
            elif op in (_OP_TEXT_COLOR, _OP_BACKGROUND):
                values[index] = color_int(value)
            elif op == _OP_ALPHA:
                floats[index] = float(value)
            elif op == _OP_VISIBILITY:
                values[index] = visibility_int(value)
            elif op == _OP_PADDING:
                insets[-4:] = margins_tuple(value)
            elif op in (_OP_WIDTH, _OP_HEIGHT):
                values[index] = int(size_value(value))
                layout_updates.append((widget, prop, value))
            elif op == _OP_MARGIN:
                left, top, right, bottom = margins_tuple(value)
                parent = widget._parent
                # Linear spacing only distinguishes the first child. Scanning
                # every preceding sibling for every margin makes a batch quadratic.
                if parent._spacing_px and parent._children and parent._children[0] is not widget:
                    if parent._orientation_value == "vertical":
                        top += parent._spacing_px
                    else:
                        left += parent._spacing_px
                insets[-4:] = (left, top, right, bottom)
                layout_updates.append((widget, prop, value))
        if not views:
            return
        args = (jobject_array(views, "android.view.View"), jint_array(ops),
                jint_array(values), jfloat_array(floats),
                jobject_array(texts, "java.lang.String"), jint_array(insets))
    except Exception:
        # Validate and convert the whole group first. On any failure, normal
        # per-setter handling applies each write exactly once with isolation.
        for item in run:
            _apply_one(*item)
        return
    for widget, prop, value in layout_updates:
        widget._layout_props[prop] = value
    if _PROPERTY_BATCH is None:
        from wumin.bridge import JavaClass
        _PROPERTY_BATCH = JavaClass("com.wumin.ui.PythonPropertyBatch")
    _PROPERTY_BATCH.update(*args)
    build_stats.record_update_batch(len(views))


def _flush_updates(run, codes):
    if len(run) >= _MIN_UPDATE_BATCH:
        if _legacy_text_run(run):
            _flush_text_updates(run)
            return
        _flush_property_updates(run, codes)
        return
    for item in run:
        _apply_one(*item)


class _PropertyUpdates(dict):
    """One contiguous group of property setters. A callback ends the group."""

    __slots__ = ("scope",)

    def __call__(self):
        if len(self) < _MIN_UPDATE_BATCH:
            for item in self.values():
                _apply_one(*item)
            return
        # Keep ordering across custom setters, editable text, listener
        # callbacks and conversion failures. Never sort across a read barrier.
        run, codes = [], []
        for item in self.values():
            op = _batch_op_code(*item)
            if op:
                run.append(item)
                codes.append(op)
                if len(run) < _UPDATE_BATCH_LIMIT:
                    continue
            if run:
                _flush_updates(run, codes)
                run.clear()
                codes.clear()
            if not op:
                _apply_one(*item)
        if run:
            _flush_updates(run, codes)


def _take_read_updates(actions, scope, frame):
    """Take this reader's writes up to the first ordered callback.

    A worker may have queued its next frame before a nested main-thread
    setter. Preserve unrelated worker writes for that frame, but do not
    replay an older value over one committed by this read.
    """
    end = 0
    while end < len(actions) and isinstance(actions[end], (_PropertyUpdates, _StructureUpdate)):
        end += 1
    if not end:
        return None
    if scope is None:
        pending = actions[:end]
        del actions[:end]
        return pending
    newer = set()
    if end == len(actions) and frame is not None:
        for group in frame.actions:
            if isinstance(group, _StructureUpdate):
                newer.add(group.key)
                continue
            if not isinstance(group, _PropertyUpdates):
                break
            newer.update(group)
    pending, deferred = [], []
    for i in reversed(range(end)):
        group = actions[i]
        if isinstance(group, _StructureUpdate):
            if group.scope is scope or group.key in newer:
                pending.append(group)
                newer.add(group.key)
            else:
                deferred.append(group)
        elif group.scope is scope:
            pending.append(group)
            newer.update(group)
        else:
            if newer:
                for key in newer.intersection(group):
                    del group[key]
            if group:
                deferred.append(group)
    actions[:end] = reversed(deferred)
    pending.reverse()
    return pending


def _append_prop(actions, widget, prop, value, scope):
    if (not actions or not isinstance(actions[-1], _PropertyUpdates)
            or actions[-1].scope is not scope):
        group = _PropertyUpdates()
        group.scope = scope
        actions.append(group)
    updates = actions[-1]
    key = (id(widget), prop)
    # Last-write ordering matters for setters affecting the same native state.
    updates.pop(key, None)
    updates[key] = (widget, prop, value)


class _StructureUpdate:
    """A widget update that may be committed by a synchronous main read."""

    __slots__ = ("owner", "key", "apply", "value", "scope")

    def __init__(self, owner, apply, value, scope):
        self.owner = owner
        self.key = id(owner)
        self.apply = apply
        self.value = value
        self.scope = scope

    def __call__(self):
        if not self.owner._disposed and self.owner._view is not None:
            self.apply(self.value)


class _BatchFrame:
    __slots__ = ("host", "actions", "_merged")

    def __init__(self, host):
        self.host = host
        self.actions = []
        self._merged = {}

    def post(self, fn):
        # A plain callback/read boundary ends the current coalescing group.
        self.actions.append(fn)
        self.end_segment()

    def end_segment(self):
        self._merged.clear()

    def post_merged(self, action):
        previous = self._merged.get(action.key)
        if previous is None:
            self.actions.append(action)
            self._merged[action.key] = action
        else:
            previous.value = action.value

    def take(self):
        actions, self.actions = self.actions, []
        self.end_segment()
        return actions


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
        _state.begin_reactive_batch()
        stack.append(self._frame)
        return self

    def __exit__(self, exc_type, exc, tb):
        stack = _batch_stack()
        reactive_error = None
        try:
            _state.end_reactive_batch()
        except BaseException as exc:
            reactive_error = exc
            _errors.print_error()
        if stack and stack[-1] is self._frame:
            stack.pop()
        if self._frame is not None and self._outer is None and self._frame.actions:
            try:
                self._frame.host._enqueue(actions=self._frame.take())
            except BaseException:
                _errors.print_error()
                if exc_type is None:
                    raise
        if reactive_error is not None and exc_type is None:
            raise reactive_error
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
    from .theme import _sync_configuration
    _sync_configuration(host is not None)
    return host


def current_host():
    """Return the active script host, including a standalone overlay host."""
    return _host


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
    from .theme import _sync_configuration
    _sync_configuration(False)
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
