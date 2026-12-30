"""Fine-grained reactive state with automatic dependency tracking."""

import threading

from . import _errors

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
                _errors.print_error()
        else:
            _PENDING_RESTORE[name] = value


def export_persisted_state():
    """Return ``{key: value}`` for every registered persistent State."""
    out = {}
    for key, state in _PERSISTED.items():
        try:
            out[key] = state.get()
        except Exception:
            _errors.print_error()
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
        _errors.print_error()


class _PendingWrite:
    """Only the latest writer may settle this source. Keep its published baseline."""

    __slots__ = ("original", "observed")

    def __init__(self, source):
        previous = source._pending
        self.original = source._value if previous is None else previous.original
        self.observed = previous is not None and previous.observed


class _ReactiveTransaction:
    __slots__ = ("depth", "pending", "flushing")

    def __init__(self):
        self.depth = 0
        self.pending = {}
        self.flushing = False


def _transaction():
    return getattr(_local, "transaction", None)


def begin_reactive_batch():
    """Join the current thread's explicit UI batch transaction."""
    tx = _transaction()
    if tx is None:
        tx = _ReactiveTransaction()
        _local.transaction = tx
    tx.depth += 1


def flush_reactive_updates():
    """Settle coalesced State writes at a batch boundary or synchronous read."""
    tx = _transaction()
    if tx is None or tx.flushing:
        return
    tx.flushing = True
    try:
        while tx.pending:
            pending, tx.pending = tx.pending, {}
            changes = []
            for source, write in pending.items():
                with source._lock:
                    if source._pending is not write:
                        continue  # superseded by another thread
                    source._pending = None
                    current = source._value
                    if _safe_equal(write.original, current):
                        if not write.observed:
                            continue
                        # A new or manually refreshed Computed may have cached
                        # an intermediate value. Direct listeners saw no change.
                        subs = tuple(cb for cb in source._subs if _is_dependency(cb))
                    else:
                        subs = tuple(source._subs)
                if subs:
                    changes.append((source, current, subs))
            if changes:
                _publish_many(changes)
    finally:
        tx.flushing = False


def end_reactive_batch():
    """Flush the outermost batch; nested batches only release their depth."""
    tx = _transaction()
    if tx is None:
        return
    if tx.depth > 0:
        tx.depth -= 1
    if tx.depth:
        return
    try:
        flush_reactive_updates()
    finally:
        if tx.depth == 0 and not tx.flushing and _transaction() is tx:
            _local.transaction = None


def _is_dependency(callback):
    return getattr(callback, "__func__", None) is Computed._on_dep


def _publish(source, value, subs):
    """Settle one eager write before delivering user callbacks."""
    _publish_many([(source, value, subs)])


def _publish_many(changes):
    """Settle a combined set of changed sources once, then notify listeners."""
    notifications = list(changes)
    pending = set()
    queue = [subs for _, _, subs in changes if subs]
    for callbacks in queue:
        for callback in callbacks:
            if _is_dependency(callback):
                node = callback.__self__
                if node not in pending:
                    pending.add(node)
                    with node._lock:
                        queue.append(tuple(node._subs))
    if pending:
        changed = {source for source, _, _ in changes}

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
                _errors.print_error()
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
            if isinstance(node, Computed) and node._disposed:
                break
            if node._value is not result:
                break  # a reentrant write superseded this notification
            if not _is_dependency(callback):
                _safe_notify(callback, result)


