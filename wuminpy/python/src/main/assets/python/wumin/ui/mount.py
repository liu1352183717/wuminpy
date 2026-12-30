"""Cancellable frame-split mounting for ordinary widget containers.

The regular build path (``Widget._build_tree_main`` / ``Widget._mount_tree``)
remains synchronous.  This module adds an opt-in progressive path that builds
an ordinary container tree in small main-thread slices (default 8 ms) aligned
to Choreographer frames.  Special containers (``For``/``Router``/custom
components) are treated as atomic subtrees so their own construction rules are
never bypassed.
"""
import threading
import time

from . import _errors
from ._creation import can_batch_text
from .host import get_host
from .layouts import (
    Card, Column, FrameLayout, HorizontalScroll, LinearLayoutBase, RelativeLayout, Row, Scroll,
    _TEXT_BATCH_MIN,
    _append_texts_main,
    _try_append_tree,
)
from .view import Widget, _MountBatch

DEFAULT_BUDGET_MS = 8.0
_TEXT_SLICE = 8
_SMALL_CONTAINER_MAX_WIDGETS = 4
_UNKNOWN_UNIT_ESTIMATE_MS = 2.0
_SLICE_GUARD_MS = 0.1
_OUTLIER_CAP_RATIO = 0.5
_TREE_COST_CAP_RATIO = 0.3
_TREE_SLICE_MAX_ROOTS = 8
_TREE_INITIAL_ROOTS = 2
_TREE_CANDIDATE_MAX_NODES = 8


def is_progressive_container(widget):
    """True for ordinary containers whose build can be split per child."""
    # Only these containers have been audited for exposing a partial subtree.
    # Inherited build methods alone do not make For, Router or user classes safe.
    return type(widget) in (Column, Row, Card, FrameLayout, RelativeLayout, Scroll, HorizontalScroll)


def is_small_atomic_container(widget):
    """True for small leaf-only containers that are cheaper as one unit.

    Building a Row(Text, Input) across three frames pays layout/requestLayout
    and scheduler overhead three times while the whole subtree costs less than
    a normal frame budget on a typical form row.  Nested progressive
    containers are left split so an unknown large child cannot be absorbed.
    """
    if not is_progressive_container(widget) or not widget._children:
        return False
    for child in widget._children:
        if is_progressive_container(child):
            return False
    return count_widgets(widget) <= _SMALL_CONTAINER_MAX_WIDGETS


def count_widgets(widget):
    return sum(1 for _ in widget._iter_tree())


def _shell_main(widget, parent):
    """Create a container's own view/properties/events before building children."""
    if widget._disposed:
        return False
    widget._claim_parent(parent)
    widget._initialize_view_main()
    from . import build_stats as _stats
    _stats.record_widget(type(widget).__name__)
    for event, handler in list(widget._events.items()):
        if handler is not None:
            widget._bind_event_main(event)
    widget._mark_mounted()
    return True


class _Frame:
    __slots__ = ("widget", "children", "index", "batching")

    def __init__(self, widget):
        self.widget = widget
        self.children = list(widget._children)
        self.index = 0
        self.batching = False


