"""Composite and platform controls: Tabs, NavigationRail, SwipeRefresh."""

from wumin.bridge import JavaClass
from wumin.proxy import JavaProxyMeta
from wumin.jtypes import jint

from . import _errors
from .layouts import Column, FrameLayout, Row
from .host import get_host
from .state import Computed, State, resolve_value
from .view import Widget, invoke_handler
from .props import PropDef, color_jint
from .widgets import TextView
from . import events as _events

def _swipe_layout():
    return JavaClass("androidx.swiperefreshlayout.widget.SwipeRefreshLayout")


class _Selector:
    """Shared single-selection behaviour for index-based composite controls."""

    def _selector_init(self, items, selected=None, on_change=None):
        if items is None:
            raise TypeError("%s requires items" % type(self).__name__)
        self._items = [str(item) for item in items]
        self._select_source = selected
        self._on_change = on_change
        try:
            initial = int(resolve_value(selected)) if selected is not None else 0
        except Exception:
            initial = 0
        if not self._items:
            initial = -1
        self._selected_index = max(0, min(len(self._items) - 1, initial)) if self._items else -1

    def _selector_watch(self):
        if isinstance(self._select_source, (State, Computed)) and "__selector__" not in self._unsubs:
            def _on_state(_value=None):
                try:
                    value = int(resolve_value(self._select_source))
                except Exception:
                    value = 0
                value = max(0, min(len(self._items) - 1, value)) if self._items else -1
                if self._disposed or self._selected_index == value:
                    return
                self._selected_index = value
                self._selector_sync()
            self._unsubs["__selector__"] = self._select_source.subscribe(_on_state)
            # Selection may have changed between construction and mounting.
            _on_state()

    def select(self, index, notify=True):
        if index < 0 or index >= len(self._items):
            return self
        self._selected_index = int(index)
        if isinstance(self._select_source, State):
            self._select_source.set(self._selected_index)
        self._selector_sync()
        if notify and self._on_change is not None:
            invoke_handler(
                self._on_change, self._selected_index,
                label="%s.on_change" % type(self).__name__,
            )
        return self

    def selected_index(self):
        return self._selected_index

    def _tab_click(self, index):
        def _click():
            self.select(index)
        return _click

    def _selector_sync(self):
        for idx, tab in enumerate(self._tab_widgets):
            active = idx == self._selected_index
            try:
                tab.set_prop("text_color", "@primary" if active else "@on_surface_variant")
                tab.set_prop("background", "@primary_container" if active else "@surface")
            except Exception:
                _errors.print_error()


class _MaterialSelector(_Selector):
    """Single-selection adapter for Material menu-backed views."""

    _LISTENER_IFACE = "com.google.android.material.navigation.NavigationBarView$OnItemSelectedListener"
    _ITEM_ID_BASE = 0x5100

    def _material_init(self, items, selected, on_change):
        self._selector_init(items, selected, on_change)
        self._nav_listener = None
        self._syncing = False

    def _fill_menu_main(self, view):
        menu = view.getMenu()
        menu.clear()
        for idx, label in enumerate(self._items):
            menu.add(jint(0), jint(self._ITEM_ID_BASE + idx), jint(idx), str(label))
        try:
            view.setLabelVisibilityMode(jint(1))
        except Exception:
            pass

    def _attach_material_listener_main(self, view):
        owner = self

        class _NavListener(JavaClass(owner._LISTENER_IFACE), metaclass=JavaProxyMeta):
            def onNavigationItemSelected(self, item):
                try:
                    idx = int(item.getItemId()) - owner._ITEM_ID_BASE
                    if owner._disposed or idx < 0 or idx >= len(owner._items):
                        return True
                    if not owner._syncing:
                        get_host().post_callback(owner._on_nav_user_selected, idx)
                    return True
                except Exception:
                    _errors.print_error()
                    return False

        self._nav_listener = _events.bind_owned(self, view, _NavListener(), "setOnItemSelectedListener")

    def _on_nav_user_selected(self, idx):
        if self._disposed:
            return
        self.select(idx, notify=True)

    def _selector_sync(self):
        view = self._view
        if view is None or self._disposed:
            return
        owner = self

        def _apply():
            v = owner._view
            if v is None or owner._disposed:
                return
            idx = owner._selected_index
            if idx < 0:
                return
            owner._syncing = True

            def _reset():
                owner._syncing = False

            try:
                v.setSelectedItemId(jint(owner._ITEM_ID_BASE + idx))
            except Exception:
                _errors.print_error()
            finally:
                get_host().post(_reset)

        get_host().post(_apply)


