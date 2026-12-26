"""Lifecycle scopes with LIFO cleanup, timers and async launching."""

import asyncio
import inspect
import threading
import traceback
import weakref

_live_timers = weakref.WeakSet()

_local = threading.local()


def _stack():
    stack = getattr(_local, "stack", None)
    if stack is None:
        stack = []
        _local.stack = stack
    return stack


class Scope:
    """A cleanup scope.

    Registering a cleanup on a disposed scope runs it immediately so late
    registrations (e.g. async completions) never leak.
    """

    def __init__(self, name="scope", parent=None):
        self.name = name
        self.parent = parent if parent is not None else current_scope()
        self._cleanups = {}
        self._unlink = None
        self._disposed = False
        self._lock = threading.Lock()
        if self.parent is not None and self.parent is not self:
            self._unlink = self.parent.add_close(self.dispose)

    @property
    def disposed(self):
        return self._disposed

    def __enter__(self):
        _stack().append(self)
        return self

    def __exit__(self, exc_type, exc, tb):
        stack = _stack()
        if stack and stack[-1] is self:
            stack.pop()
        elif self in stack:
            stack.remove(self)
        # Scopes created with ``with`` are disposed on exit; child/component
        # scopes may be created without ``with`` for a longer lifetime.
        self.dispose()
        return False

    def add_close(self, fn):
        if fn is None:
            return lambda: None
        token = object()
        with self._lock:
            if self._disposed:
                run_now = True
            else:
                run_now = False
                self._cleanups[token] = fn
        if run_now:
            _invoke(fn)
        return lambda: self._remove(token)

    def _remove(self, token):
        with self._lock:
            self._cleanups.pop(token, None)

    def dispose(self):
        with self._lock:
            if self._disposed:
                return
            self._disposed = True
            cleanups = self._cleanups
            self._cleanups = {}
            unlink, self._unlink = self._unlink, None
        if unlink is not None:
            unlink()
        for fn in reversed(cleanups.values()):
            _invoke(fn)

    def track(self, obj, method="dispose"):
        """Register an object's dispose/close method for cleanup."""
        fn = getattr(obj, method, None)
        if callable(fn):
            self.add_close(fn)
        else:
            raise TypeError("object has no callable %s" % method)
        return obj

    # ---- resource helpers ----

    def on_cleanup(self, fn):
        if not callable(fn):
            raise TypeError("on_cleanup expects a callable")
        return self.add_close(fn)

    def watch(self, source, callback, immediate=True):
        """Subscribe *callback* to a State/Computed/callable while in scope."""
        from .state import Computed, State

        if not callable(callback):
            raise TypeError("watch callback must be callable")
        computed = None
        if isinstance(source, (State, Computed)):
            observable = source
        else:
            computed = Computed(source)
            observable = computed
        if immediate:
            try:
                callback(observable.get())
            except BaseException:
                traceback.print_exc()
        unsub = observable.subscribe(callback)

        def cleanup():
            try:
                unsub()
            except Exception:
                pass
            if computed is not None:
                computed.dispose()

        unlink = self.add_close(cleanup)

        def unwatch():
            unlink()
            cleanup()

        return unwatch

    def delay(self, seconds, fn, *args):
        """Run once on the script thread, unless cancelled before delivery."""
        return self._timer(max(0.0, float(seconds)), fn, args, repeat=False, immediate=False)

    def interval(self, seconds, fn, *args, immediate=False):
        """Run on the script thread until cancelled or disposed."""
        return self._timer(max(0.001, float(seconds)), fn, args, repeat=True, immediate=immediate)

    def _timer(self, seconds, fn, args, *, repeat, immediate):
        from .scheduler import get_scheduler

        if not callable(fn):
            raise TypeError("timer expects a callable")
        sched = get_scheduler()
        stopped = threading.Event()
        _live_timers.add(stopped)
        disarm = None

        def stop():
            stopped.set()
            _live_timers.discard(stopped)
            if disarm is not None:
                disarm()

        unlink = self.add_close(stop)

        def cancel():
            stop()
            unlink()

        def deliver():
            # Cancellation can happen after posting but before the App dequeues us.
            if self._disposed or stopped.is_set() or (sched is not None and sched.host.destroyed):
                return
            if not repeat:
                _live_timers.discard(stopped)
                unlink()
            try:
                fn(*args)
            except BaseException:
                traceback.print_exc()

        def tick():
            if self._disposed or stopped.is_set() or sched.host.destroyed:
                return
            sched.host.post_callback(deliver)
            if repeat:
                arm()

        def arm():
            nonlocal disarm
            disarm = sched.call_later(seconds, tick)
            if stopped.is_set():
                disarm()

        def fallback():
            # Scopes created outside App.run() have no UI event loop.
            while not stopped.wait(seconds):
                deliver()
                if not repeat or self._disposed:
                    break

        if stopped.is_set():
            return cancel
        try:
            if immediate:
                if sched is None:
                    deliver()
                else:
                    sched.host.post_callback(deliver)
            if not stopped.is_set():
                if sched is not None:
                    arm()
                else:
                    threading.Thread(target=fallback, name="wumin.ui.timer", daemon=True).start()
        except BaseException:
            cancel()
            raise
        return cancel

    def launch(self, awaitable_or_fn, *args, **kwargs):
        """Schedule a coroutine/async function on the App script loop."""
        from .scheduler import get_scheduler

        sched = get_scheduler()
        if sched is None:
            raise RuntimeError("async launch requires a running App")
        awaitable = awaitable_or_fn
        if not inspect.iscoroutine(awaitable):
            if asyncio.isfuture(awaitable):
                pass
            elif callable(awaitable):
                awaitable = awaitable(*args, **kwargs)
            else:
                raise TypeError("launch expects a coroutine or callable")
        task = sched.spawn(awaitable)
        unlink = self.add_close(task.cancel)
        task.add_done_callback(lambda _: unlink())
        return task


def _invoke(fn):
    try:
        fn()
    except BaseException:
        traceback.print_exc()


def current_scope():
    stack = _stack()
    for scope in reversed(stack):
        if not scope.disposed:
            return scope
    return None


def create_scope(name="scope", parent=None):
    """Create a scope bound to the current scope (without pushing)."""
    return Scope(name=name, parent=parent)


def on_cleanup(fn):
    """Register a cleanup in the current scope (no-op when there is none)."""
    scope = current_scope()
    if scope is None:
        return lambda: None
    return scope.add_close(fn)


def _require_scope(name):
    scope = current_scope()
    if scope is None:
        raise RuntimeError("%s requires an active UI scope (page/component/app)" % name)
    return scope


def interval(seconds, fn, *args, immediate=False):
    """Module-level alias using the current page/component/app scope."""
    return _require_scope("interval").interval(seconds, fn, *args, immediate=immediate)


def delay(seconds, fn, *args):
    """Module-level alias using the current page/component/app scope."""
    return _require_scope("delay").delay(seconds, fn, *args)


def launch(awaitable_or_fn, *args, **kwargs):
    """Module-level alias using the current page/component/app scope."""
    return _require_scope("launch").launch(awaitable_or_fn, *args, **kwargs)


def watch(source, callback, immediate=True):
    """Module-level alias using the current page/component/app scope."""
    return _require_scope("watch").watch(source, callback, immediate=immediate)


def push_scope(scope):
    _stack().append(scope)


def pop_scope(scope=None):
    stack = _stack()
    if not stack:
        return None
    if scope is None:
        return stack.pop()
    if stack and stack[-1] is scope:
        return stack.pop()
    if scope in stack:
        stack.remove(scope)
    return scope
