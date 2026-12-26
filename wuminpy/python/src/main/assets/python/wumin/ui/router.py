"""Page routing and simple application scaffolds for wumin.ui."""

import inspect
import traceback

import asyncio

from wumin.bridge import JavaClass
from wumin.proxy import JavaProxyMeta

from .host import get_host
from .layouts import Column, FrameLayout, Row
from .view import Widget, invoke_handler
from .widgets import Button, Text, FloatingActionButton
from .anim import SharedElementTransition, resolve_transition
from .scope import Scope, pop_scope, push_scope


def _accepts_args(fn, *args):
    """Choose a supported signature without retrying a failing user callback."""
    try:
        signature = inspect.signature(fn)
    except (ValueError, TypeError):
        return True
    try:
        signature.bind(*args)
    except TypeError:
        return False
    return True


class RouteHandle:
    """Result handle returned by :meth:`Router.push`."""

    __slots__ = ("path", "params", "result", "_callbacks", "_done", "transition")

    def __init__(self, path, params=None):
        self.path = path
        self.params = params or {}
        self.result = None
        self._callbacks = []
        self._done = False
        self.transition = None

    def then(self, callback):
        if not callable(callback):
            raise TypeError("RouteHandle.then expects a callable")
        if self._done:
            callback(self.result)
        else:
            self._callbacks.append(callback)
        return self

    on_result = then

    def _resolve(self, result):
        if self._done:
            return
        self._done = True
        self.result = result
        for callback in list(self._callbacks):
            try:
                callback(result)
            except BaseException:
                traceback.print_exc()
        self._callbacks.clear()

    def is_done(self):
        return self._done

    def __await__(self):
        """Allow ``result = await router.push("/select")``."""
        if self._done:
            async def _resolved():
                return self.result

            return _resolved().__await__()
        loop = asyncio.get_running_loop()
        future = loop.create_future()

        def _on_result(result):
            def _set():
                if not future.done():
                    future.set_result(result)

            try:
                loop.call_soon_threadsafe(_set)
            except RuntimeError:
                pass

        self.then(_on_result)
        return future.__await__()


class Page(Column):
    """A page widget with optional title bar and page lifecycle hooks."""

    def __init__(
        self,
        *children,
        title=None,
        on_create=None,
        on_destroy=None,
        on_back=None,
        on_show=None,
        on_hide=None,
        on_save_state=None,
        on_restore_state=None,
        **props,
    ):
        all_children = list(children)
        if title is not None:
            bar = Row(
                Text(str(title), text_size="20sp", text_color="#222222"),
                padding="12dp",
            )
            all_children.insert(0, bar)
        super().__init__(*all_children, **props)
        self._page_scope = None
        self._route_created = False
        self._route_visible = False
        self.page_title = title
        self.page_on_create = on_create
        self.page_on_destroy = on_destroy
        self.page_on_back = on_back
        self.page_on_show = on_show
        self.page_on_hide = on_hide
        self.page_on_save_state = on_save_state
        self.page_on_restore_state = on_restore_state

    def _call_hook(self, name, *args):
        fn = getattr(self, name, None)
        if fn is None:
            return None
        scope = getattr(self, "_page_scope", None)
        if scope is None:
            scope = getattr(self, "_widget_scope", None)
        pushed = scope is not None and not scope.disposed
        if pushed:
            push_scope(scope)
        try:
            return fn(*args)
        except BaseException:
            traceback.print_exc()
            return None
        finally:
            if pushed:
                pop_scope(scope)

    def _dispose_subtree(self):
        if self._disposed:
            return
        if self._route_created:
            self._route_created = False
            if self._route_visible:
                self._route_visible = False
                self._call_hook("page_on_hide")
            self._call_hook("page_on_destroy")
        super()._dispose_subtree()
        scope = getattr(self, "_page_scope", None)
        if scope is not None:
            try:
                scope.dispose()
            except BaseException:
                traceback.print_exc()


