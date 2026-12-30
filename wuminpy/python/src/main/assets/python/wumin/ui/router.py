"""Page routing and simple application scaffolds for wumin.ui."""

import collections
import inspect

from wumin.bridge import JavaClass
from wumin.proxy import JavaProxyMeta

from . import _errors
from .host import get_host
from .layouts import Column, FrameLayout, Row
from .view import Widget, invoke_handler
from .widgets import Button, Text, FloatingActionButton
from .anim import SharedElementTransition, resolve_transition
from .scope import Scope, _run_in_scope, pop_scope, push_scope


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
                _errors.print_error()
        self._callbacks.clear()

    def is_done(self):
        return self._done

    def __await__(self):
        """Allow ``result = await router.push("/select")``."""
        return self._wait().__await__()

    async def _wait(self):
        if self._done:
            return self.result
        import asyncio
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
        try:
            return await future
        finally:
            # Cancelling one waiter must not cancel the route or other waiters.
            if not self._done:
                self._callbacks.remove(_on_result)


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
        try:
            return _run_in_scope(scope, fn, *args)
        except BaseException:
            _errors.print_error()
            return None

    def _dispose_contents(self):
        if self._route_created:
            self._route_created = False
            if self._route_visible:
                self._route_visible = False
                self._call_hook("page_on_hide")
            self._call_hook("page_on_destroy")
        super()._dispose_contents()
        scope = getattr(self, "_page_scope", None)
        if scope is not None:
            try:
                scope.dispose()
            except BaseException:
                _errors.print_error()


