"""Fine-grained reactive state with automatic dependency tracking."""

import threading
import traceback

_UNSET = object()
_local = threading.local()
_PERSISTED = {}
_PENDING_RESTORE = {}


def restore_persisted_state(snapshot):
    """Stage restored values for ``State(..., persist=...)`` instances.

    Existing registered states are updated immediately; states created later
    (for example inside route builders) pick up the saved value on creation.
    """
    if not isinstance(snapshot, dict):
        return
    for key, value in snapshot.items():
        name = str(key)
        state = _PERSISTED.get(name)
        if state is not None:
            try:
                state.set(value)
            except Exception:
                traceback.print_exc()
        else:
            _PENDING_RESTORE[name] = value


def export_persisted_state():
    """Return ``{key: value}`` for every registered persistent State."""
    out = {}
    for key, state in _PERSISTED.items():
        try:
            out[key] = state.get()
        except Exception:
            traceback.print_exc()
    return out


def _track_stack():
    stack = getattr(_local, "stack", None)
    if stack is None:
        stack = []
        _local.stack = stack
    return stack


def _safe_equal(a, b):
    try:
        return bool(a == b)
    except Exception:
        return a is b


def _safe_notify(callback, value):
    try:
        callback(value)
    except BaseException:
        traceback.print_exc()


def _publish(source, value, subs):
    """Settle the affected dependency graph before delivering user callbacks."""
    if not subs:
        return
    pending = set()
    queue = [subs]
    for callbacks in queue:
        for callback in callbacks:
            if getattr(callback, "__func__", None) is Computed._on_dep:
                node = callback.__self__
                if node not in pending:
                    pending.add(node)
                    with node._lock:
                        queue.append(tuple(node._subs))
    notifications = [(source, value, subs)]
    if pending:
        changed = {source}

        def refresh(node):
            if node not in pending:
                return
            pending.remove(node)
            deps = node._deps
            for dep in deps:
                if dep in pending:
                    refresh(dep)
            if changed.isdisjoint(deps):
                return
            try:
                result, listeners = node._compute()
            except BaseException:
                traceback.print_exc()
                return
            if listeners is not None:
                changed.add(node)
                notifications.append((node, result, listeners))

        # A dynamic branch may read a dependency that was absent last time.
        previous = getattr(_local, "refresh", None)
        _local.refresh = refresh
        try:
            while pending:
                refresh(next(iter(pending)))
        finally:
            _local.refresh = previous
    for node, result, callbacks in notifications:
        for callback in callbacks:
            if node._value is not result:
                break  # a reentrant write superseded this notification
            if getattr(callback, "__func__", None) is not Computed._on_dep:
                _safe_notify(callback, result)


class State:
    """Observable value. Reads record dependencies for :class:`Computed`."""

    __slots__ = ("_value", "_subs", "_lock", "_persist")

    def __init__(self, value=None, *, persist=None):
        key = None if persist is None else str(persist)
        if key:
            if key in _PENDING_RESTORE:
                value = _PENDING_RESTORE.pop(key)
        self._value = value
        self._subs = set()
        self._lock = threading.RLock()
        self._persist = key
        if key:
            _PERSISTED[key] = self

    def get(self):
        stack = _track_stack()
        if stack:
            stack[-1](self)
        return self._value

    def set(self, value):
        return self._write(value)

    def _write(self, value, transform=None):
        with self._lock:
            if transform is not None:
                value = transform(self._value)
            if _safe_equal(self._value, value):
                return self
            self._value = value
            subs = list(self._subs)
        _publish(self, value, subs)
        return self

    value = property(lambda self: self.get(), lambda self, value: self.set(value))

    def __call__(self):
        return self.get()

    def __repr__(self):
        return "State(%r)" % (self.get(),)

    def update(self, fn):
        """Apply a short, synchronous transform atomically. Notify after unlocking."""
        if not callable(fn):
            raise TypeError("State.update expects a callable")
        return self._write(None, fn)

    def modify(self, fn):
        return self.update(fn)

    def subscribe(self, callback):
        with self._lock:
            self._subs.add(callback)
        return lambda: self.unsubscribe(callback)

    on_change = subscribe

    def unsubscribe(self, callback):
        with self._lock:
            self._subs.discard(callback)

    def bind(self, callback=None):
        """Subscribe a callback (invoked immediately with the current value)."""
        if callback is None:
            return self
        callback(self.get())
        return self.subscribe(callback)

    def toggle(self):
        return self.update(lambda v: not v)

    def __iadd__(self, amount):
        self.update(lambda v: v + amount)
        return self

    def __isub__(self, amount):
        self.update(lambda v: v - amount)
        return self

    def __enter__(self):
        return self

    def __exit__(self, exc_type, exc, tb):
        return False


