"""wumin.float —— 把 wumin.ui 的 Widget 树放进系统悬浮窗（TYPE_APPLICATION_OVERLAY）。

只负责「把用户写的 UI 显示成悬浮窗」，不画标题栏、不画最小化/关闭按钮——窗口长什么样、
有哪些操作，全部由用户的 wumin.ui Widget 决定。

在正在运行的 wumin.ui 页面里使用（需要悬浮窗权限）::

    import wumin.float as floaty
    from wumin.ui import Column, Text, Button

    if not floaty.check_permission():
        floaty.request_permission()

    win = floaty.show(
        lambda: Column(Text("悬浮内容"), Button("关闭", on_click=lambda: win.close())),
        x=80, y=300,
    )
    win.close()

`content` 可以是 Widget，也可以是无参（或接收 context 一个参数）的 builder。控件仍由当前
wumin.ui 的 UiHost 驱动，State / 响应式 / 定时器照常工作；整个 App 结束时由
wumin.util.resources 自动清理。

可选的 `drag_handle` 传一个 Widget（通常在 content 里，比如你自建的标题行）：拖它会移动整个
悬浮窗。不传就不接管任何 UI 的触摸。

限制：这是非 Activity 的 overlay 窗口，不能弹系统原生对话框（wumin.ui.dialogs 需要
Activity/Presentation token），输入法也受系统限制；需要弹窗/输入的复杂表单请用普通
wumin.ui 页面。
"""

import inspect

from wumin.bridge import JavaClass
from wumin.jtypes import jboolean, jint
from wumin.util import resources as _resources
from wumin.util.context import get_current_context
from wumin.ui.app import App as _UiApp
from wumin.ui.host import UiHost, get_host
from wumin.ui.view import Widget

_FloatyWindow = JavaClass("com.wumin.python.FloatyWindow")

_WRAP = -2  # android.view.ViewGroup.LayoutParams.WRAP_CONTENT

_windows = []
_runs = []


def _handle_context():
    # overlay 窗口用应用级 Context（可直接 WindowManager.addView TYPE_APPLICATION_OVERLAY）。
    return get_current_context(prefer_activity=False)


def check_permission():
    """当前应用是否已获得「显示在其他应用上层」权限。"""
    return bool(_FloatyWindow.canDraw(_handle_context()))


def request_permission():
    """打开系统悬浮窗权限设置页（不静默申请）。"""
    _FloatyWindow.requestPermission(_handle_context())


def _call_content(content, ctx):
    if not callable(content):
        return content
    try:
        params = list(inspect.signature(content).parameters.values())
        takes_ctx = any(
            p.default is p.empty and p.kind in (p.POSITIONAL_ONLY, p.POSITIONAL_OR_KEYWORD)
            for p in params
        )
    except Exception:
        takes_ctx = False
    return content(ctx) if takes_ctx else content()


