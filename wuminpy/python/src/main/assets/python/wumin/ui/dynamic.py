"""Reactive structural widgets: conditional rendering and keyed list building."""

from bisect import bisect_left
from collections import deque
import inspect
import time
import traceback

from wumin.jtypes import jint

from .host import current_batch, get_host
from .layouts import Column, FrameLayout
from .props import GONE, VISIBLE
from .state import Computed, State
from .view import Widget, register_widget_key


def _as_computed(source, owner):
    if isinstance(source, (State, Computed)):
        return source
    if not callable(source):
        return State(source)
    comp = Computed(source)
    owner._computed.append(comp)
    return comp


class Show(FrameLayout):
    """Render children only when *condition* is truthy.

    ``mode="visible"`` toggles the container visibility (keeps child state),
    ``mode="mount"`` detaches/attaches child views to save layout cost.
    """

    def __init__(self, condition, *children, mode="visible", **props):
        if mode not in ("visible", "mount"):
            raise ValueError("Show mode must be 'visible' or 'mount'")
        self._condition = condition
        self._mode = mode
        self._cond_comp = None
        self._cond_value = True
        super().__init__(*children, **props)

    def _prepare_reactive(self):
        self._cond_comp = _as_computed(self._condition, self)
        super()._prepare_reactive()
        self._cond_value = bool(self._cond_comp.get())

    def _build_tree_main(self, parent=None):
        super()._build_tree_main(parent)
        self._apply_condition_main(self._cond_value)

    def _bind_reactive(self):
        super()._bind_reactive()
        if self._cond_comp is not None and "__show__" not in self._unsubs:
            def on_change(value=None):
                if self._disposed:
                    return
                self._cond_value = bool(self._cond_comp.get())
                try:
                    get_host().post(
                        lambda v=self._cond_value: self._apply_condition_main(v)
                    )
                except Exception:
                    traceback.print_exc()

            self._unsubs["__show__"] = self._cond_comp.subscribe(on_change)

    def _apply_condition_main(self, visible):
        view = self._view
        if view is None:
            return
        if self._mode == "visible":
            view.setVisibility(VISIBLE if visible else GONE)
            return
        if visible:
            for child in self._children:
                if child._view is None:
                    child._build_tree_main(self)
                try:
                    if child._view.getParent() is None:
                        self._attach_child_view_main(child._view, child)
                except Exception:
                    traceback.print_exc()
        else:
            for child in self._children:
                if child._view is not None:
                    try:
                        view.removeView(child._view)
                    except Exception:
                        traceback.print_exc()


def _retained_rows(old_positions, widgets):
    """Keep a longest ordered subsequence of existing views attached."""
    tails, indices, previous = [], [], {}
    for widget in widgets:
        key = id(widget)
        pos = old_positions.get(key)
        if pos is None:
            continue
        end = bisect_left(tails, pos)
        previous[key] = indices[end - 1] if end else None
        if end == len(tails):
            tails.append(pos)
            indices.append(key)
        else:
            tails[end], indices[end] = pos, key
    retained = set()
    key = indices[-1] if indices else None
    while key is not None:
        retained.add(key)
        key = previous[key]
    return retained


