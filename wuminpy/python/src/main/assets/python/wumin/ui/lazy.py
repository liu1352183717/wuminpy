"""Virtualized list widgets backed by Android RecyclerView.

Only the widgets currently visible on screen are created as native Views, so
lists with thousands of rows keep a bounded number of Python/native objects.
"""

import traceback

from wumin.bridge import JavaClass
from wumin.jtypes import jint
from wumin.proxy import JavaProxyMeta

from .host import get_host
from .state import Computed, State
from .view import Widget

_RecyclerView = JavaClass("androidx.recyclerview.widget.RecyclerView")
_LinearLayoutManager = JavaClass("androidx.recyclerview.widget.LinearLayoutManager")
_PythonRecyclerViewBridge = JavaClass("com.wumin.ui.PythonRecyclerViewBridge")
_PythonRecyclerViewAdapter = JavaClass("com.wumin.ui.PythonRecyclerViewAdapter")
_PythonTextRecyclerViewAdapter = JavaClass("com.wumin.ui.PythonTextRecyclerViewAdapter")


class _Bridge(_PythonRecyclerViewBridge, metaclass=JavaProxyMeta):
    def bindItemView(self, holder_id, position):
        return self._controller.bind_item(holder_id, position)

    def recycleItemView(self, holder_id):
        self._controller.recycle(holder_id)


def _inputs(row):
    from .widgets import EditText

    fields = {}
    for widget in row._iter_tree():
        if not isinstance(widget, EditText):
            continue
        key = widget._field_key
        slot = ("index", len(fields)) if key is None else ("name", key)
        if slot in fields:
            raise ValueError("duplicate field_key in lazy row: %r" % (key,))
        fields[slot] = widget
    return fields