class FloatWindow:
    """一个 wumin.float 悬浮窗句柄。"""

    def __init__(self):
        self._root = None
        self._view = None
        self._shown = False
        self._closed = False
        self._x = 0
        self._y = 0
        self._width = _WRAP
        self._height = _WRAP
        self._unregister = None
        self._unlink = None
        self._host = None
        self._error = None
        self._on_close = None

    def show(self, content, *, x=40, y=200, width=_WRAP, height=_WRAP,
             drag_handle=None, focusable=True, snap=False, on_close=None):
        if self._shown or self._root is not None:
            raise RuntimeError("FloatWindow is already shown")
        if self._closed:
            raise RuntimeError("FloatWindow has been closed")
        _resources._check_open()
        if not check_permission():
            raise PermissionError(
                "缺少悬浮窗权限：先调用 wumin.float.request_permission() 并在系统设置里允许")
        ctx = _handle_context()
        host = get_host()
        result = _call_content(content, ctx)
        if result is None:
            raise ValueError("wumin.float content returned None")
        if not isinstance(result, Widget):
            raise TypeError("wumin.float content must be a wumin.ui Widget")

        if self._closed:
            raise RuntimeError("FloatWindow closed during content creation")
        if result._mounted or result._disposed:
            raise ValueError("wumin.float content must be a fresh widget")
        self._root = result
        self._host = host
        try:
            return self._mount(ctx, host, result, x, y, width, height, drag_handle, focusable, snap, on_close)
        except BaseException:
            self.close()
            raise

    def _mount(self, ctx, host, result, x, y, width, height, drag_handle, focusable, snap, on_close):
        self._on_close = on_close
        self._x, self._y = int(x), int(y)
        self._width, self._height = int(width), int(height)

        result._prepare_tree()
        host.run_sync(lambda: result._build_tree_main(None))
        result._bind_reactive_tree()
        if self._closed:
            raise RuntimeError("FloatWindow closed during mount")
        view = result._view
        self._view = view

        drag_java = None
        if drag_handle is not None:
            if not isinstance(drag_handle, Widget):
                raise TypeError("drag_handle must be a wumin.ui Widget")
            drag_java = drag_handle._view
            if drag_java is None or not any(w is drag_handle for w in result._iter_tree()):
                raise ValueError("drag_handle has no native view (it must be inside content)")

        token = self._unregister = _resources._auto(self.close)
        _windows.append(self)
        # Dispose while the host can still remove native views, before reset_host().
        self._unlink = host.app_scope.add_close(self.close)
        if self._closed:
            token()
            if self._unlink is not None:
                self._unlink()
            if self in _windows:
                _windows.remove(self)
            self._unlink = self._unregister = None
            raise RuntimeError("wumin.float host is closing")

        def _do():
            if self._unregister is not token:
                return
            try:
                _FloatyWindow.show(
                    ctx, view, drag_java,
                    jint(self._width), jint(self._height), jint(self._x), jint(self._y),
                    jboolean(bool(focusable)), jboolean(bool(snap)),
                )
                if self._unregister is not token:
                    _FloatyWindow.remove(view)
                    return
                self._shown = True
            except Exception as exc:  # noqa: BLE001
                self._error = repr(exc)

        host.run_sync(_do)
        if not self._shown or self._error is not None:
            raise RuntimeError("wumin.float show failed: %s" % (self._error or "cancelled"))
        self._x, self._y = self.position()
        return self

    def close(self):
        if self._closed:
            return
        self._closed = True
        shown, self._shown = self._shown, False
        unregister, self._unregister = self._unregister, None
        unlink, self._unlink = self._unlink, None
        host, self._host = self._host, None
        view, self._view = self._view, None
        widget, self._root = self._root, None
        callback, self._on_close = self._on_close, None
        if unregister is not None:
            unregister()
        if unlink is not None:
            unlink()
        if self in _windows:
            _windows.remove(self)
        if view is not None and host is not None:
            try:
                host.run_sync(lambda: _FloatyWindow.remove(view))
            except Exception:
                pass
        if widget is not None:
            try:
                widget._dispose_subtree()
            except Exception:
                pass
        if shown and callback is not None:
            try:
                callback()
            except Exception:
                pass

    def move(self, x, y):
        if not self._shown:
            return
        x, y = int(x), int(y)
        get_host().run_sync(
            lambda: _FloatyWindow.update(self._view, jint(x), jint(y), jint(0), jint(0)))
        self._x, self._y = x, y

    def resize(self, width, height):
        """按像素设置窗口尺寸（只作用于 show() 的 FloatWindow）。"""
        if not self._shown:
            return
        width, height = int(width), int(height)
        get_host().run_sync(
            lambda: _FloatyWindow.update(self._view, jint(0), jint(0), jint(width), jint(height)))
        if width > 0:
            self._width = width
        if height > 0:
            self._height = height

    def position(self):
        if not self._shown:
            return self._x, self._y
        try:
            pos = get_host().run_sync(lambda: _FloatyWindow.position(self._view))
            self._x, self._y = int(pos[0]), int(pos[1])
        except Exception:
            pass
        return self._x, self._y

    @property
    def view(self):
        return self._view

    @property
    def exists(self):
        return self._shown

    @property
    def error(self):
        return self._error


def show(content, *, x=40, y=200, width=_WRAP, height=_WRAP,
         drag_handle=None, focusable=True, snap=False, on_close=None):
    """把 wumin.ui Widget 显示为系统悬浮窗，返回 :class:`FloatWindow` 句柄。"""
    win = FloatWindow()
    win.show(content, x=x, y=y, width=width, height=height,
             drag_handle=drag_handle, focusable=focusable, snap=snap,
             on_close=on_close)
    return win