class For(Column):
    """Keyed list builder.

    ``items`` may be a ``State``/``Computed``/callable returning an iterable.
    ``factory(item)`` returns a widget for each item; ``key(item, index)``
    keeps widgets for unchanged keys across updates.  Removed widgets are
    disposed (their subscriptions and native listeners are released).
    """

    _batch_text_runs = True

    def __init__(self, items, factory, key=None, empty=None, **props):
        if not callable(factory):
            raise TypeError("For factory must be callable")
        self._items_src = items
        self._factory = factory
        self._key_fn = key
        self._indexed_key = False
        if key is not None:
            try:
                inspect.signature(key).bind(None, 0)
                self._indexed_key = True
            except (TypeError, ValueError):
                pass
        self._empty = empty
        self._items_comp = None
        self._item_widgets = []
        self._item_keys = []
        self._item_values = []
        self._stats = {
            "rebuilds": 0,
            "rows_compared": 0,
            "rows_reused": 0,
            "rows_created": 0,
            "rows_removed": 0,
            "deferred": 0,
            "last_rebuild_ms": 0.0,
        }
        super().__init__(**props)

    @property
    def stats(self):
        """Lightweight rebuild counters for diagnostics and benchmarks."""
        return dict(self._stats)

    def _current_items(self):
        comp = self._items_comp
        value = comp.get() if comp is not None else self._items_src
        if callable(value) and not isinstance(value, (State, Computed)):
            value = value()
        if value is None:
            return []
        return list(value)

    def _key_for(self, item, index):
        if self._key_fn is None:
            return ("i", index)
        return ("k", self._key_fn(item, index) if self._indexed_key else self._key_fn(item))

    def _make_widget(self, item, index):
        widget = self._factory(item)
        if widget is None:
            return None
        if not isinstance(widget, Widget):
            raise TypeError("For factory must return a Widget, got %r" % (type(widget).__name__,))
        return widget

    def _prepare_reactive(self):
        self._items_comp = _as_computed(self._items_src, self)
        super()._prepare_reactive()
        keys, values, widgets = self._rows(self._current_items())
        for child in widgets:
            self._add_initial_child(child)
        self._item_keys, self._item_values, self._item_widgets = keys, values, widgets

    def _bind_reactive(self):
        super()._bind_reactive()
        if self._items_comp is None or "__for__" in self._unsubs:
            return

        def on_change(_value=None):
            if self._disposed:
                return
            try:
                items = self._current_items()
                host = get_host()
                frame = current_batch()
                if frame is not None and frame.host is host:
                    # Explicit ui.batch(): keep only the last list state until
                    # the transaction flushes.  State subscribers and Computed
                    # still observed every intermediate change above.
                    self._stats["deferred"] += 1
                    frame.post_merged(
                        ("for", id(self)),
                        lambda items=items: self._deferred_rebuild(items),
                    )
                else:
                    self._rebuild(items)
            except Exception:
                traceback.print_exc()

        self._unsubs["__for__"] = self._items_comp.subscribe(on_change)

    def _deferred_rebuild(self, items):
        if self._disposed or self._view is None:
            return
        self._rebuild(items)

    def _rows(self, items):
        # Keep keys, values and widgets aligned even if a factory filters rows.
        old = {}
        for key, value, widget in zip(self._item_keys, self._item_values, self._item_widgets):
            old.setdefault(key, deque()).append((value, widget))
        keys, values, widgets = [], [], []
        for index, item in enumerate(items):
            key = self._key_for(item, index)
            widget = None
            self._stats["rows_compared"] += 1
            if old.get(key):
                previous, candidate = old[key].popleft()
                try:
                    same = bool(previous == item)
                except Exception:
                    same = previous is item
                if same:
                    widget = candidate
                    self._stats["rows_reused"] += 1
            if widget is None:
                widget = self._make_widget(item, index)
                if widget is not None:
                    self._stats["rows_created"] += 1
            if widget is not None:
                keys.append(key)
                values.append(item)
                widgets.append(widget)
        if not items and self._empty is not None:
            empty = self._empty() if callable(self._empty) else self._empty
            if isinstance(empty, Widget):
                keys.append(("empty",))
                values.append(None)
                widgets.append(empty)
        return keys, values, widgets

    def _rebuild(self, items):
        started = time.perf_counter()
        keys, values, widgets = self._rows(items)
        old = self._item_widgets
        positions = {id(widget): index for index, widget in enumerate(old)}
        current = {id(widget) for widget in widgets}
        if len(current) != len(widgets):
            raise ValueError("For factory returned the same widget for multiple rows")
        for widget in widgets:
            if widget._disposed or (widget._parent is not None and widget._parent is not self):
                raise ValueError("For cannot mount disposed widgets or widgets owned by another parent")
        retained = _retained_rows(positions, widgets)
        removed = [widget for widget in old if id(widget) not in current]
        fresh = [widget for widget in widgets if not widget._mounted]
        self._stats["rows_removed"] += len(removed)
        self._stats["rebuilds"] += 1

        def swap_main():
            # Prepare all replacement views before touching the visible rows.
            for widget in fresh:
                widget._build_tree_main(self)
            try:
                for index in reversed(range(len(old))):
                    if id(old[index]) not in retained:
                        self._view.removeViewAt(jint(index))
                for index, widget in enumerate(widgets):
                    if id(widget) not in retained:
                        widget._parent = self
                        lp = self._child_lp_main(widget, index)
                        self._view.addView(widget._view, jint(index), lp)
                    elif self._spacing_px and ((index == 0) != (positions[id(widget)] == 0)):
                        widget._view.setLayoutParams(self._child_lp_main(widget, index))
            except Exception:
                # A native attach can fail after some previous rows were removed.
                self._view.removeAllViews()
                for index, widget in enumerate(old):
                    self._view.addView(widget._view, self._child_lp_main(widget, index))
                raise

        try:
            for widget in fresh:
                widget._prepare_tree()
            get_host().run_sync(swap_main)
        except Exception:
            for widget in fresh:
                widget._parent = None
                widget._dispose_subtree()
            for row in old:
                for child in row._iter_tree():
                    register_widget_key(child._key, child)
            raise
        self._children = list(widgets)
        self._item_keys, self._item_values, self._item_widgets = keys, values, widgets
        for widget in removed:
            widget._parent = None
            # An explicit empty widget is reused on the next empty list.
            if widget is not self._empty:
                widget._dispose_subtree()
        for widget in fresh:
            widget._bind_reactive_tree()
        self._stats["last_rebuild_ms"] = round(
            1000 * (time.perf_counter() - started), 3
        )

    def _dispose_subtree(self):
        if isinstance(self._empty, Widget) and self._empty._parent is None:
            self._empty._dispose_subtree()
        super()._dispose_subtree()


def show(condition, *children, **props):
    return Show(condition, *children, **props)


def for_list(items, factory, **props):
    return For(items, factory, **props)