class Tabs(Widget, _Selector):
    """Material 3 tab layout (``com.google.android.material.tabs.TabLayout``).

    ``items`` is a list of labels, ``selected`` accepts an int or :class:`State`
    holding the selected index, and ``on_change`` receives the new index.
    """

    _java_class_name = "com.google.android.material.tabs.TabLayout"
    _default_width = "match_parent"
    _default_height = "wrap_content"
    _allow_children = False

    def __init__(self, items=None, *, selected=0, on_change=None, **props):
        self._selector_init(items, selected, on_change)
        self._tab_listener = None
        self._syncing = False
        props.setdefault("background", "@surface")
        super().__init__(**props)

    def _after_build_main(self):
        super()._after_build_main()
        view = self._view
        if view is None:
            return
        try:
            for label in self._items:
                view.addTab(view.newTab().setText(str(label)))
        except Exception:
            _errors.print_error()
        owner = self

        class _TabListener(
            JavaClass("com.google.android.material.tabs.TabLayout$OnTabSelectedListener"),
            metaclass=JavaProxyMeta,
        ):
            def onTabSelected(self, tab):
                try:
                    if owner._disposed:
                        return
                    idx = int(tab.getPosition())
                    if idx < 0 or idx >= len(owner._items):
                        return
                    if not owner._syncing:
                        get_host().post_callback(owner._on_tab_user_selected, idx)
                except Exception:
                    _errors.print_error()

            def onTabUnselected(self, tab):
                pass

            def onTabReselected(self, tab):
                pass

        try:
            self._tab_listener = _events.bind_owned(
                self, view, _TabListener(), "addOnTabSelectedListener", "removeOnTabSelectedListener")
        except Exception:
            _errors.print_error()
        self._selector_watch()
        self._selector_sync()

    def _on_tab_user_selected(self, idx):
        if self._disposed:
            return
        self.select(idx, notify=True)

    def _selector_sync(self):
        if self._view is None or self._disposed:
            return
        owner = self

        def _apply():
            v = owner._view
            if v is None or owner._disposed:
                return
            idx = owner._selected_index
            if idx < 0:
                return
            try:
                tab = v.getTabAt(jint(idx))
                if tab is None:
                    return
                owner._syncing = True

                def _reset():
                    owner._syncing = False

                try:
                    tab.select()
                finally:
                    get_host().post(_reset)
            except Exception:
                _errors.print_error()

        get_host().post(_apply)


class SwipeRefresh(Widget):
    """Pull-to-refresh container backed by ``androidx.swiperefreshlayout``."""

    _allow_children = True

    _OWN_PROPS = {
        **Widget._OWN_PROPS,
        "refreshing": PropDef("refreshing", kind="bool", setter=None),
    }

    def __init__(self, child=None, *, on_refresh=None, refreshing=False, **props):
        if child is not None and not isinstance(child, Widget):
            raise TypeError("SwipeRefresh child must be a Widget")
        if "refreshing" not in props:
            props["refreshing"] = refreshing
        if child is not None:
            super().__init__(child, **props)
        else:
            super().__init__(**props)
        if on_refresh is not None:
            self._events["refresh"] = on_refresh

    def _create_view_main(self):
        return _swipe_layout()(self._context_main())

    def _apply_prop_main(self, name, value, initial=False):
        if name == "refreshing":
            if self._view is not None:
                try:
                    self._view.setRefreshing(bool(value))
                except Exception:
                    _errors.print_error()
            return
        super()._apply_prop_main(name, value, initial)

    def _attach_child_view_main(self, child_view, child):
        if self._view is None or child_view is None:
            return
        lp = JavaClass("android.view.ViewGroup$LayoutParams")(jint(-1), jint(-1))
        self._view.addView(child_view, lp)

    def _bind_event_main(self, event):
        if event == "refresh":
            if event in self._bound_events:
                return
            view = self._view

            class _RefreshProxy(
                JavaClass("androidx.swiperefreshlayout.widget.SwipeRefreshLayout$OnRefreshListener"),
                metaclass=JavaProxyMeta,
            ):
                def onRefresh(self):
                    try:
                        _events._emit(view, "refresh")
                    except Exception:
                        _errors.print_error()

            self._refresh_listener = _events.bind_owned(self, view, _RefreshProxy(), "setOnRefreshListener")
            _events.register(view, "refresh", self._event_id)
            self._bound_events.add("refresh")
            return
        super()._bind_event_main(event)

    def _after_build_main(self):
        super()._after_build_main()
        try:
            self._view.setColorSchemeColors(color_jint("@primary"))
        except Exception:
            pass

    def set_refreshing(self, value=True):
        self.set_prop("refreshing", bool(value))
        return self

    def is_refreshing(self):
        return bool(resolve_value(self._reactive.get("refreshing", self._plain.get("refreshing", False))))