class Router(FrameLayout):
    """Stack-based page router usable as the root widget of an App."""

    def __init__(self, routes=None, initial=None, transition=None, **props):
        self.routes = dict(routes or {})
        self.initial = initial
        self._default_transition = transition
        self._stack = []
        self._guards = []
        super().__init__(**props)

    def set_transition(self, transition):
        """Set the default page transition (None/str/Transition instance)."""
        self._default_transition = transition
        return self

    def add_route(self, path, builder):
        if not callable(builder):
            raise TypeError("route builder must be callable")
        self.routes[str(path)] = builder
        return self

    route = add_route

    def add_guard(self, guard):
        """Register a navigation guard.

        ``guard(path, params)`` (or ``guard(path)``) may return:
        - ``True`` / ``None`` to allow navigation
        - ``False`` to block it
        - a route path string to redirect to that path
        """
        if not callable(guard):
            raise TypeError("route guard must be callable")
        self._guards.append(guard)
        return self

    guard = add_guard

    def _run_guards(self, path, params):
        for guard in self._guards:
            try:
                result = guard(path, params) if _accepts_args(guard, path, params) else guard(path)
            except Exception:
                traceback.print_exc()
                return False, path
            if result is False:
                return False, path
            if isinstance(result, str) and result and result != path:
                path = result
        return True, path

    def _show_page(self, widget, transition=None):
        self._set_visible(widget, True)
        if isinstance(widget, Page) and not widget._route_visible:
            widget._route_visible = True
            widget._call_hook("page_on_show")
        t = resolve_transition(transition)
        if t is not None and getattr(widget, "_view", None) is not None:
            t.enter(widget)

    def _hide_page(self, widget):
        self._set_visible(widget, False)
        if isinstance(widget, Page) and widget._route_visible:
            widget._route_visible = False
            widget._call_hook("page_on_hide")

    def start(self, path=None):
        target = path or self.initial or next(iter(self.routes), None)
        if target is None:
            raise RuntimeError("Router has no routes")
        self.push(target, {})
        return self

    @property
    def current(self):
        return self._stack[-1] if self._stack else None

    @property
    def stack_depth(self):
        return len(self._stack)

    def _build_page(self, path, params):
        builder = self.routes.get(path)
        if builder is None:
            raise KeyError("unknown route: %s" % path)
        page_scope = Scope("page:" + str(path), parent=self.scope)
        push_scope(page_scope)
        try:
            widget = builder(params) if _accepts_args(builder, params) else builder(**params)
        except BaseException:
            page_scope.dispose()
            raise
        finally:
            pop_scope(page_scope)
        if not isinstance(widget, Widget):
            page_scope.dispose()
            raise TypeError("route builder %r must return a Widget" % path)
        if widget._parent is not None or widget._disposed:
            page_scope.dispose()
            raise ValueError("route builder must return a fresh widget")
        if isinstance(widget, Page):
            widget._page_scope = page_scope
        else:
            try:
                widget.scope.add_close(page_scope.dispose)
            except Exception:
                page_scope.dispose()
        return widget

    def _set_visible(self, widget, visible):
        """Hide a stacked page with ``View.GONE`` instead of detaching it.

        Keeping the view attached preserves native container state such as
        DrawerLayout child layout params and drawer listeners, which break
        after remove/add cycles.  Widgets re-measure on VISIBLE and TextView
        text updates explicitly request layout, so stale metrics are avoided.
        """
        from wumin.jtypes import jint

        host = get_host()

        def action():
            view = widget._view
            container = self._view
            if view is None or container is None:
                return
            if view.getParent() is None:
                container.addView(view)
            view.setVisibility(jint(0 if visible else 8))

        host.run_sync(action)

    def push(self, path, params=None, *, on_result=None, transition=None):
        return self._navigate(path, params, on_result, transition)

    def _navigate(self, path, params, on_result=None, transition=None, *, mode="push"):
        params = dict(params or {})
        allowed, target = self._run_guards(path, params)
        if not allowed:
            handle = RouteHandle(path, params)
            handle._resolve(None)
            if on_result is not None:
                handle.then(on_result)
            return handle
        path = target
        handle = RouteHandle(path, params)
        if on_result is not None:
            handle.then(on_result)
        if transition is None:
            transition = self._default_transition
        t = resolve_transition(transition)
        if t is not None:
            handle.transition = t
        widget = self._build_page(path, params)
        previous = self.current
        if previous:
            prev_widget = previous[2]
            if t is not None and hasattr(t, "capture_source"):
                try:
                    t.capture_source(prev_widget)
                except BaseException:
                    traceback.print_exc()
        try:
            self.add(widget)
            if previous:
                self._hide_page(prev_widget)
        except BaseException:
            self.remove(widget)
            self._dispose_page(widget)
            raise
        removed = []
        if mode == "replace" and previous:
            removed.append(self._stack.pop())
        elif mode == "clear":
            removed = self._stack[::-1]
            self._stack.clear()
        self._stack.append((path, params, widget, handle))
        for _, _, old, _ in removed:
            self.remove(old)
        if isinstance(widget, Page):
            widget._route_created = True
            widget._call_hook("page_on_create", params)
        try:
            if self.current and self.current[2] is widget:
                self._show_page(widget, t)
        finally:
            for _, _, _, old_handle in removed:
                old_handle._resolve(None)
        return handle

    def replace(self, path, params=None):
        return self._navigate(path, params, mode="replace")

    def back(self, result=None, transition=None):
        if len(self._stack) <= 1:
            return False
        top_path, _top_params, top_widget, top_handle = self._stack[-1]
        if transition is None:
            pushed_transition = getattr(top_handle, "transition", None)
            if isinstance(pushed_transition, SharedElementTransition):
                tr = pushed_transition.reversed()
            else:
                tr = self._default_transition
        else:
            tr = transition
        t = resolve_transition(tr)
        path, params, widget, handle = top_path, _top_params, top_widget, top_handle
        if t is not None and hasattr(t, "capture_source"):
            try:
                t.capture_source(widget)
            except BaseException:
                traceback.print_exc()
        self._stack.pop()
        self.remove(widget)
        if self._stack:
            self._show_page(self._stack[-1][2], t)
        handle._resolve(result)
        return True

    def pop_to(self, path, result=None):
        if not any(entry[0] == path for entry in self._stack):
            raise KeyError("route not in stack: %s" % path)
        popped = []
        while self._stack and self._stack[-1][0] != path:
            cur_path, _, widget, handle = self._stack.pop()
            self.remove(widget)
            popped.append(handle)
        if popped:
            self._show_page(self._stack[-1][2], self._default_transition)
        for handle in popped:
            handle._resolve(result)
        return True

    def clear_and_push(self, path, params=None):
        return self._navigate(path, params, mode="clear")

    def _dispose_page(self, widget):
        try:
            widget._dispose_subtree()
        except BaseException:
            traceback.print_exc()

    def export_state(self):
        """Snapshot the route stack and page save-state hooks as JSON-safe data."""
        stack = []
        for path, params, widget, _handle in list(self._stack):
            entry = {"path": path, "params": dict(params or {})}
            if isinstance(widget, Page):
                state = widget._call_hook("page_on_save_state")
                if state is not None:
                    entry["state"] = state
            stack.append(entry)
        return {"stack": stack}

    def restore_stack(self, snapshot):
        """Rebuild a saved route stack without transitions or guards."""
        if self._stack or not isinstance(snapshot, dict):
            return False
        entries = snapshot.get("stack")
        if not isinstance(entries, list) or not entries:
            return False
        normalized = []
        for entry in entries:
            if not isinstance(entry, dict):
                return False
            path = entry.get("path")
            if path is None or path not in self.routes:
                return False
            params = entry.get("params")
            if not isinstance(params, dict):
                params = {}
            normalized.append((path, dict(params), entry))
        saved = snapshot.get("saved")
        if not isinstance(saved, dict):
            saved = {}
        built = []
        try:
            for index, (path, params, entry) in enumerate(normalized):
                widget = self._build_page(path, params)
                built.append(widget)
                handle = RouteHandle(path, params)
                self._stack.append((path, params, widget, handle))
                self.add(widget)
                if isinstance(widget, Page):
                    widget._route_created = True
                    widget._call_hook("page_on_create", params)
                    saved_state = entry.get("state", saved.get(path))
                    if saved_state is not None:
                        widget._call_hook("page_on_restore_state", saved_state)
                is_top = index == len(normalized) - 1
                if not is_top:
                    self._set_visible(widget, False)
                else:
                    self._show_page(widget)
        except BaseException:
            traceback.print_exc()
            for widget in reversed(built):
                try:
                    self.remove(widget)
                except BaseException:
                    traceback.print_exc()
                self._dispose_page(widget)
            self._stack = []
            return False
        return True

    def on_system_back(self):
        """Handle Android back: ask current page, then pop if possible."""
        if not self._stack:
            return False
        widget = self._stack[-1][2]
        if isinstance(widget, Page) and widget.page_on_back is not None:
            try:
                if widget.page_on_back() is True:
                    return True
            except BaseException:
                traceback.print_exc()
        if len(self._stack) > 1:
            return self.back()
        return False


