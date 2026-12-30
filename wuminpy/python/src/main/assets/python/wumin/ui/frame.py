"""Unified frame-budget scheduler for Python-driven UI work.

All framework work that must run on the Android main thread but may be split
across frames (progressive mount slices, deferred layout work, probes,
non-urgent cleanup) goes through :class:`FrameScheduler`.  It rides on the
same ``Choreographer`` callback as property updates so only one frame callback
is registered per vsync.

The scheduler budgets by refresh rate and learns the cost of each task kind
with an exponential moving average (history * 0.7 + current * 0.3):

    60 Hz -> 8 ms, 90 Hz -> 5 ms, 120 Hz -> 3 ms (initial UI budget)

After two deferrals a task joins the oldest-first queue at the front of the
next frame. This preserves a bounded frame even under constant high load.
"""

import threading
import time

from . import _errors

PRIORITY_HIGH = 0
PRIORITY_NORMAL = 1
PRIORITY_LOW = 2

NAME_HIGH = "high"
NAME_NORMAL = "normal"
NAME_LOW = "low"

_PRIORITY = {
    NAME_HIGH: PRIORITY_HIGH,
    NAME_NORMAL: PRIORITY_NORMAL,
    NAME_LOW: PRIORITY_LOW,
}


def resolve_priority(priority):
    if isinstance(priority, str):
        try:
            return _PRIORITY[priority]
        except KeyError:
            raise ValueError("unknown frame priority: %r" % (priority,))
    value = int(priority)
    if value not in (PRIORITY_HIGH, PRIORITY_NORMAL, PRIORITY_LOW):
        raise ValueError("frame priority must be 0..2")
    return value


def budget_for_refresh(hz, explicit=None):
    """Return the per-frame UI budget in milliseconds for a refresh rate."""
    if explicit is not None:
        return max(0.5, float(explicit))
    try:
        rate = float(hz)
    except (TypeError, ValueError):
        rate = 60.0
    if rate <= 0:
        rate = 60.0
    if rate <= 65.0:
        return 8.0
    if rate <= 95.0:
        return 5.0
    return 3.0


class FrameTask:
    __slots__ = ("fn", "priority", "owner", "key", "seq", "cost_ms", "deferrals",
                 "cancelled")

    def __init__(self, fn, priority, owner, key, seq):
        self.fn = fn
        self.priority = priority
        self.owner = owner
        self.key = key
        self.seq = seq
        self.cost_ms = 0.0
        self.deferrals = 0
        self.cancelled = False

    def cancel(self):
        self.cancelled = True