def close_all():
    """关闭 wumin.float 打开的全部悬浮窗（含 run() 的独立宿主）。"""
    for stop in list(_runs):
        try:
            stop()
        except Exception:
            pass
    for win in list(_windows):
        try:
            win.close()
        except Exception:
            pass
    del _windows[:]
    try:
        get_host().run_sync(lambda: _FloatyWindow.removeAll())
    except Exception:
        pass


class FloatApp(_UiApp):
    """和 wumin.ui.App 同一套 API（root、on_create 等 hooks、State、Router、Theme），
    但窗口是系统悬浮窗而不是 Activity 页面：不创建 Activity，不显示页面窗口。

        app = FloatApp(root=lambda: Column(...), x=40, y=200)
        app.run()

    普通 `.py` 脚本推荐直接 `floaty.run(...)`（等价于本类的最简用法）。
    """

    def __init__(self, root=None, *, x=40, y=200, width=_WRAP, height=_WRAP,
                 focusable=True, drag_handle=None, **kwargs):
        super().__init__(root, **kwargs)
        self._float_x = int(x)
        self._float_y = int(y)
        self._float_width = int(width)
        self._float_height = int(height)
        self._float_focusable = bool(focusable)
        self._float_drag_handle = drag_handle
        self._float_host = None
        self.window = None
        # FloatUiWindow 挂好根 View 后会发 create 事件，这时各 Widget 的 _view 已存在。
        self.on("create", self._float_attach_drag)

    def drag(self, widget=None):
        """把用户自己的某个 Widget 设为拖动柄：按住它拖就移动整个悬浮窗。

        在 run() 前调用，或在 UI 里创建后调用都可以；控件必须属于 root 子树。
        窗口外观（比如标题行）仍由用户自己写。
        """
        if widget is not None:
            if not isinstance(widget, Widget):
                raise TypeError("drag handle must be a wumin.ui Widget")
            self._float_drag_handle = widget
        self._float_attach_drag()
        return self

    def _float_attach_drag(self, *args):
        widget = self._float_drag_handle
        window = self.window
        if widget is None or window is None:
            return
        view = getattr(widget, "_view", None)
        if view is None:
            return
        host = self._float_host or get_host()
        host.run_sync(lambda: window.setDragHandle(view))

    def run(self, host=None):
        import uuid

        if not check_permission():
            raise PermissionError(
                "缺少悬浮窗权限：先调用 wumin.float.request_permission() 并在系统设置里允许")
        ctx = _handle_context()
        FloatUiWindow = JavaClass("com.wumin.python.FloatUiWindow")
        window = FloatUiWindow(
            ctx, "float-" + uuid.uuid4().hex,
            jint(self._float_x), jint(self._float_y),
            jint(self._float_width), jint(self._float_height),
            jboolean(self._float_focusable),
        )
        self.window = window
        try:
            host = UiHost(activity=window)
        except BaseException:
            self.window = None
            window.close()
            raise
        self._float_host = host

        def _stop_run():
            try:
                host.run_sync(lambda: window.finish())
            except Exception:
                pass

        _runs.append(_stop_run)
        try:
            super().run(host=host)
        finally:
            self.window = None
            self._float_host = None
            try:
                _runs.remove(_stop_run)
            except ValueError:
                pass
            try:
                window.close()
            except Exception:
                pass


def run(content, *, x=40, y=200, width=_WRAP, height=_WRAP, focusable=True,
        drag_handle=None):
    """以系统悬浮窗直接运行 wumin.ui 页面：不创建 Activity、不显示任何页面窗口。

    普通 `.py` 里写 ``wumin.float.run(lambda: Column(...))`` 即可；内部用
    ``com.wumin.python.FloatUiWindow`` 作为 wumin.ui 的宿主（ContextThemeWrapper +
    WindowManager TYPE_APPLICATION_OVERLAY），由 App 的事件循环驱动 State/回调。
    窗口关闭（例如 UI 里调用 ``wumin.float.close_all()``）后 run 返回。
    """
    ctx = _handle_context()
    widget = _call_content(content, ctx)
    if widget is None:
        raise ValueError("wumin.float content returned None")
    if not isinstance(widget, Widget):
        raise TypeError("wumin.float content must be a wumin.ui Widget")
    app = FloatApp(root=widget, x=x, y=y, width=width, height=height, focusable=focusable,
                   drag_handle=drag_handle)
    app.run()


def active():
    return len([w for w in _windows if w._shown])