class _DrawerRoot(Widget):
    """Hosts a real ``DrawerLayout`` with a content child and a drawer child."""

    _java_class_name = "androidx.drawerlayout.widget.DrawerLayout"
    _lp_kind = "frame"
    _allow_children = True
    _default_width = "match_parent"
    _default_height = "match_parent"

    def __init__(self, main, panel, **props):
        self._main_child = main
        self._panel_child = panel
        super().__init__(main, panel, **props)

    def _child_lp_main(self, child, index=0, extra_margins=(0, 0, 0, 0)):
        from wumin.bridge import JavaClass
        from wumin.jtypes import jint

        width, height = child._layout_size()
        gravity = 0x800003 if child is self._panel_child else 0
        lp_cls = JavaClass("androidx.drawerlayout.widget.DrawerLayout$LayoutParams")
        lp = lp_cls(jint(width), jint(height), jint(gravity))
        l, t, r, b = child._margins()
        lp.setMargins(jint(l), jint(t), jint(r), jint(b))
        return lp

    def _attach_child_view_main(self, child_view, child):
        lp = self._child_lp_main(child)
        self._view.addView(child_view, lp)


class Scaffold(FrameLayout):
    """Material-like shell: top bar, content area, bottom bar, FAB and drawer.

    ``drawer`` may be a Widget or an iterable of Widgets; the drawer panel is
    added as an overlay and slides in/out with a native view animation.
    ``content`` can be replaced later with :meth:`set_content` (with optional
    transition) and the bottom bar with :meth:`set_bottom_bar`.
    """

    def __init__(
        self,
        content=None,
        *,
        title=None,
        top_bar=None,
        bottom_bar=None,
        fab=None,
        drawer=None,
        drawer_width="280dp",
        show_menu_button=True,
        on_drawer_change=None,
        **props,
    ):
        self._drawer_open = False
        self._drawer_width = drawer_width
        self._on_drawer_change = on_drawer_change
        self._drawer_listener = None
        header = None
        if top_bar is not None:
            if isinstance(top_bar, Widget):
                header = top_bar
            else:
                header = Row(Text(str(top_bar), text_color="@on_surface"), padding="8dp")
        elif title is not None:
            header = Row(
                Text(str(title), text_size="20sp", text_color="@on_surface"),
                padding="12dp",
                background="@surface",
            )
        if drawer is not None and show_menu_button:
            menu_btn = Text(
                "☰",
                text_size="22sp",
                padding="10dp",
                text_color="@on_surface",
                on_click=self.toggle_drawer,
            )
            if isinstance(header, Row):
                menu_btn._parent = header
                header._children.insert(0, menu_btn)
            elif header is None:
                header = Row(menu_btn, padding="4dp")
            else:
                header = Row(menu_btn, header, spacing="4dp")
        self._content_holder = Column(
            width="match_parent",
            height="0dp",
            weight=1,
            padding="12dp",
        )
        if content is not None:
            if isinstance(content, Widget):
                self._content_holder.add(content)
            else:
                self._content_holder.add(Column(*list(content)))
        self._bottom_holder = Column(width="match_parent", height="wrap_content")
        if bottom_bar is not None:
            self._bottom_holder.add(
                bottom_bar if isinstance(bottom_bar, Widget) else Row(*list(bottom_bar), padding="8dp")
            )
        main = Column(width="match_parent", height="match_parent")
        if header is not None:
            main.add(header)
        main.add(self._content_holder)
        main.add(self._bottom_holder)
        self._main = main
        main_children = [main]
        if fab is not None:
            main_children.append(
                FrameLayout(
                    fab,
                    width="wrap_content",
                    height="wrap_content",
                    layout_gravity="bottom|end",
                    margin="16dp",
                )
            )
        main_area = FrameLayout(*main_children, width="match_parent", height="match_parent")
        children = [main_area]
        panel = None
        if drawer is not None:
            inner = drawer if isinstance(drawer, Widget) else Column(*list(drawer))
            inner.fill_width()
            panel = Column(
                inner,
                width=drawer_width,
                height="match_parent",
                background="@surface_container",
                padding="12dp",
                elevation="8dp",
            )
            self._drawer_root = _DrawerRoot(
                main_area,
                panel,
                width="match_parent",
                height="match_parent",
            )
            children = [self._drawer_root]
        else:
            self._drawer_root = None
        self._drawer_panel = panel
        props.setdefault("padding", "0dp")
        props.setdefault("width", "match_parent")
        props.setdefault("height", "match_parent")
        super().__init__(*children, **props)

    @property
    def drawer_open(self):
        return self._drawer_open

    def _after_build_main(self):
        super()._after_build_main()
        root = self._drawer_root
        if root is None or root._view is None:
            return
        host = get_host()
        owner = self

        class _DrawerListener(
            JavaClass("androidx.drawerlayout.widget.DrawerLayout$DrawerListener"),
            metaclass=JavaProxyMeta,
        ):
            def onDrawerSlide(self, drawer_view, slide_offset):
                pass

            def onDrawerOpened(self, drawer_view):
                try:
                    host.post_callback(owner._on_drawer_native_state, True)
                except Exception:
                    traceback.print_exc()

            def onDrawerClosed(self, drawer_view):
                try:
                    host.post_callback(owner._on_drawer_native_state, False)
                except Exception:
                    traceback.print_exc()

            def onDrawerStateChanged(self, new_state):
                pass

        self._drawer_listener = _DrawerListener()
        root._view.addDrawerListener(self._drawer_listener)

    def _on_drawer_native_state(self, opened):
        opened = bool(opened)
        if opened == self._drawer_open:
            return
        self._drawer_open = opened
        if self._on_drawer_change is not None:
            try:
                invoke_handler(
                    self._on_drawer_change,
                    opened,
                    "scaffold.on_drawer_change",
                )
            except BaseException:
                traceback.print_exc()

    def open_drawer(self):
        root = self._drawer_root
        if root is None or root._view is None:
            return self
        from wumin.jtypes import jint

        host = get_host()
        self._drawer_open = True
        host.run_sync(lambda: root._view.openDrawer(jint(0x800003)))
        return self

    def close_drawer(self, animate=True):
        root = self._drawer_root
        if root is None or root._view is None:
            return self
        from wumin.jtypes import jboolean, jint

        host = get_host()
        self._drawer_open = False
        if not animate and self._drawer_panel is not None and self._drawer_panel._view is not None:
            host.run_sync(
                lambda: root._view.closeDrawer(self._drawer_panel._view, jboolean(False))
            )
        else:
            host.run_sync(lambda: root._view.closeDrawers())
        return self

    def toggle_drawer(self):
        root = self._drawer_root
        if root is None or root._view is None:
            return self
        from wumin.jtypes import jint

        host = get_host()

        def _is_open():
            try:
                return bool(root._view.isDrawerOpen(jint(0x800003)))
            except Exception:
                return bool(self._drawer_open)

        if host.run_sync(_is_open):
            return self.close_drawer()
        return self.open_drawer()

    def set_content(self, content, transition=None):
        new_widget = content if isinstance(content, Widget) else Column(*list(content))
        self._content_holder.clear()
        self._content_holder.add(new_widget)
        t = resolve_transition(transition)
        if t is not None and new_widget._view is not None:
            t.enter(new_widget)
        return self

    def set_bottom_bar(self, bottom_bar, transition=None):
        self._bottom_holder.clear()
        if bottom_bar is not None:
            bar = bottom_bar if isinstance(bottom_bar, Widget) else Row(*list(bottom_bar), padding="8dp")
            self._bottom_holder.add(bar)
            t = resolve_transition(transition)
            if t is not None and bar._view is not None:
                t.enter(bar)
        return self


def page(title=None, *, content=None, **props):
    if content is None:
        return Page(title=title, **props)
    if isinstance(content, Widget):
        return Page(content, title=title, **props)
    return Page(*list(content), title=title, **props)


def top_bar(title, *actions, **props):
    return Row(
        Text(str(title), text_size="20sp", text_color="#222222"),
        *actions,
        padding="12dp",
        **props,
    )


def bottom_bar(*items, **props):
    return Row(*items, padding="8dp", **props)


def fab(text="+", on_click=None, **props):
    return FloatingActionButton(text, on_click=on_click, **props)