class MountJob:
    """Handle for a progressive mount; safe to inspect/cancel from script code."""

    def __init__(self, host, root, budget_ms, on_done=None, on_error=None, attach=None,
                 adaptive=False):
        self.host = host
        self.root = root
        self.budget_ms = float(budget_ms)
        self._budget_s = max(0.001, self.budget_ms / 1000.0)
        self._on_done = on_done
        self._on_error = on_error
        self._attach = attach
        self._frames = []
        self.adaptive = adaptive
        self._cost_ms = {}
        self._lock = threading.Lock()
        self._done_event = threading.Event()
        self._done = False
        self._cancel_requested = False
        self._running = False
        self._cancelled = False
        self.error = None
        self.error_traceback = None
        self._stats = {
            "widgets_built": 0,
            "containers": 0,
            "atomic_subtrees": 0,
            "text_batched": 0,
            "text_batch_calls": 0,
            "tree_batched": 0,
            "tree_batch_calls": 0,
            "slices": 0,
            "frames": 0,
            "budget_yields": 0,
            "predicted_yields": 0,
            "adaptive": adaptive,
            "root_build_ms": 0.0,
            "attach_ms": 0.0,
            "max_slice_ms": 0.0,
            "over_budget_slices": 0,
            "dropped_frames": 0,
            "max_unit_ms": 0.0,
            "over_budget_units": 0,
            "slow_units": [],
            "slice_log": [],
            "total_ms": 0.0,
            "budget_ms": self.budget_ms,
            "cancelled": False,
        }
        self._started_at = None

    # ---- public state ----

    @property
    def done(self):
        return self._done

    @property
    def cancelled(self):
        return self._cancelled

    @property
    def stats(self):
        out = dict(self._stats)
        out["slow_units"] = list(self._stats.get("slow_units") or [])
        out["slice_log"] = [dict(entry) for entry in (self._stats.get("slice_log") or [])]
        out["done"] = self._done
        out["cancelled"] = self._cancelled
        out["unit_costs_ms"] = {
            getattr(key, "__name__", str(key)): round(value, 3)
            for key, value in self._cost_ms.items()
        }
        return out

    def wait(self, timeout=None):
        return self._done_event.wait(timeout)

    def cancel(self):
        """Abort remaining work; pending callbacks never fire after cancel."""
        with self._lock:
            if self._done:
                return False
            self._cancel_requested = True
            running = self._running
        if not running:
            self._finish(cancelled=True)
        return True

    # ---- main-thread entry points ----

    def _start_main(self):
        with self._lock:
            if self._cancel_requested or self.host.destroyed:
                self._cancel_requested = True
            else:
                self._running = True
        if self._cancel_requested:
            self._finish(cancelled=True)
            return
        root = self.root
        self._started_at = time.perf_counter()
        try:
            if root._disposed:
                self._finish(cancelled=True)
                return
            started = time.perf_counter()
            if is_progressive_container(root):
                if not _shell_main(root, None):
                    self._finish(cancelled=True)
                    return
                self._frames.append(_Frame(root))
                self._stats["widgets_built"] += 1
                self._stats["containers"] += 1
            else:
                root._build_tree_main(None)
                self._stats["widgets_built"] += 1
                self._stats["atomic_subtrees"] += 1
            self._stats["root_build_ms"] = self._record_unit(type(root).__name__, started, "root")
            if self._attach is not None:
                attaching = time.perf_counter()
                self._attach()
                self._stats["attach_ms"] = self._record_unit("attach", attaching, "attach")
            self._run_slice(started, units=1)
        except BaseException as exc:  # noqa: BLE001 - surfaced through the job
            self._fail(exc)
        finally:
            with self._lock:
                self._running = False

    def _tick_main(self):
        with self._lock:
            if self._done:
                return
            if self._cancel_requested:
                self._running = False
            else:
                self._running = True
        if self._done:
            return
        if self._cancel_requested:
            self._finish(cancelled=True)
            return
        try:
            self._run_slice(time.perf_counter())
        except BaseException as exc:  # noqa: BLE001
            self._fail(exc)
        finally:
            with self._lock:
                self._running = False

    # ---- slice runner (main thread) ----

    def _record_unit(self, label, started, kind, cost_key=None, count=1):
        elapsed_ms = (time.perf_counter() - started) * 1000.0
        if cost_key is not None and count > 0:
            # Cost per widget. Keep first-use class loading outliers from
            # suppressing all work on later frames.
            cap = _TREE_COST_CAP_RATIO if cost_key == "tree_batch" else _OUTLIER_CAP_RATIO
            cost = min(self.budget_ms * cap, elapsed_ms / count)
            previous = self._cost_ms.get(cost_key)
            self._cost_ms[cost_key] = cost if previous is None else 0.6 * cost + 0.4 * previous
        if elapsed_ms > self._stats["max_unit_ms"]:
            self._stats["max_unit_ms"] = elapsed_ms
        if elapsed_ms > self.budget_ms:
            self._stats["over_budget_units"] += 1
            slow = self._stats["slow_units"]
            if len(slow) < 32:
                slow.append({
                    "kind": kind,
                    "label": label,
                    "ms": round(elapsed_ms, 2),
                })
        return elapsed_ms

    def _run_slice(self, started, units=0):
        completed = False
        stats = self._stats
        widgets0 = stats["widgets_built"]
        batches0 = stats["text_batch_calls"]
        batched0 = stats["text_batched"]
        try:
            completed = self._advance(started + self._budget_s, units)
        finally:
            elapsed_ms = (time.perf_counter() - started) * 1000.0
            stats["slices"] += 1
            stats["max_slice_ms"] = max(stats["max_slice_ms"], elapsed_ms)
            if elapsed_ms > self.budget_ms:
                stats["over_budget_slices"] += 1
            # Compatibility only: this counts long slices, not missed vsyncs.
            if elapsed_ms > 16.7:
                stats["dropped_frames"] += 1
            log = stats.setdefault("slice_log", [])
            if len(log) < 96:
                log.append({
                    "i": stats["slices"],
                    "at_ms": round((started - self._started_at) * 1000.0, 1) if self._started_at else 0.0,
                    "ms": round(elapsed_ms, 2),
                    "widgets": stats["widgets_built"] - widgets0,
                    "batch_calls": stats["text_batch_calls"] - batches0,
                    "text_batched": stats["text_batched"] - batched0,
                    "done": bool(completed),
                })
        if self._cancel_requested or self.root._disposed or self.host.destroyed:
            self._finish(cancelled=True)
        elif completed:
            self._finish()
        else:
            self._schedule_next()

    def _advance(self, deadline, units):
        while self._frames:
            if self._cancel_requested or self.root._disposed or self.host.destroyed:
                return False
            frame = self._frames[-1]
            parent = frame.widget
            if parent._disposed:
                self._frames.pop()
                continue
            if frame.index >= len(frame.children):
                self._frames.pop()
                if type(parent)._after_build_main is not Widget._after_build_main:
                    started = time.perf_counter()
                    parent._after_build_main()
                    self._record_unit(type(parent).__name__, started, "after_build")
                    units += 1
                continue
            child = frame.children[frame.index]
            if child._disposed or child._parent is not parent:
                frame.index += 1
                continue

            remaining = (deadline - time.perf_counter()) * 1000.0
            ready = child._mounted and child._view is not None
            batch_size = 0 if ready else self._batch_size(parent, frame, remaining, units)
            tree_size = (0 if ready or batch_size else
                         self._tree_batch_size(parent, frame, remaining))
            if batch_size:
                cost_key, unit_count = "text_batch", batch_size
            elif tree_size:
                cost_key, unit_count = "tree_batch", tree_size
            else:
                cost_key, unit_count = type(child), 1
            if units:
                if remaining <= 0.2:
                    self._stats["budget_yields"] += 1
                    return False
                estimate = self._cost_ms.get(cost_key)
                if estimate is None:
                    estimate = _UNKNOWN_UNIT_ESTIMATE_MS
                elif unit_count > 1:
                    estimate *= unit_count
                if remaining < estimate + _SLICE_GUARD_MS:
                    self._stats["predicted_yields"] += 1
                    self._stats["budget_yields"] += 1
                    return False

            started = time.perf_counter()
            frame.batching = bool(batch_size)
            if batch_size:
                run = frame.children[frame.index:frame.index + batch_size]
                _append_texts_main(parent, run)
                self._record_unit("Text*%d" % batch_size, started, "text_batch", cost_key, batch_size)
                frame.index += batch_size
                self._stats["widgets_built"] += batch_size
                self._stats["text_batched"] += batch_size
                self._stats["text_batch_calls"] += 1
            elif tree_size and _try_append_tree(
                    parent, frame.children[frame.index:frame.index + tree_size]):
                self._record_unit("Tree*%d" % tree_size, started, "tree_batch",
                                  "tree_batch", tree_size)
                frame.index += tree_size
                self._stats["widgets_built"] += tree_size
                self._stats["atomic_subtrees"] += tree_size
                self._stats["tree_batched"] += tree_size
                self._stats["tree_batch_calls"] += 1
            else:
                if ready:
                    kind = "prebuilt"
                elif (is_progressive_container(child) and child._children
                      and not is_small_atomic_container(child)):
                    if not _shell_main(child, parent):
                        frame.index += 1
                        continue
                    self._frames.append(_Frame(child))
                    self._stats["containers"] += 1
                    kind = "container"
                else:
                    child._build_tree_main(parent)
                    self._stats["atomic_subtrees"] += 1
                    kind = "atomic"
                parent._attach_child_view_main(child._view, child)
                frame.index += 1
                self._stats["widgets_built"] += 1
                self._record_unit(type(child).__name__, started, kind,
                                  type(child) if tree_size else cost_key)
            units += 1
        return True

    def _batch_size(self, parent, frame, remaining, units):
        if not isinstance(parent, LinearLayoutBase) or not type(parent).__dict__.get("_batch_text_runs"):
            return 0
        index = frame.index
        children = frame.children
        if not frame.batching and len(children) - index < _TEXT_BATCH_MIN:
            return 0
        # Inspect at most one batch. Scanning the entire tail on every frame
        # makes a long run of labels quadratic.
        size = 0
        for i in range(index, min(index + _TEXT_SLICE, len(children))):
            child = children[i]
            if child._parent is not parent or not can_batch_text(child):
                break
            size += 1
        # Finish the tail of an established batch via the same Java path.
        if not frame.batching and size < _TEXT_BATCH_MIN:
            return 0
        # Never split a batch by a noisy per-widget cost estimate: a Text
        # batch is cheap as a unit, and shrinking it multiplies JNI round
        # trips and frame count without reliably reducing frame time.
        return size

    def _tree_batch_size(self, parent, frame, remaining):
        """Choose a small run of sibling subtrees for one appendTree call."""
        if type(parent) not in (Column, Row, Card):
            return 0
        index = frame.index
        children = frame.children
        size = 0
        for i in range(index, min(index + _TREE_SLICE_MAX_ROOTS, len(children))):
            child = children[i]
            if (child._parent is not parent or child._mounted or child._view is not None
                    or type(child) not in (Column, Row, Card) or not child._children):
                break
            nodes = count_widgets(child)
            if nodes <= 1 or nodes > _TREE_CANDIDATE_MAX_NODES:
                break
            size += 1
        if not size:
            return 0
        estimate = self._cost_ms.get("tree_batch")
        if estimate is None:
            return min(size, _TREE_INITIAL_ROOTS)
        fit = int((remaining - _SLICE_GUARD_MS) / max(estimate, 0.05))
        # Zero means "not a tree candidate" to _advance. Keep one candidate
        # even if it won't fit, so it yields on the tree estimate instead of
        # falling through to a cheaper, unrelated single-widget estimate.
        return min(size, max(1, fit))

    def _schedule_next(self):
        self._stats["frames"] += 1
        if not self.host.post_frame(
            self._tick_main,
            priority=1,
            owner=self,
            key="mount_slice",
        ):
            self._finish(cancelled=True)

    # ---- completion ----

    def _finish(self, cancelled=False, error=None):
        with self._lock:
            if self._done:
                return
            self._done = True
            self._cancelled = bool(cancelled)
            self.error = error
            if error is not None:
                self.error_traceback = _errors.format_error(error)
            self._frames.clear()
        if self._started_at is not None:
            self._stats["total_ms"] = (time.perf_counter() - self._started_at) * 1000.0
        self._stats["cancelled"] = bool(cancelled)
        try:
            self.host.cancel_frame_owner(self)
        except Exception:
            pass
        self._done_event.set()
        root = self.root
        if getattr(root, "_mount_job", None) is self:
            root._mount_job = None
        if error is not None:
            print(self.error_traceback.rstrip(), file=__import__("sys").stderr)
            cb = self._on_error
            if cb is not None:
                self._post_callback(cb, self, error)
        elif not cancelled:
            # Progressive binding happens before native views exist.
            self._post_callback(root._notify_mount_tree)
            cb = self._on_done
            if cb is not None:
                self._post_callback(cb, self)

    def _fail(self, exc):
        self._finish(error=exc)

    def _post_callback(self, fn, *args):
        if self.host.destroyed:
            return
        try:
            self.host.post_callback(fn, *args)
        except Exception:
            _errors.print_error()


