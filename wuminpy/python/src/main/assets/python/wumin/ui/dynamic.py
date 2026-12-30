"""Reactive structural widgets: conditional rendering and keyed list building."""

from bisect import bisect_left
import inspect
import threading
import time

from wumin.jtypes import jint

from . import _creation, _errors
from .host import get_host
from .layouts import Column, FrameLayout, _TEXT_BATCH_MIN
from .props import GONE, VISIBLE
from .state import Computed, State
from .view import Widget, _MountBatch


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
        self._attached_visible = True
        super().__init__(*children, **props)

    def _prepare_reactive(self):
        self._cond_comp = _as_computed(self._condition, self)
        super()._prepare_reactive()
        self._cond_value = bool(self._cond_comp.get())

    def _initialize_view_main(self):
        self._attached_visible = self._cond_value
        super()._initialize_view_main()

    def _build_tree_main(self, parent=None):
        super()._build_tree_main(parent)
        if self._mode == "visible":
            self._apply_condition_main(self._cond_value)

    def _bind_reactive(self):
        super()._bind_reactive()
        if self._cond_comp is not None and "__show__" not in self._unsubs:
            def on_change(value=None):
                if self._disposed:
                    return
                visible = bool(self._cond_comp.get())
                if visible == self._cond_value:
                    return
                self._cond_value = visible
                if self._view is None:
                    self._attached_visible = visible
                    return  # Progressive build will read the updated condition.
                try:
                    get_host().update_structure(self, self._apply_condition_main, visible)
                except Exception:
                    _errors.print_error()

            self._unsubs["__show__"] = self._cond_comp.subscribe(on_change)
            on_change()  # The source may have changed during tree preparation.

    def _attach_child_view_main(self, child_view, child):
        # Hidden children still own their views and bindings. Attach them in
        # declaration order only when the condition becomes true.
        if self._mode != "mount" or self._attached_visible:
            super()._attach_child_view_main(child_view, child)

    def _apply_condition_main(self, visible):
        if self._disposed:
            return
        view = self._view
        if view is None:
            return
        if self._mode == "visible":
            view.setVisibility(VISIBLE if visible else GONE)
            return
        # The latest source can be several callbacks ahead of this action.
        self._attached_visible = visible
        if visible:
            for child in self._children:
                if child._view is None:
                    child._build_tree_main(self)
                try:
                    if child._view.getParent() is None:
                        self._attach_child_view_main(child._view, child)
                except Exception:
                    _errors.print_error()
        else:
            for child in self._children:
                if child._view is not None:
                    try:
                        view.removeView(child._view)
                    except Exception:
                        _errors.print_error()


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
    Change rows through the items source, never by editing the container.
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
        self._prepared_source = None
        self._refresh_on_mount = False
        self._rebuild_lock = threading.Lock()
        self._rebuilding = False
        self._pending_items = None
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

    def add_all(self, children):
        raise TypeError("For owns its rows; update the items source instead")

    def clear(self):
        raise TypeError("For owns its rows; set the items source to [] instead")

    def remove(self, child):
        raise TypeError("For owns its rows; update the items source instead")

    def __enter__(self):
        raise TypeError("For owns its rows; use the row factory instead")

    @property
    def stats(self):
        """Lightweight rebuild counters for diagnostics and benchmarks."""
        return dict(self._stats)

    @staticmethod
    def _materialize(value):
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
        try:
            super()._prepare_reactive()
            source = self._items_comp.get()
            keys, values, widgets, _ = self._rows(self._materialize(source))
        except BaseException:
            if self._items_comp in self._computed:
                self._computed.remove(self._items_comp)
                self._items_comp.dispose()
            self._items_comp = None
            raise
        # _rows validates the complete batch before taking ownership.
        for child in widgets:
            self._add_initial_child(child)
        self._prepared_source = source
        self._item_keys, self._item_values, self._item_widgets = keys, values, widgets

    def _bind_reactive(self):
        super()._bind_reactive()
        if self._items_comp is None or "__for__" in self._unsubs:
            return

        self._unsubs["__for__"] = self._items_comp.subscribe(self._items_changed)
        # Compare the raw source. Materializing an unchanged iterator twice
        # would turn a non-empty list into an empty one.
        prepared, self._prepared_source = self._prepared_source, None
        if self._items_comp.get() is not prepared:
            self._items_changed()

    def _notify_mounted(self):
        if self._refresh_on_mount:
            self._items_changed()

    def _items_changed(self, _value=None):
        if self._disposed:
            return
        # Progressive mounts subscribe before the native container exists.
        # Keep only the latest source until the tree is ready for a swap.
        self._refresh_on_mount = not self._mounted
        if self._refresh_on_mount:
            return
        try:
            items = self._materialize(self._items_comp.get())
            if get_host().update_structure(self, self._rebuild, items, immediate=True):
                self._stats["deferred"] += 1
        except Exception:
            _errors.print_error()

    def _rows(self, items):
        # Keep keys, values and widgets aligned even if a factory filters rows.
        old = {}
        # Pop indices in original order even for duplicate keys. Avoid a
        # full deque and a (value, widget) tuple per row on every update.
        for i in reversed(range(len(self._item_keys))):
            old.setdefault(self._item_keys[i], []).append(i)
        keys, values, widgets = [], [], []
        created = []
        ancestors = set()
        node = self
        while node is not None:
            ancestors.add(id(node))
            node = node._parent
        try:
            for index, item in enumerate(items):
                key = self._key_for(item, index)
                widget = None
                self._stats["rows_compared"] += 1
                matches = old.get(key)
                if matches:
                    previous_index = matches.pop()
                    previous = self._item_values[previous_index]
                    try:
                        same = bool(previous == item)
                    except Exception:
                        same = previous is item
                    if same:
                        widget = self._item_widgets[previous_index]
                        self._stats["rows_reused"] += 1
                if widget is None:
                    widget = self._make_widget(item, index)
                    if widget is not None:
                        created.append(widget)
                        self._stats["rows_created"] += 1
                if widget is not None:
                    keys.append(key)
                    values.append(item)
                    widgets.append(widget)
            if not items and self._empty is not None:
                empty = self._empty() if callable(self._empty) else self._empty
                if isinstance(empty, Widget):
                    if empty is not self._empty:
                        created.append(empty)
                    keys.append(("empty",))
                    values.append(None)
                    widgets.append(empty)
            # Initial mounting and subsequent rebuilds have the same ownership
            # rules. Reject the whole batch before assigning a single parent.
            current = {id(widget) for widget in widgets}
            if len(current) != len(widgets):
                raise ValueError("For factory returned the same widget for multiple rows")
            for widget in widgets:
                if id(widget) in ancestors:
                    raise ValueError("For row would create a cycle")
                retained = widget._parent is self and self._mounted and not widget._disposed
                if not retained and not widget._is_fresh_root():
                    raise ValueError("For cannot mount disposed widgets or widgets owned by another parent")
        except BaseException:
            # A factory/key error can happen after earlier rows were created.
            # They are not in self._item_widgets yet, so clean them here.
            for widget in created:
                try:
                    # A factory may return a widget owned by another parent,
                    # which validation would reject. It is not ours to dispose.
                    if id(widget) not in ancestors and widget._is_fresh_root():
                        widget._dispose_subtree()
                except Exception:
                    _errors.print_error()
            raise
        return keys, values, widgets, current

    def _rebuild(self, items):
        # Factories, subscriptions and disposal hooks can publish another
        # source value. Only one swap may own the old rows at any time.
        with self._rebuild_lock:
            if self._disposed:
                return
            if self._rebuilding:
                self._pending_items = items
                return
            self._rebuilding = True
        failure = None
        while True:
            try:
                self._rebuild_once(items)
            except BaseException as exc:
                # A failed factory may have published a valid replacement.
                # Process it before propagating the original failure.
                if failure is None:
                    failure = exc
            with self._rebuild_lock:
                items, self._pending_items = self._pending_items, None
                if items is None or self._disposed:
                    self._rebuilding = False
                    break
        if failure is not None:
            raise failure

    def _rebuild_once(self, items):
        started = time.perf_counter()
        old = self._item_widgets
        keys, values, widgets, current = self._rows(items)
        fresh = [widget for widget in widgets if not widget._mounted]
        with _MountBatch(fresh) as batch:
            if self._disposed:
                raise ValueError("For was disposed during row creation")
            batch.prepare()

            # A pure suffix change needs neither a move plan nor one JNI
            # call per row. Require an identical prefix of actual widgets:
            # matching keys alone do not imply unchanged content.
            prefix = len(widgets) - len(fresh)
            tail = (type(self) is For and prefix <= len(old)
                    and (not fresh or (len(fresh) >= _TEXT_BATCH_MIN
                                       and all(_creation.can_batch_text(w) for w in fresh)))
                    and all(widgets[i] is old[i] for i in range(prefix)))
            if tail:
                removed = old[prefix:]
            else:
                positions = {id(widget): i for i, widget in enumerate(old)}
                retained = _retained_rows(positions, widgets)
                removed = [widget for widget in old if id(widget) not in current]
            def restore_main():
                if self._disposed:
                    return
                self._view.removeAllViews()
                for index, widget in enumerate(old):
                    self._view.addView(widget._view, self._child_lp_main(widget, index))

            def swap_main():
                if self._disposed or any(widget._disposed for widget in fresh):
                    raise ValueError("cannot attach disposed For rows")
                if not tail:
                    for widget in fresh:
                        widget._build_tree_main(self)
                try:
                    if tail:
                        if removed:
                            self._view.removeViews(jint(prefix), jint(len(removed)))
                        if fresh:
                            for widget in fresh:
                                widget._claim_parent(self)
                            self._build_labels_main(fresh)
                        return
                    for index in reversed(range(len(old))):
                        if id(old[index]) not in retained:
                            self._view.removeViewAt(jint(index))
                    for index, widget in enumerate(widgets):
                        if id(widget) not in retained:
                            widget._claim_parent(self)
                            lp = self._child_lp_main(widget, index)
                            self._view.addView(widget._view, jint(index), lp)
                        elif self._spacing_px and ((index == 0) != (positions[id(widget)] == 0)):
                            widget._view.setLayoutParams(self._child_lp_main(widget, index))
                except BaseException:
                    restore_main()
                    raise

            try:
                if not tail or fresh or removed:
                    get_host().run_sync(swap_main)
                # Keep old subscriptions and key registrations alive until
                # every new row has bound. No mount hook runs before commit.
                try:
                    batch.bind()
                    if self._disposed:
                        raise ValueError("For was disposed during row binding")
                except BaseException:
                    get_host().run_sync(restore_main)
                    raise
            except BaseException:
                for widget in fresh:
                    if widget._parent is self:
                        widget._release_parent(self)
                raise
            self._children = list(widgets)
            self._item_keys, self._item_values, self._item_widgets = keys, values, widgets
            self._stats["rows_removed"] += len(removed)
            self._stats["rebuilds"] += 1
            for widget in removed:
                # Keep the detached placeholder for the next empty list.
                if widget is not self._empty:
                    widget._release_parent(self)
                    widget._dispose_subtree()
        self._stats["last_rebuild_ms"] = round(
            1000 * (time.perf_counter() - started), 3
        )

    def _dispose_contents(self):
        self._prepared_source = None
        if isinstance(self._empty, Widget) and self._empty._parent is self:
            self._empty._dispose_subtree()
        super()._dispose_contents()


def show(condition, *children, **props):
    return Show(condition, *children, **props)


def for_list(items, factory, **props):
    return For(items, factory, **props)