class _LazyController:
    # Android can discard a recycled holder without another callback. Keep
    # reusable subtrees independently of holder IDs, with a hard upper bound.
    _SPARE_LIMIT = 16

    def __init__(self, builder, key=None, update=None, retain_inputs=False, template=None):
        if retain_inputs and not callable(key):
            raise ValueError("retain_inputs requires a stable row key function")
        self.retain_inputs = retain_inputs
        self._keys = []
        self._bound_keys = {}
        self._drafts = {}
        self._builder = builder
        self._template = template
        self._templates = {}
        self._spares = []
        self._bind_seq = 0
        self._key = key
        self._update = update
        self._items = []
        self._views = {}
        self._disposed = False
        self._adapter = None

    def set_native_adapter(self, adapter):
        self._adapter = adapter

    def submit(self, items):
        if self._disposed:
            return
        new_items = list(items) if isinstance(items, (list, tuple)) else []
        keys = [self._key(item) for item in new_items] if self.retain_inputs else []
        live = set(keys)
        if self.retain_inputs and len(live) != len(keys):
            raise ValueError("duplicate lazy row key")
        old = self._items
        shared = min(len(old), len(new_items))
        same_prefix = all(old[i] == new_items[i] for i in range(shared))
        if self.retain_inputs:
            same_prefix = same_prefix and self._keys[:shared] == keys[:shared]
        # Commit the model and adapter notification together. RecyclerView
        # can bind or recycle holders while a script-thread update is pending.
        get_host().run_sync(lambda: self._submit_main(new_items, keys, live,
                                                       same_prefix and self._items is old))

    def _submit_main(self, new_items, keys, live, same_prefix):
        if self._disposed:
            return
        old_count = len(self._items)
        new_count = len(new_items)
        if self.retain_inputs:
            if not same_prefix:
                # Snapshot all old owners before any new holder can claim a
                # moved row. A later recycle callback must not overwrite it.
                for holder_id in list(self._bound_keys):
                    self._save_inputs(holder_id)
            self._drafts = {k: v for k, v in self._drafts.items() if k in live}
            self._bound_keys = {h: k for h, k in self._bound_keys.items() if k in live}
            self._keys = keys
        self._items = new_items
        if not new_items:
            self._drop_spares()
        adapter = self._adapter
        if adapter is None:
            return

        if same_prefix and new_count > old_count:
            adapter.notifyItemsInserted(old_count, new_count - old_count)
        elif same_prefix and new_count < old_count:
            adapter.notifyItemsRemoved(new_count, old_count - new_count)
        elif not same_prefix:
            adapter.setItemCount(new_count)

    def _save_inputs(self, holder_id):
        if holder_id not in self._bound_keys:
            return
        key = self._bound_keys.pop(holder_id)
        saved = {}
        for slot, field in _inputs(self._views[holder_id][0]).items():
            if field._view is None:
                continue
            value = field._resolved.get("text")
            initial = "" if value is None else str(value)
            draft = self._adapter.captureInput(field._view, initial)
            if draft is not None:
                saved[slot] = (initial, draft)
        if saved:
            self._drafts[key] = saved
        else:
            self._drafts.pop(key, None)

    def _restore_inputs(self, row, key):
        from .events import suppress_text

        saved = self._drafts.pop(key, {})
        for slot, field in _inputs(row).items():
            if slot not in saved or field._view is None:
                continue
            initial, draft = saved[slot]
            value = field._resolved.get("text")
            # State-backed fields always follow the current model. An external
            # edit while the row was absent invalidates the old draft.
            allow = "text" not in field._reactive and initial == ("" if value is None else str(value))
            suppress_text(field._view, True)
            try:
                self._adapter.restoreInput(field._view, draft, allow)
            finally:
                suppress_text(field._view, False)

    def _drop_spares(self):
        spares, self._spares = self._spares, []
        for _, child in spares:
            child._dispose_subtree()

    def dispose_all(self):
        self._disposed = True
        self._bound_keys.clear()
        self._drafts.clear()
        self._keys.clear()
        self._adapter = None
        self._items = []
        self._drop_spares()
        if self._template is not None:
            for entry in list(self._views.values()):
                try:
                    entry[0]._dispose_subtree()
                except Exception:
                    traceback.print_exc()
            self._views.clear()
            self._templates.clear()
            return
        for holder_id in list(self._views):
            try:
                self.recycle(holder_id)
            except Exception:
                traceback.print_exc()

    def recycle(self, holder_id):
        if self.retain_inputs and not self._disposed:
            self._save_inputs(holder_id)
        entry = self._views.pop(holder_id, None)
        if entry is not None:
            child = entry[0]
            child._row_token = False
            instance = self._templates.pop(holder_id, None)
            if (instance is not None and self._items and not self._disposed
                    and not child._disposed and len(self._spares) < self._SPARE_LIMIT):
                self._spares.append((instance, child))
            else:
                child._dispose_subtree()

    def _bind_template(self, holder_id, item):
        entry = self._views.pop(holder_id, None)
        instance = self._templates.pop(holder_id, None)
        if entry is not None and not entry[0]._disposed:
            child = entry[0]
        elif self._spares:
            instance, child = self._spares.pop()
        else:
            instance = self._template()
            child = instance.create()
            if not isinstance(child, Widget):
                raise TypeError("Lazy template create() must return a Widget")
            if child._mounted or child._disposed or child._parent is not None:
                raise ValueError("Lazy template create() must return a fresh root")
        child._row_token = False
        try:
            fresh = not child._mounted
            if fresh:
                child._prepare_tree()
                child._build_tree_main(None)
            self._bind_seq += 1
            try:
                instance.bind_version = self._bind_seq
            except (AttributeError, TypeError):
                pass
            instance.bind(item)
            if fresh:
                child._bind_reactive_tree()
        except BaseException:
            # A partially bound row must neither stay registered nor be reused.
            child._dispose_subtree()
            raise
        child._row_token = object()
        self._templates[holder_id] = instance
        self._views[holder_id] = (child, item)
        return child._view

    def bind_item(self, holder_id, position):
        # RecyclerView owns the holder. JNI wrappers change on each callback.
        if self._disposed or position < 0 or position >= len(self._items):
            self.recycle(holder_id)
            return None
        item = self._items[position]
        if self._template is not None:
            return self._bind_template(holder_id, item)
        current_child, current_item = self._views.get(holder_id, (None, None))
        same_owner = not self.retain_inputs or (
            holder_id in self._bound_keys and self._bound_keys[holder_id] == self._keys[position])
        if same_owner and current_child is not None and not current_child._disposed:
            if self._update is not None:
                current_child._row_token = False
                try:
                    self._update(current_child, item)
                except BaseException:
                    self.recycle(holder_id)
                    raise
                current_child._row_token = object()
                self._views[holder_id] = (current_child, item)
                return current_child._view
            if self._key is not None:
                try:
                    if self._key(current_item) == self._key(item) and current_item == item:
                        return current_child._view
                except Exception:
                    traceback.print_exc()
        self.recycle(holder_id)
        child = self._builder(item)
        if child is None:
            return None
        if not isinstance(child, Widget):
            raise TypeError("LazyList builder must return a Widget, got %r" % type(child).__name__)
        try:
            child._prepare_tree()
            child._build_tree_main(None)
            if self.retain_inputs:
                self._restore_inputs(child, self._keys[position])
                self._bound_keys[holder_id] = self._keys[position]
            if self._update is not None:
                child._row_token = object()
            child._bind_reactive_tree()
        except BaseException:
            self._bound_keys.pop(holder_id, None)
            child._dispose_subtree()
            raise
        self._views[holder_id] = (child, item)
        return child._view


class _TextListController:
    def __init__(self, title, subtitle=None):
        self._title = title
        self._subtitle = subtitle
        self._adapter = None

    def set_native_adapter(self, adapter):
        self._adapter = adapter

    def submit(self, items):
        values = list(items) if isinstance(items, (list, tuple)) else []
        titles = [str(self._title(item)) for item in values]
        if self._subtitle is None:
            subtitles = [""] * len(values)
        else:
            subtitles = [str(self._subtitle(item)) for item in values]
        adapter = self._adapter
        if adapter is None:
            return
        try:
            get_host().run_sync(lambda: adapter.setItems(titles, subtitles))
        except BaseException:
            traceback.print_exc()