class Router(FrameLayout):
    """Stack-based page router usable as the root widget of an App."""

    def __init__(self, routes=None, initial=None, transition=None, **props):
        self.routes = dict(routes or {})
        self.initial = initial
        self._default_transition = transition
        self._stack = []
        self._guards = []
        self._navigating = False
        self._closing = False
        self._pending_nav = collections.deque()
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
                _errors.print_error()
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
        if not self._can_adopt(widget):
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

    def _cancel_pending(self):
        while self._pending_nav:
            _, handle = self._pending_nav.popleft()
            if handle is not None:
                handle._resolve(None)

    def _run_serialized(self, action, handle=None):
        """Run one navigation; requests issued during its hooks wait for it to finish."""
        if self._closing:
            if handle is not None:
                handle._resolve(None)
                return handle
            return False
        if self._navigating:
            self._pending_nav.append((action, handle))
            return handle if handle is not None else True
        self._navigating = True
        try:
            return action()
        finally:
            try:
                while self._pending_nav:
                    pending, queued = self._pending_nav.popleft()
                    try:
                        pending()
                    except BaseException:
                        # A queued caller already has the handle. A committed
                        # page still owns it even if its transition failed.
                        if queued is not None and not any(e[3] is queued for e in self._stack):
                            queued._resolve(None)
                        _errors.print_error()
            finally:
                self._navigating = False

    def push(self, path, params=None, *, on_result=None, transition=None):
        return self._request_navigation("push", path, params, on_result, transition)

    def _request_navigation(self, mode, path, params, on_result=None, transition=None):
        # Snapshot once at request time. A queued request and the committed
        # stack entry share one handle, including redirects and guard changes.
        handle = RouteHandle(path, dict(params or {}))
        if on_result is not None:
            handle.then(on_result)
        return self._run_serialized(lambda: self._navigate(handle, transition, mode), handle)

    def _navigate(self, handle, transition, mode):
        params = handle.params
        allowed, path = self._run_guards(handle.path, params)
        if not allowed or self._closing:
            handle._resolve(None)
            return handle
        handle.path = path
        if transition is None:
            transition = self._default_transition
        t = resolve_transition(transition)
        if t is not None:
            handle.transition = t
        widget = self._build_page(path, params)
        if self._closing:
            self._dispose_page(widget)
            handle._resolve(None)
            return handle
        previous = self.current
        if previous:
            prev_widget = previous[2]
            if t is not None and hasattr(t, "capture_source"):
                try:
                    t.capture_source(prev_widget)
                except BaseException:
                    _errors.print_error()
        try:
            self.add(widget)
            if previous and not self._closing:
                self._hide_page(prev_widget)
        except BaseException:
            super().remove(widget)
            self._dispose_page(widget)
            raise
        # A mount or hide hook may remove the router from its parent.
        if self._closing:
            handle._resolve(None)
            return handle
        removed = []
        if mode == "replace" and previous:
            removed.append(self._stack.pop())
        elif mode == "clear":
            removed = self._stack[::-1]
            self._stack.clear()
        self._stack.append((path, params, widget, handle))
        for _, _, old, _ in removed:
            super().remove(old)
        if isinstance(widget, Page) and not self._closing:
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
        return self._request_navigation("replace", path, params)

    def back(self, result=None, transition=None):
        return self._run_serialized(lambda: self._back_now(result, transition))

    def _back_now(self, result=None, transition=None):
        if len(self._stack) <= 1:
            return False
        _, _, widget, top_handle = self._stack[-1]
        if transition is None:
            pushed_transition = getattr(top_handle, "transition", None)
            if isinstance(pushed_transition, SharedElementTransition):
                tr = pushed_transition.reversed()
            else:
                tr = self._default_transition
        else:
            tr = transition
        t = resolve_transition(tr)
        if t is not None and hasattr(t, "capture_source"):
            try:
                t.capture_source(widget)
            except BaseException:
                _errors.print_error()
        if self._stack:
            self._drop_routes(len(self._stack) - 1, len(self._stack), result, t)
        return True

    def pop_to(self, path, result=None):
        return self._run_serialized(lambda: self._pop_to_now(path, result))

    def _pop_to_now(self, path, result=None):
        for index in reversed(range(len(self._stack))):
            if self._stack[index][0] == path:
                self._drop_routes(index + 1, len(self._stack), result, self._default_transition)
                return True
        raise KeyError("route not in stack: %s" % path)

    def _drop_routes(self, start, stop, result=None, transition=None):
        if start == stop:
            return
        reveal = stop == len(self._stack)
        removed = self._stack[start:stop]
        del self._stack[start:stop]
        try:
            for _, _, widget, _ in reversed(removed):
                super().remove(widget)
            if reveal and self._stack:
                self._show_page(self._stack[-1][2], transition)
        finally:
            # The pop is committed even if the incoming transition fails.
            for _, _, _, handle in reversed(removed):
                handle._resolve(result)

    def remove(self, child):
        """Keep the route stack consistent when using the container API."""
        def remove_now():
            for index, entry in enumerate(self._stack):
                if entry[2] is child:
                    self._drop_routes(index, index + 1)
                    return
            super(Router, self).remove(child)

        self._run_serialized(remove_now)
        return self

    def clear(self):
        self._run_serialized(self._clear_now)
        return self

    def _clear_now(self):
        entries, self._stack = self._stack, []
        try:
            super().clear()
        finally:
            for _, _, _, handle in reversed(entries):
                handle._resolve(None)

    def _dispose_contents(self):
        if self._closing:
            return
        self._closing = True
        entries, self._stack = self._stack, []
        try:
            super()._dispose_contents()
        finally:
            for child in self._children:
                child._release_parent(self)
            self._children.clear()
            for _, _, _, handle in reversed(entries):
                handle._resolve(None)
            self._cancel_pending()

    def clear_and_push(self, path, params=None):
        return self._request_navigation("clear", path, params)

    def _dispose_page(self, widget):
        try:
            widget._dispose_subtree()
        except BaseException:
            _errors.print_error()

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
        if self._closing or self._navigating:
            return False
        return self._run_serialized(lambda: self._restore_stack_now(snapshot))

    def _restore_stack_now(self, snapshot):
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
        try:
            for index, (path, params, entry) in enumerate(normalized):
                widget = self._build_page(path, params)
                if self._closing:
                    self._dispose_page(widget)
                    return False
                handle = RouteHandle(path, params)
                self._stack.append((path, params, widget, handle))
                self.add(widget)
                if self._closing:
                    return False
                if isinstance(widget, Page):
                    widget._route_created = True
                    widget._call_hook("page_on_create", params)
                    saved_state = entry.get("state", saved.get(path))
                    if saved_state is not None and not self._closing:
                        widget._call_hook("page_on_restore_state", saved_state)
                if self._closing:
                    return False
                is_top = index == len(normalized) - 1
                if not is_top:
                    self._set_visible(widget, False)
                else:
                    self._show_page(widget)
        except BaseException:
            _errors.print_error()
            entries, self._stack = self._stack, []
            for _, _, widget, handle in reversed(entries):
                try:
                    super().remove(widget)
                except BaseException:
                    _errors.print_error()
                self._dispose_page(widget)
                handle._resolve(None)
            # The restore hooks can enqueue navigation. Those requests belong
            # to the discarded pages, not the fallback initial route.
            self._cancel_pending()
            return False
        return not self._closing

    def on_system_back(self):
        """Handle Android back: ask current page, then pop if possible."""
        return self._run_serialized(self._on_system_back_now)

    def _on_system_back_now(self):
        if not self._stack:
            return False
        widget = self._stack[-1][2]
        if isinstance(widget, Page) and widget._call_hook("page_on_back") is True:
            return True
        if len(self._stack) > 1:
            return self._back_now()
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
                header._add_initial_child(menu_btn, first=True)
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
                    _errors.print_error()

            def onDrawerClosed(self, drawer_view):
                try:
                    host.post_callback(owner._on_drawer_native_state, False)
                except Exception:
                    _errors.print_error()

            def onDrawerStateChanged(self, new_state):
                pass

        from .events import bind_owned
        self._drawer_listener = bind_owned(
            self, root._view, _DrawerListener(), "addDrawerListener", "removeDrawerListener")

    def _on_drawer_native_state(self, opened):
        opened = bool(opened)
        if self._disposed or opened == self._drawer_open:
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
                _errors.print_error()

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