def start_progressive_mount(root, *, budget_ms=DEFAULT_BUDGET_MS, on_done=None,
                            on_error=None, attach=None, prepare=True, bind=True, adaptive=False):
    """Start mounting *root* in frame slices; returns its :class:`MountJob`."""
    if not isinstance(root, Widget):
        raise TypeError("mount root must be a Widget")
    if root._disposed:
        raise RuntimeError("cannot mount a disposed widget")
    if root._mounted or root._view is not None:
        raise RuntimeError("widget is already mounted")
    with _MountBatch((root,)) as batch:
        if prepare:
            batch.prepare()
        if bind:
            batch.bind()
        return _start_reserved(root, budget_ms=budget_ms, on_done=on_done,
                               on_error=on_error, attach=attach, adaptive=adaptive)


def _start_reserved(root, *, budget_ms, on_done, on_error=None, attach=None, adaptive=False):
    """Transfer a prepared root from the synchronous reservation to its job."""
    host = get_host()
    job = MountJob(host, root, budget_ms, on_done=on_done, on_error=on_error, attach=attach,
                   adaptive=adaptive)
    root._mount_job = job
    try:
        host.run_sync(job._start_main)
    except BaseException:
        if getattr(root, "_mount_job", None) is job:
            root._mount_job = None
        raise
    return job
