"""System overlays. One host per script, one scope and native root per window."""

import inspect
import threading
import uuid

from wumin.bridge import JavaClass
from wumin.jtypes import jboolean, jfloat, jint
from wumin.util import resources as _resources
from wumin.util.context import get_current_context
from wumin.ui import _errors
from wumin.ui.app import App as _UiApp
from wumin.ui.host import UiHost, current_host
from wumin.ui.scope import Scope, _run_in_scope
from wumin.ui.view import Widget, _MountBatch

_FloatyWindow = JavaClass("com.wumin.python.FloatyWindow")
_WRAP = -2
_lock = threading.RLock()
_windows = {}
_session = None


def _context():
    return get_current_context(prefer_activity=False)


def check_permission():
    return bool(_FloatyWindow.canDraw(_context()))


def request_permission():
    _FloatyWindow.requestPermission(_context())


def _check_permission():
    if not check_permission():
        raise PermissionError("缺少悬浮窗权限，请先调用 wumin.float.request_permission() 并授权")


def _content(builder):
    if not callable(builder):
        return builder
    try:
        params = inspect.signature(builder).parameters.values()
    except (TypeError, ValueError):
        return builder()
    required = any(p.default is p.empty and p.kind in (p.POSITIONAL_ONLY, p.POSITIONAL_OR_KEYWORD)
                   for p in params)
    return builder(_context()) if required else builder()


def _new_host():
    adapter = JavaClass("com.wumin.python.FloatUiWindow")(_context(), "float-" + uuid.uuid4().hex)
    try:
        return UiHost(activity=adapter)
    except BaseException:
        adapter.close()
        raise


class _Standalone(_UiApp):
    """Keep the script thread available to the body until its entry returns."""

    def complete(self, success):
        global _session
        try:
            if success and windows():
                self._host.run_sync(self._host.activity.start)
                self._loop(self._host)
        finally:
            try:
                self._finish_host()
            finally:
                _session = None

    def check_empty(self):
        if not windows() and not self._stop_requested:
            self.stop()


def _ensure_host():
    global _session
    host = current_host()
    if host is None:
        from wumin.runtime import _set_entry_completion

        with _lock:
            host = current_host()
            if host is None:
                session = _Standalone()
                host = _new_host()
                try:
                    session._start_host(host)
                    _set_entry_completion(session.complete)
                except BaseException:
                    if session._running:
                        session._finish_host()
                    else:
                        host.close()
                    raise
                _session = session
    if host.destroyed or host.app_scope.disposed:
        raise RuntimeError("UI host is closing")
    return host


def _size(width, height):
    width, height = int(width), int(height)
    if any(v not in (-2, -1) and v <= 0 for v in (width, height)):
        raise ValueError("window size must be positive, MATCH_PARENT (-1) or WRAP_CONTENT (-2)")
    return width, height