class FrameScheduler:
    """One Choreographer-driven scheduler shared by every Python UI task."""

    def __init__(self, host, refresh_hz=60.0, budget_ms=None):
        self.host = host
        self._explicit_budget = budget_ms
        self.refresh_hz = float(refresh_hz or 60.0)
        self.budget_ms = budget_for_refresh(self.refresh_hz, budget_ms)
        self._tasks = []
        self._active = set()
        self._lock = threading.Lock()
        self._seq = 0
        self._costs = {}
        self._pending = False
        self.frames = 0
        self.executed = 0
        self.deferred = 0
        self.over_budget_frames = 0
        self.max_frame_ms = 0.0
        self._frame_errors = 0

    # ---- configuration / stats ----

    def set_refresh_rate(self, hz):
        self.refresh_hz = float(hz or 60.0)
        self.budget_ms = budget_for_refresh(self.refresh_hz, self._explicit_budget)
        return self.budget_ms

    @property
    def pending_count(self):
        with self._lock:
            return (sum(not t.cancelled for t in self._tasks) +
                    sum(not t.cancelled for t in self._active))

    @property
    def has_work(self):
        return self.pending_count > 0

    def stats(self):
        return {
            "refresh_hz": round(self.refresh_hz, 2),
            "budget_ms": round(self.budget_ms, 2),
            "frames": self.frames,
            "executed": self.executed,
            "deferred": self.deferred,
            "errors": self._frame_errors,
            "over_budget_frames": self.over_budget_frames,
            "max_frame_ms": round(self.max_frame_ms, 3),
            "pending": self.pending_count,
            "costs": {str(k): round(v, 3) for k, v in self._costs.items()},
        }

    def reset_stats(self):
        self.frames = 0
        self.executed = 0
        self.deferred = 0
        self.over_budget_frames = 0
        self.max_frame_ms = 0.0
        self._frame_errors = 0

    # ---- scheduling ----

    def schedule(self, fn, priority=PRIORITY_NORMAL, owner=None, key=None):
        if self.host.destroyed:
            return None
        if not callable(fn):
            raise TypeError("frame task must be callable")
        priority = resolve_priority(priority)
        expected = self._costs.get(key) if key is not None else None
        with self._lock:
            if self.host.destroyed:
                return None
            task = FrameTask(fn, priority, owner, key, self._seq)
            self._seq += 1
            if expected is not None:
                task.cost_ms = float(expected)
            self._tasks.append(task)
        self._request_callback()
        return task

    def cancel_owner(self, owner):
        """Cancel every pending task belonging to *owner*; returns count."""
        with self._lock:
            count = 0
            for pending in (self._tasks, self._active):
                for task in pending:
                    if not task.cancelled and task.owner is owner:
                        task.cancel()
                        count += 1
            self._tasks = [t for t in self._tasks if not t.cancelled]
            return count

    def cancel_task(self, task):
        with self._lock:
            if task is None or task.cancelled or (task not in self._active and task not in self._tasks):
                return False
            task.cancel()
            self._tasks = [t for t in self._tasks if t is not task]
            return True

    def clear(self):
        with self._lock:
            for pending in (self._tasks, self._active):
                for task in pending:
                    task.cancel()
            self._tasks.clear()

    def _request_callback(self):
        if self.host.destroyed:
            return
        request = getattr(self.host, "_request_frame_callback", None)
        if request is not None:
            request()
            return
        if self._pending:
            return
        self._pending = True
        try:
            self.host._choreographer.postFrameCallback(self.host._frame_runner)
        except BaseException:
            self._pending = False
            _errors.print_error()

    def run_frame(self, frame_time_ns=None, frame_started=None):
        """Run ready tasks on the main thread within one frame budget."""
        self._pending = False
        if self.host.destroyed:
            self.clear()
            return
        with self._lock:
            if not self._tasks:
                return
            snapshot, self._tasks = self._tasks, []
            self._active.update(snapshot)
        self.frames += 1
        started = time.perf_counter() if frame_started is None else frame_started
        budget_ms = self.budget_ms
        deadline = started + budget_ms / 1000.0
        # Promote starved work instead of executing a whole backlog over budget.
        ordered = sorted(
            snapshot,
            key=lambda t: (-1 if t.deferrals >= 2 else t.priority, t.seq),
        )
        remaining = []
        executed_this_frame = 0
        for task in ordered:
            if task.cancelled or self.host.destroyed:
                continue
            now = time.perf_counter()
            remaining_ms = (deadline - now) * 1000.0
            # A task is deferrable only while there is a runnable alternative or
            # if it fits the budget itself.  Expensive tasks run once deferred
            # twice, so nothing starves forever.
            can_defer = (
                executed_this_frame > 0
                and remaining_ms > 0.0
                and task.cost_ms > 0.0
                and task.cost_ms > remaining_ms
                and task.cost_ms <= budget_ms * 0.9
                and task.deferrals < 2
            )
            if can_defer or (executed_this_frame and remaining_ms <= 0.2):
                task.deferrals += 1
                self.deferred += 1
                remaining.append(task)
                continue
            with self._lock:
                self._active.discard(task)
                if task.cancelled or self.host.destroyed:
                    continue
            t0 = time.perf_counter()
            executed_this_frame += 1
            try:
                task.fn()
                self.executed += 1
                task.deferrals = 0
            except BaseException:
                self._frame_errors += 1
                _errors.print_error()
            elapsed_ms = (time.perf_counter() - t0) * 1000.0
            if task.key is not None:
                previous = self._costs.get(task.key)
                if previous is None:
                    self._costs[task.key] = elapsed_ms
                else:
                    # expected_cost = history * 0.7 + current * 0.3
                    self._costs[task.key] = previous * 0.7 + elapsed_ms * 0.3
                task.cost_ms = self._costs[task.key]
        # Keep only runnable deferred/remaining tasks.
        with self._lock:
            self._active.difference_update(snapshot)
            self._tasks[:0] = [t for t in remaining if not t.cancelled]
        frame_ms = (time.perf_counter() - started) * 1000.0
        if frame_ms > budget_ms:
            self.over_budget_frames += 1
        if frame_ms > self.max_frame_ms:
            self.max_frame_ms = frame_ms
        if self._tasks:
            self._request_callback()

    # Backwards-compatible alias used by older host code.
    run_pending = run_frame