class _MaterialNav(_MaterialSelector, Widget):
    """Material navigation component backed by a menu."""

    def __init__(self, items=None, *, selected=0, on_change=None, **props):
        self._material_init(items, selected, on_change)
        props.setdefault("background", "@surface_container")
        super().__init__(**props)

    def _after_build_main(self):
        super()._after_build_main()
        view = self._view
        if view is None:
            return
        self._fill_menu_main(view)
        self._attach_material_listener_main(view)
        self._selector_watch()
        self._selector_sync()


class BottomNav(_MaterialNav):
    """Material 3 bottom navigation bar (``BottomNavigationView``)."""

    _java_class_name = "com.google.android.material.bottomnavigation.BottomNavigationView"
    _default_width = "match_parent"
    _default_height = "wrap_content"
    _allow_children = False


class NavigationRail(_MaterialNav):
    """Material 3 navigation rail (``NavigationRailView``)."""

    _java_class_name = "com.google.android.material.navigationrail.NavigationRailView"
    _default_width = "wrap_content"
    _default_height = "match_parent"
    _allow_children = False


class ViewStub(FrameLayout):
    """Lazy container: build its content only when :meth:`inflate` is called.

    ``builder`` is a callable returning a Widget; ``stub_layout`` may be a raw
    XML string, a local XML file path, a compiled layout resource id, or a
    ``@layout/name`` reference registered in ``stub_resources``.
    """

    def __init__(
        self,
        builder=None,
        *,
        stub_layout=None,
        stub_handlers=None,
        stub_resources=None,
        **props,
    ):
        if builder is not None and not callable(builder):
            raise TypeError("ViewStub builder must be callable")
        self._stub_builder = builder
        self._stub_layout = stub_layout
        self._stub_handlers = stub_handlers
        self._stub_resources = stub_resources
        self._inflated_widget = None
        self._inflating = False
        super().__init__(**props)

    @property
    def inflated(self):
        return self._inflated_widget is not None

    def get_inflated(self):
        return self._inflated_widget

    def _build_stub_widget(self):
        if self._stub_builder is not None:
            widget = self._stub_builder()
        else:
            from . import xml as _xml

            source = self._stub_layout
            if isinstance(source, str):
                text = source.strip()
                if text.startswith("@layout/"):
                    if self._stub_resources is None:
                        raise ValueError(
                            "ViewStub @layout reference requires stub_resources"
                        )
                    text = self._stub_resources.get_layout(text)
                    if text is None:
                        raise KeyError("layout %r not registered" % source)
                    source = text
                elif not text.lstrip().startswith("<") and "\n" not in text:
                    # plain layout name registered on the resolver
                    if self._stub_resources is not None:
                        found = self._stub_resources.get_layout(text)
                        if found is not None:
                            source = found
            widget = _xml.inflate(
                source,
                handlers=self._stub_handlers,
                resources=self._stub_resources,
            )
        if not isinstance(widget, Widget):
            raise TypeError("ViewStub content must be a Widget")
        return widget

    def inflate(self):
        if self._inflated_widget is not None:
            return self._inflated_widget
        if self._disposed or self._inflating:
            raise RuntimeError("ViewStub is disposed or already inflating")
        self._inflating = True
        try:
            child = self._build_stub_widget()
            self.add(child)
            if child._parent is not self or child._disposed:
                raise RuntimeError("ViewStub content was removed during inflation")
            self._inflated_widget = child
            return child
        finally:
            self._inflating = False

    def remove(self, child):
        if child is self._inflated_widget:
            self._inflated_widget = None
        return super().remove(child)

    def clear(self):
        self._inflated_widget = None
        return super().clear()

    def _dispose_contents(self):
        self._inflated_widget = None
        super()._dispose_contents()