class FloatWindow:
    """A single-use overlay. show() is nonblocking, hide() keeps bindings alive."""

    def __init__(self, content=None, **options):
        self._initialize(content, **options)
        self._state = "new"
        self._host = self._root = self._view = self._scope = None
        self._error = None
        self._unlinks = []

    def _initialize(self, content, *, x=40, y=200, width=_WRAP, height=_WRAP,
                    drag_handle=None, draggable=False, focusable=True, snap=False,
                    touchable=True, alpha=1.0, scope=None, on_close=None):
        self._content = content
        self._position = int(x), int(y)
        self._size = _size(width, height)
        self._handle = drag_handle
        self._draggable = bool(draggable)
        self._focusable = bool(focusable)
        self._touchable = bool(touchable)
        self._snap = bool(snap)
        self._alpha = float(alpha)
        if not 0 <= self._alpha <= 1:
            raise ValueError("alpha must be between 0 and 1")
        self._owner = scope
        self._on_close = on_close

    def _reserve(self, host, content=None, options=None):
        with _lock:
            if self._state != "new":
                raise RuntimeError("window is already opening, shown or closed")
            if options:
                if self._content is not None:
                    raise TypeError("pass window options to the constructor")
                self._initialize(content, **options)
            elif content is not None:
                self._content = content
            self._state = "opening"
            self._host = host
            _windows[id(self)] = self

    def _link(self, host):
        owner = self._owner or host.app_scope
        if owner.disposed or host.app_scope.disposed:
            raise RuntimeError("window scope is closed")
        self._scope = Scope("float", parent=owner)
        self._unlinks.append(self._scope.add_close(self.close))
        if owner is not host.app_scope:
            self._unlinks.append(host.app_scope.add_close(self.close))
        self._unlinks.append(_resources._auto(self.close))
        self._check_opening()

    def _check_opening(self):
        if self._state != "opening":
            raise RuntimeError("window closed while opening")

    def show(self, content=None, **options):
        if self._state == "hidden" and content is None and not options:
            return self._visibility(True)
        if self._state != "new":
            raise RuntimeError("window is already opening, shown or closed")
        _resources._check_open()
        _check_permission()
        host = _ensure_host()
        self._reserve(host, content, options)
        try:
            self._link(host)
            root = _run_in_scope(self._scope, _content, self._content)
            self._check_opening()
            if root is None:
                raise ValueError("wumin.float content returned None")
            if not isinstance(root, Widget):
                raise TypeError("wumin.float content must be a wumin.ui Widget")
            # Only take ownership after a successful reservation.
            with _MountBatch((root,), cleanup=False) as batch:
                self._root = root
                _run_in_scope(self._scope, batch.prepare)
                host.run_sync(lambda: root._build_tree_main(None))
                _run_in_scope(self._scope, batch.bind)
                self._check_opening()
                host.run_sync(self._attach_main)
            return self
        except BaseException as exc:
            self._error = repr(exc)
            self._release()
            raise

    def _drag_view(self, widget):
        if widget is None:
            return None
        if not isinstance(widget, Widget):
            raise TypeError("drag_handle must be a Widget")
        node = widget
        while node is not None and node is not self._root:
            node = node._parent
        if node is None or widget._disposed or widget._view is None:
            raise ValueError("drag_handle must be mounted inside the window")
        return widget._view

    def _attach_main(self, *, defer_drag=False):
        self._check_opening()
        root = self._root
        handle = self._handle if self._handle is not None else (root if self._draggable else None)
        drag = None if defer_drag else self._drag_view(handle)
        x, y = self._position
        width, height = self._size
        view = root._view
        _FloatyWindow.show(_context(), view, drag, jint(width), jint(height),
                           jint(x), jint(y), jboolean(self._focusable), jboolean(self._snap))
        try:
            if not self._touchable or self._alpha != 1.0:
                self._configure_main(view)
            with _lock:
                self._check_opening()
                self._view = view
                self._state = "visible"
                self._content = None
        except BaseException:
            _FloatyWindow.remove(view)
            raise

    def close(self):
        with _lock:
            if self._state in ("closing", "closed"):
                return
            if self._state == "opening":
                self._state = "closing"
                return  # The mounting thread owns the rollback.
        self._release()

    def _release(self):
        with _lock:
            if self._state == "closed":
                return
            shown = self.exists
            self._state = "closed"
            _windows.pop(id(self), None)
            host, self._host = self._host, None
            view, self._view = self._view, None
            root, self._root = self._root, None
            callback, self._on_close = self._on_close, None
            scope, self._scope = self._scope, None
            self._handle = self._content = self._owner = None
        for unlink in self._unlinks:
            unlink()
        self._unlinks.clear()
        if view is not None:
            try:
                host.run_sync(lambda: _FloatyWindow.remove(view))
            except Exception as exc:
                self._error = repr(exc)
                _errors.print_error()
        if root is not None:
            root._dispose_subtree()
        if scope is not None:
            scope.dispose()
        if shown and callback is not None:
            try:
                callback()
            except BaseException:
                _errors.print_error()
        if _session is not None and _session._host is host and host is not None:
            host.post_callback(_session.check_empty)

    def _main(self, action):
        host, view = self._host, self._view
        if host is None or view is None:
            return
        def apply():
            if self._view is view and self.exists:
                return action(view)
        return host.run_sync(apply)

    def _visibility(self, visible):
        def update(view):
            view.setVisibility(jint(0 if visible else 8))
            self._state = "visible" if visible else "hidden"
        self._main(update)
        return self

    def hide(self):
        return self._visibility(False)

    def move(self, x, y):
        x, y = int(x), int(y)
        def update(view):
            _FloatyWindow.move(view, jint(x), jint(y))
            self._position = x, y
        self._main(update)
        return self

    def resize(self, width, height):
        width, height = _size(width, height)
        def update(view):
            _FloatyWindow.resize(view, jint(width), jint(height))
            self._size = width, height
        self._main(update)
        return self

    def position(self):
        bounds = self._main(_FloatyWindow.bounds)
        if bounds is not None:
            self._position = int(bounds[0]), int(bounds[1])
        return self._position

    def set_drag_handle(self, widget):
        def update(view):
            _FloatyWindow.setDragHandle(view, self._drag_view(widget))
        if self.exists:
            self._main(update)
        self._handle = widget
        self._draggable = False
        return self

    def _configure_main(self, view):
        _FloatyWindow.configure(view, jboolean(self._focusable), jboolean(self._touchable),
                               jboolean(self._snap), jfloat(self._alpha))

    def _configure(self, field, value):
        setattr(self, field, value)
        self._main(self._configure_main)
        return self

    def set_focusable(self, value):
        return self._configure("_focusable", bool(value))

    def set_touchable(self, value):
        return self._configure("_touchable", bool(value))

    def set_snap(self, value):
        return self._configure("_snap", bool(value))

    def set_alpha(self, value):
        value = float(value)
        if not 0 <= value <= 1:
            raise ValueError("alpha must be between 0 and 1")
        return self._configure("_alpha", value)

    exists = property(lambda self: self._state in ("visible", "hidden"))
    visible = property(lambda self: self._state == "visible")
    closed = property(lambda self: self._state == "closed")
    view = property(lambda self: self._view)
    scope = property(lambda self: self._scope)
    size = property(lambda self: self._size)
    error = property(lambda self: self._error)