def _bind_source(owner, source, controller):
    if callable(source) and not isinstance(source, (State, Computed)):
        source = source()
    if isinstance(source, (State, Computed)):
        owner._unsubs["lazy_source"] = source.subscribe(
            lambda *_: controller.submit(source.get())
        )
        controller.submit(source.get())
    else:
        controller.submit(source or [])


class LazyColumn(Widget):
    """Build rows on demand. With retain_inputs=True provide a unique key(item).

    Input drafts live until their row leaves the source or this list is disposed.
    Use field_key on Input for rows with a changing field order. State-backed
    text always follows the model. Use Input.bind_state for two-way updates.
    initial_batch > 0 limits rows added per layout until the first screen fills.
    It disables RecyclerView item animations. scroll_to reveals all positions.
    """
    _java_class_name = "androidx.recyclerview.widget.RecyclerView"
    _default_width = -1  # MATCH_PARENT
    _default_height = -1

    def __init__(self, source, builder=None, *, template=None, orientation="vertical", key=None,
                 update=None, retain_inputs=False, initial_batch=0, **props):
        if template is not None and builder is not None:
            raise ValueError("pass either builder or template, not both")
        if template is None and builder is None:
            raise TypeError("LazyColumn requires a builder or template")
        if template is not None:
            if not callable(template):
                raise TypeError("template must be a class or factory")
            if retain_inputs:
                raise ValueError("retain_inputs cannot be combined with template")
        if isinstance(initial_batch, str):
            if initial_batch != "auto":
                raise ValueError("initial_batch must be a nonnegative integer or 'auto'")
            auto_batch = True
            batch = -1
        else:
            auto_batch = False
            batch = int(initial_batch)
            if batch < 0:
                raise ValueError("initial_batch must be nonnegative")
        self._source = source
        self._builder = builder
        self._template = template
        self._orientation = orientation
        self._auto_batch = auto_batch
        self._initial_batch = batch
        self._controller = _LazyController(
            builder if template is None else (lambda item: None),
            key=key, update=update, retain_inputs=retain_inputs, template=template)
        self._adapter = None
        self._bridge = None
        super().__init__(**props)

    def _create_view_main(self):
        bridge = _Bridge()
        bridge._controller = self._controller
        adapter = _PythonRecyclerViewAdapter(bridge)
        recycler = adapter.createList(self._context_main(), jint(getattr(self, "_span_count", 0)),
                                      self._orientation == "vertical", self._controller.retain_inputs,
                                      jint(self._initial_batch))
        if self._template is not None:
            # Template rows keep their own widget tree, so RecyclerView only
            # needs to recycle holders straight into the pool for rebinding.
            recycler.setItemViewCacheSize(jint(0))
        self._controller.set_native_adapter(adapter)
        self._bridge = bridge
        self._adapter = adapter
        return recycler

    def _after_build_main(self):
        _bind_source(self, self._source, self._controller)

    def scroll_to(self, position):
        def scroll():
            if self._initial_batch:
                self._adapter.finishInitialBatch()
            self._view.scrollToPosition(jint(int(position)))
        get_host().run_sync(scroll)
        return self

    def _dispose_subtree(self):
        try:
            self._controller.dispose_all()
        finally:
            self._adapter = self._bridge = None
            super()._dispose_subtree()


class LazyTextList(Widget):
    _java_class_name = "androidx.recyclerview.widget.RecyclerView"
    _default_width = -1
    _default_height = -1

    def __init__(self, source, title, subtitle=None, **props):
        self._source = source
        self._title = title
        self._subtitle = subtitle
        self._controller = _TextListController(title, subtitle=subtitle)
        self._adapter = None
        super().__init__(**props)

    def _create_view_main(self):
        context = self._context_main()
        recycler = _RecyclerView(context)
        recycler.setLayoutManager(_LinearLayoutManager(context))
        adapter = _PythonTextRecyclerViewAdapter()
        recycler.setHasFixedSize(True)
        recycler.setAdapter(adapter)
        recycler.setItemViewCacheSize(40)
        self._controller.set_native_adapter(adapter)
        self._adapter = adapter
        return recycler

    def _after_build_main(self):
        _bind_source(self, self._source, self._controller)

    def scroll_to(self, position):
        host = get_host()
        host.run_sync(lambda: self._view.scrollToPosition(jint(int(position))))
        return self


class LazyGrid(LazyColumn):
    """Grid version of :class:`LazyColumn` backed by RecyclerView + GridLayoutManager."""

    def __init__(self, source, builder=None, span_count=2, *, template=None, initial_batch=0,
                 key=None, update=None, **props):
        self._span_count = max(1, int(span_count))
        super().__init__(source, builder, template=template, key=key, update=update,
                         initial_batch=initial_batch, **props)


Grid = LazyGrid
GridList = LazyGrid


def LazyList(source, builder=None, *, template=None, initial_batch=0, key=None, update=None,
             orientation="vertical", **props):
    return LazyColumn(
        source,
        builder,
        template=template,
        initial_batch=initial_batch,
        key=key,
        update=update,
        orientation=orientation,
        **props,
    )


def TextList(source, title, subtitle=None, **props):
    return LazyTextList(source, title, subtitle=subtitle, **props)
