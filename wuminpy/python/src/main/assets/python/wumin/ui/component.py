"""Reusable Python components built from wumin.ui widgets.

Usage::

    from wumin.ui import Component, Card, Column, Text, Button, State

    class Counter(Component):
        def build(self):
            count = State(0)
            return Card(Column(
                Text(count),
                Button("+1", on_click=lambda: count.set(count.get() + 1)),
            ))

    Counter(width="match_parent")

A component is a transparent wrapper: its native container is a plain
``FrameLayout`` holding the widget returned by :meth:`build`.  ``build`` runs
on the script thread the first time the component is mounted (or iterated),
while :meth:`on_mount` / :meth:`on_unmount` are optional lifecycle hooks.
Cleanup registered via ``self.component_scope`` or passed through
``self.scope`` is disposed when the component is disposed.
"""

import traceback

from .scope import Scope, pop_scope, push_scope
from .view import Widget, register_widget_key

_FrameLayout = None


def _frame_layout_class():
    global _FrameLayout
    if _FrameLayout is None:
        from wumin.bridge import JavaClass

        _FrameLayout = JavaClass("android.widget.FrameLayout")
    return _FrameLayout


class Component(Widget):
    """Base class for reusable Python UI components."""

    _lp_kind = "frame"
    _allow_children = True

    def __init__(self, **props):
        self._component_content = None
        self._component_built = False
        self._mount_notified = False
        self._component_scope = Scope(type(self).__name__)
        super().__init__(**props)
        self._cleanup.append(self._component_scope.dispose)

    @property
    def scope(self):
        """Scope tied to this component's lifetime (disposed with it)."""
        return self._component_scope

    @property
    def content(self):
        """The widget returned by :meth:`build` (building it if needed)."""
        self._ensure_built()
        return self._component_content

    def build(self):
        raise NotImplementedError("%s must implement build()" % (self._type_name,))

    def cleanup(self, fn):
        """Register a cleanup callback tied to this component's lifetime."""
        if not callable(fn):
            raise TypeError("cleanup expects a callable")
        return self._component_scope.add_close(fn)

    def _ensure_built(self):
        if self._component_built:
            return
        self._component_built = True
        push_scope(self._component_scope)
        try:
            content = self.build()
        finally:
            pop_scope(self._component_scope)
        if content is None:
            raise TypeError("%s.build() returned None" % (self._type_name,))
        if not isinstance(content, Widget):
            raise TypeError(
                "%s.build() must return a Widget, got %r"
                % (self._type_name, type(content).__name__)
            )
        if content._parent is not None:
            raise ValueError("widget %s already has a parent" % content._key)
        content._parent = self
        self._component_content = content

    def _iter_tree(self):
        self._ensure_built()
        yield self
        if self._component_content is not None:
            yield from self._component_content._iter_tree()
        for child in self._children:
            yield from child._iter_tree()

    def _create_view_main(self):
        return _frame_layout_class()(self._context_main())

    def _attach_child_view_main(self, child_view, child):
        try:
            index = self._children.index(child)
        except ValueError:
            index = 0
        lp = self._child_lp_main(child, index)
        self._view.addView(child_view, lp)

    def _build_tree_main(self, parent=None):
        self._ensure_built()
        if self._disposed:
            return
        self._parent = parent
        self._view = self._create_view_main()
        self._apply_prop_values_main()
        for event, handler in list(self._events.items()):
            if handler is not None:
                self._bind_event_main(event)
        content = self._component_content
        if content is not None:
            content._build_tree_main(self)
            lp = self._child_lp_main(content, 0)
            self._view.addView(content._view, lp)
        for child in self._children:
            child._build_tree_main(self)
            self._attach_child_view_main(child._view, child)
        self._after_build_main()
        self._mounted = True
        register_widget_key(self._key, self)

    def _notify_mounted(self):
        if self._mount_notified or self._disposed or not self._mounted:
            return
        self._mount_notified = True
        self._call_hook("on_mount")

    def _call_hook(self, name):
        fn = getattr(self, name, None)
        if callable(fn):
            try:
                fn()
            except Exception:
                traceback.print_exc()

    def _dispose_subtree(self):
        if self._disposed:
            return
        if self._mount_notified:
            self._mount_notified = False
            self._call_hook("on_unmount")
        content = self._component_content
        self._component_content = None
        if content is not None:
            content._dispose_subtree()
        super()._dispose_subtree()