Window = FloatWindow


def show(content, **options):
    return Window(content, **options).show()


def windows():
    with _lock:
        return tuple(win for win in _windows.values() if win.exists)


def active():
    return len(windows())


def close_all():
    # A close callback can create a replacement. It is outside this snapshot.
    with _lock:
        current = tuple(_windows.values())
    for win in current:
        win.close()


def hide_all():
    for win in windows():
        win.hide()


def show_all():
    for win in windows():
        if not win.visible:
            win.show()


class FloatApp(_UiApp):
    """Explicit App lifecycle for scripts using routes, timers or @app hooks."""

    def __init__(self, root=None, *, x=40, y=200, width=_WRAP, height=_WRAP,
                 focusable=True, drag_handle=None, draggable=False, snap=False,
                 touchable=True, alpha=1.0, **kwargs):
        super().__init__(root, **kwargs)
        self.window = Window(x=x, y=y, width=width, height=height,
                             focusable=focusable, drag_handle=drag_handle, draggable=draggable,
                             snap=snap, touchable=touchable, alpha=alpha, on_close=self._stopped)

    def _stopped(self):
        if not self._destroyed:
            self.stop()

    def drag(self, widget=None):
        self.window.set_drag_handle(widget)
        return self

    def _mount_root(self, host, root, batch):
        self.window._reserve(host)
        self.window._link(host)
        self.window._root = root
        super()._mount_root(host, root, batch)

    def _attach_root_main(self, host, root, lp, *, progressive=False):
        self.window._attach_main(defer_drag=progressive and self.window._handle is not None)
        host.activity.start()

    def _on_mount_done(self, job=None):
        super()._on_mount_done(job)
        if self.window.exists and self.window._handle is not None:
            try:
                self.window.set_drag_handle(self.window._handle)
            except Exception:
                self.stop()
                raise

    def _detach_root_main(self, root):
        if self.window.view is not None:
            _FloatyWindow.remove(self.window.view)

    def run(self, host=None):
        if host is not None or current_host() is not None:
            raise RuntimeError("use floaty.show() inside a running UI")
        if self._closed:
            raise RuntimeError("FloatApp has already finished")
        _check_permission()
        try:
            return super().run(_new_host())
        finally:
            self.window._release()


def run(content, **options):
    """Start an explicit floating App and wait for its root to close."""
    return FloatApp(lambda: _content(content), **options).run()