class Computed:
    """Derived value that tracks which States it read and recomputes eagerly."""

    __slots__ = ("_fn", "_deps", "_value", "_subs", "_lock", "_evaluating", "_explicit")

    def __init__(self, fn, deps=None):
        if not callable(fn):
            raise TypeError("Computed expects a callable")
        self._fn = fn
        self._deps = set()
        self._explicit = deps is not None
        self._value = _UNSET
        self._subs = set()
        self._lock = threading.RLock()
        self._evaluating = False
        if deps is not None:
            self._deps = {d for d in deps if isinstance(d, (State, Computed))}
            for dep in self._deps:
                dep.subscribe(self._on_dep)
        try:
            self.recompute()
        except BaseException:
            self.dispose()
            raise

    def _on_dep(self, _value=None):
        self.recompute()

    def _evaluate(self):
        found = set()

        def record(state):
            found.add(state)

        stack = _track_stack()
        stack.append(record)
        try:
            value = self._fn()
        finally:
            stack.pop()
        if not self._explicit:
            old = set(self._deps)
            for dep in old - found:
                dep.unsubscribe(self._on_dep)
            for dep in found - old:
                dep.subscribe(self._on_dep)
            self._deps = found
        return value

    def _compute(self):
        with self._lock:
            if self._evaluating:
                raise RuntimeError("cyclic Computed dependency")
            self._evaluating = True
            try:
                value = self._evaluate()
                changed = self._value is _UNSET or not _safe_equal(self._value, value)
                self._value = value
                subs = list(self._subs) if changed else None
            finally:
                self._evaluating = False
        return value, subs

    def recompute(self):
        value, subs = self._compute()
        _publish(self, value, subs)
        return value

    def get(self):
        refresh = getattr(_local, "refresh", None)
        if refresh is not None:
            refresh(self)
        if self._value is _UNSET:
            return self.recompute()
        stack = _track_stack()
        if stack:
            stack[-1](self)
        return self._value

    value = property(lambda self: self.get())

    def __call__(self):
        return self.get()

    def __repr__(self):
        return "Computed(%r)" % (self.get(),)

    def subscribe(self, callback):
        with self._lock:
            self._subs.add(callback)
        return lambda: self.unsubscribe(callback)

    on_change = subscribe

    def unsubscribe(self, callback):
        with self._lock:
            self._subs.discard(callback)

    def dispose(self):
        for dep in list(self._deps):
            dep.unsubscribe(self._on_dep)
        self._deps.clear()
        self._subs.clear()


def derived(*args):
    """Decorator/factory for Computed.

    Supported forms: ``derived(fn)``, ``@derived``, ``@derived(*deps)``.
    """
    if len(args) == 1 and callable(args[0]) and not isinstance(args[0], (State, Computed)):
        return Computed(args[0])

    def decorator(fn):
        return Computed(fn, deps=args)

    return decorator


def bind_value(thunk, callback, immediate=True):
    """Watch *thunk* dependencies and call *callback(value)* on changes."""
    computed = Computed(thunk)

    def on_change(value):
        callback(value)

    if immediate:
        callback(computed.get())
    unsubscribe = computed.subscribe(on_change)
    return computed, unsubscribe


def is_reactive(value):
    return isinstance(value, (State, Computed)) or callable(value)


def resolve_value(value):
    if isinstance(value, (State, Computed, State.__class__)):
        return value.get()
    if callable(value):
        return value()
    return value