class State:
    """Observable value. Reads record dependencies for :class:`Computed`."""

    __slots__ = ("_value", "_subs", "_lock", "_persist", "_pending")

    def __init__(self, value=None, *, persist=None):
        key = None if persist is None else str(persist)
        if key:
            if key in _PENDING_RESTORE:
                value = _PENDING_RESTORE.pop(key)
        self._value = value
        self._subs = set()
        self._lock = threading.RLock()
        self._pending = None
        self._persist = key
        if key:
            _PERSISTED[key] = self

    def get(self):
        stack = _track_stack()
        if stack:
            with self._lock:
                if self._pending is not None:
                    self._pending.observed = True
                value = self._value
            stack[-1](self, value)
            return value
        return self._value

    def set(self, value):
        return self._write(value)

    def _write(self, value, transform=None):
        with self._lock:
            if transform is not None:
                value = transform(self._value)
            if _safe_equal(self._value, value):
                return self
            tx = _transaction()
            if tx is not None and not tx.flushing:
                if self._pending is None or self._pending is not tx.pending.get(self):
                    self._pending = tx.pending[self] = _PendingWrite(self)
                self._value = value
                return self
            # An eager write takes ownership even if another thread has an
            # open batch. Its next write must start from this published value.
            self._pending = None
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

    __slots__ = ("_fn", "_deps", "_value", "_subs", "_lock", "_evaluating",
                 "_explicit", "_compute_lock", "_disposed")

    def __init__(self, fn, deps=None):
        if not callable(fn):
            raise TypeError("Computed expects a callable")
        self._fn = fn
        self._deps = set()
        self._explicit = deps is not None
        self._value = _UNSET
        self._subs = set()
        self._lock = threading.RLock()
        # Serialize evaluations without blocking disposal on user code.
        self._compute_lock = threading.RLock()
        self._disposed = False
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

    def _evaluate(self, retry=True):
        reads = {}
        stack = _track_stack()
        # The first value matters if a source is read more than once.
        stack.append(reads.setdefault)
        try:
            try:
                value = self._fn()
            finally:
                stack.pop()
        except BaseException as error:
            # Keep new dependencies even on failure so later writes can recover.
            stale = self._replace_dependencies(reads)
            if not (stale and retry and isinstance(error, Exception)):
                raise
        else:
            if not self._replace_dependencies(reads) or not retry:
                return value
        # A first read raced a write before subscription. Retry once with the
        # new subscriptions active, without publishing the obsolete result.
        return self._evaluate(retry=False)

    def _replace_dependencies(self, reads):
        if self._explicit:
            return False
        # Never hold our subscription lock while calling another observable.
        with self._lock:
            if self._disposed:
                return False
            old = self._deps
        if old == reads.keys():
            return False
        found = set(reads)
        added = found - old
        for dep in added:
            dep.subscribe(self._on_dep)
        with self._lock:
            if self._disposed:
                # dispose() already detached old. Undo only our tentative adds.
                remove = added
            else:
                self._deps = found
                remove = old - found
        for dep in remove:
            dep.unsubscribe(self._on_dep)
        # Inspect the published object directly: get() here could flush a batch
        # or accidentally register the dependency with an outer Computed.
        return not self._disposed and any(dep._value is not reads[dep] for dep in added)

    def _compute(self):
        with self._compute_lock:
            if self._disposed:
                return self._value, None
            if self._evaluating:
                raise RuntimeError("cyclic Computed dependency")
            self._evaluating = True
            try:
                value = self._evaluate()
                changed = self._value is _UNSET or not _safe_equal(self._value, value)
                with self._lock:
                    if self._disposed:
                        return self._value, None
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
        tx = _transaction()
        if tx is not None and not tx.flushing:
            flush_reactive_updates()
        refresh = getattr(_local, "refresh", None)
        if refresh is not None:
            refresh(self)
        if self._value is _UNSET:
            return self.recompute()
        value = self._value
        stack = _track_stack()
        if stack:
            stack[-1](self, value)
        return value

    value = property(lambda self: self.get())

    def __call__(self):
        return self.get()

    def __repr__(self):
        return "Computed(%r)" % (self.get(),)

    def subscribe(self, callback):
        with self._lock:
            if self._disposed:
                return lambda: None
            self._subs.add(callback)
        return lambda: self.unsubscribe(callback)

    on_change = subscribe

    def unsubscribe(self, callback):
        with self._lock:
            self._subs.discard(callback)

    def dispose(self):
        with self._lock:
            if self._disposed:
                return
            self._disposed = True
            deps, self._deps = self._deps, set()
            self._subs.clear()
        for dep in deps:
            dep.unsubscribe(self._on_dep)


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
