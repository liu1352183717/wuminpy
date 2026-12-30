"""Native dialogs, bottom sheets and toast helpers for wumin.ui."""

from wumin.bridge import JavaClass
from wumin.proxy import JavaProxyMeta

from . import _errors
from .events import release_listener
from .host import get_host
from .view import Widget, _MountBatch, invoke_handler

_AlertDialog = JavaClass("android.app.AlertDialog")
_AlertDialog_Builder = JavaClass("android.app.AlertDialog$Builder")
_OnClickListener = JavaClass("android.content.DialogInterface$OnClickListener")
_Toast = JavaClass("android.widget.Toast")


def _require_dialog_window(host):
    """Native dialogs need an Activity window token; the virtual-screen host has none."""
    from wumin.util.context import is_virtual_ui_window

    if is_virtual_ui_window(getattr(host, "activity", None)):
        raise RuntimeError(
            "虚拟屏预览暂不支持系统弹窗（alert/confirm/prompt/popup_menu/"
            "date_picker/time_picker/bottom_sheet）：它们需要 Activity 窗口 token。"
            "请用普通「运行」查看，或改用页面内的 Show/State 实现。"
        )


def _show_window(host, create, *, kind="dialog", on_dismiss=None):
    """Keep callbacks until dismissal, including back, outside taps and cancellation."""
    listeners = []
    unlink = None

    def own(listener):
        if listener is not None:
            listeners.append(listener)
        return listener

    def finish():
        nonlocal unlink
        if unlink is not None:
            unlink()
            unlink = None
        while listeners:
            release_listener(listeners.pop())

    def dismissed():
        if not listeners:
            return
        finish()
        if on_dismiss is not None:
            host.post_callback(on_dismiss)

    def show():
        nonlocal unlink
        window = create(own)
        if listeners or on_dismiss is not None:
            if kind == "snackbar":
                class _BarCallback(
                    JavaClass("com.google.android.material.snackbar.BaseTransientBottomBar$BaseCallback"),
                    metaclass=JavaProxyMeta,
                ):
                    def onDismissed(self, bar, event):
                        dismissed()

                window.addCallback(own(_BarCallback()))
            else:
                iface = ("android.widget.PopupMenu$OnDismissListener" if kind == "menu"
                         else "android.content.DialogInterface$OnDismissListener")

                class _Dismiss(JavaClass(iface), metaclass=JavaProxyMeta):
                    def onDismiss(self, dialog):
                        dismissed()

                window.setOnDismissListener(own(_Dismiss()))

            def close():
                # App teardown can finish before Android posts the dismiss event.
                try:
                    host.run_sync(window.dismiss)
                finally:
                    finish()
                    if on_dismiss is not None:
                        on_dismiss()

            unlink = host.app_scope.add_close(close)
        window.show()
        return window

    try:
        return host.run_sync(show)
    except BaseException:
        finish()
        raise


def _make_click_listener(callback):
    if callback is None:
        return None

    class _Listener(_OnClickListener, metaclass=JavaProxyMeta):
        def onClick(self, dialog, which):
            host = get_host()
            host.post_callback(
                invoke_handler, callback, int(which), "dialog callback"
            )

    return _Listener()


def show_alert(
    title="",
    message="",
    positive_text="确定",
    positive_callback=None,
    negative_text=None,
    negative_callback=None,
    *,
    cancelable=True,
):
    host = get_host()
    _require_dialog_window(host)

    def _create(own):
        builder = _AlertDialog_Builder(host.activity)
        if title:
            builder.setTitle(str(title))
        if message:
            builder.setMessage(str(message))
        builder.setCancelable(bool(cancelable))
        if positive_text:
            builder.setPositiveButton(
                str(positive_text), own(_make_click_listener(positive_callback))
            )
        if negative_text:
            builder.setNegativeButton(
                str(negative_text), own(_make_click_listener(negative_callback))
            )
        dialog = builder.create()
        return dialog

    return _show_window(host, _create)


def alert(title="", message="", positive_text="确定", on_confirm=None):
    show_alert(
        title=title,
        message=message,
        positive_text=positive_text,
        positive_callback=on_confirm,
    )


def confirm(
    title="",
    message="",
    positive_text="确定",
    negative_text="取消",
    on_confirm=None,
    on_cancel=None,
):
    show_alert(
        title=title,
        message=message,
        positive_text=positive_text,
        positive_callback=on_confirm,
        negative_text=negative_text,
        negative_callback=on_cancel,
    )


def toast(message, duration="short"):
    host = get_host()
    length = 1 if str(duration).lower() == "long" else 0

    def _show():
        t = _Toast.makeText(host.activity, str(message), int(length))
        t.show()

    try:
        host.run_sync(_show)
    except BaseException:
        _errors.print_error()


def prompt(
    title="",
    message="",
    default="",
    hint="",
    positive_text="确定",
    negative_text="取消",
    on_confirm=None,
    on_cancel=None,
    *,
    cancelable=True,
):
    """Show a text input dialog; ``on_confirm`` receives the entered string."""
    host = get_host()
    _require_dialog_window(host)

    def _create(own):
        builder = _AlertDialog_Builder(host.activity)
        if title:
            builder.setTitle(str(title))
        if message:
            builder.setMessage(str(message))
        edit = JavaClass("android.widget.EditText")(host.activity)
        if default:
            edit.setText(str(default))
        if hint:
            edit.setHint(str(hint))
        builder.setView(edit)
        builder.setCancelable(bool(cancelable))

        class _Positive(_OnClickListener, metaclass=JavaProxyMeta):
            def onClick(self, dialog, which):
                try:
                    value = str(edit.getText())
                except Exception:
                    value = ""
                if on_confirm is not None:
                    host.post_callback(
                        invoke_handler, on_confirm, value, "prompt callback"
                    )

        if positive_text:
            builder.setPositiveButton(str(positive_text), own(_Positive()))
        if negative_text:
            builder.setNegativeButton(
                str(negative_text), own(_make_click_listener(on_cancel))
            )
        dialog = builder.create()
        return dialog

    return _show_window(host, _create)


def snackbar(message, duration="short", action_text=None, on_action=None):
    """Show a Material Snackbar anchored to the content view."""
    host = get_host()
    length = {"short": -1, "long": 0, "indefinite": -2}.get(
        str(duration).lower(), -1
    )

    def _create(own):
        from wumin.jtypes import jint
        from wumin.util.context import is_virtual_ui_window

        Snackbar = JavaClass("com.google.android.material.snackbar.Snackbar")
        # 虚拟宿主是 ContextThemeWrapper（没有 findViewById）；在虚拟屏里挂到
        # Presentation 窗口的 decorView 上，Snackbar 会自己在内容树里找落点。
        content = None
        if not is_virtual_ui_window(host.activity):
            content = host.activity.findViewById(jint(0x01020002))
        if content is None:
            content = host.activity.getWindow().getDecorView()
        bar = Snackbar.make(content, str(message), jint(length))
        if action_text:
            class _Action(
                JavaClass("android.view.View$OnClickListener"),
                metaclass=JavaProxyMeta,
            ):
                def onClick(self, view):
                    if on_action is not None:
                        host.post_callback(
                            invoke_handler, on_action, None, "snackbar callback"
                        )

            bar.setAction(str(action_text), own(_Action()))
        return bar

    return _show_window(host, _create, kind="snackbar")


def popup_menu(anchor, items, on_select=None, *, gravity=None):
    """Show a PopupMenu anchored to a Widget or native View.

    ``on_select`` receives ``(index, item)``.
    """
    host = get_host()
    _require_dialog_window(host)
    items = list(items or [])

    def _create(own):
        from wumin.jtypes import jint

        view = getattr(anchor, "_view", anchor)
        PopupMenu = JavaClass("android.widget.PopupMenu")
        popup = PopupMenu(host.activity, view)
        menu = popup.getMenu()
        for idx, item in enumerate(items):
            menu.add(jint(0), jint(idx), jint(idx), str(item))
        if gravity is not None:
            popup.setGravity(jint(int(gravity)))

        OnMenuItemClick = JavaClass("android.widget.PopupMenu$OnMenuItemClickListener")

        class _Listener(OnMenuItemClick, metaclass=JavaProxyMeta):
            def onMenuItemClick(self, item):
                try:
                    idx = int(item.getItemId())
                    label = str(items[idx]) if 0 <= idx < len(items) else ""
                except Exception:
                    idx, label = -1, ""
                if on_select is not None:
                    host.post_callback(
                        invoke_handler,
                        on_select,
                        (idx, label),
                        "popup menu callback",
                    )
                return True

        popup.setOnMenuItemClickListener(own(_Listener()))
        return popup

    return _show_window(host, _create, kind="menu")


def date_picker(
    title="",
    year=None,
    month=None,
    day=None,
    on_pick=None,
    *,
    cancelable=True,
):
    """Show a native DatePickerDialog.

    ``month``/``day`` are 1-based; ``on_pick(year, month, day)``.
    """
    host = get_host()
    _require_dialog_window(host)
    import time as _time

    now = _time.localtime()
    year = int(now.tm_year if year is None else year)
    month = int(now.tm_mon if month is None else month)
    day = int(now.tm_mday if day is None else day)

    def _create(own):
        from wumin.jtypes import jint

        DatePickerDialog = JavaClass("android.app.DatePickerDialog")
        OnDateSet = JavaClass("android.app.DatePickerDialog$OnDateSetListener")

        class _Listener(OnDateSet, metaclass=JavaProxyMeta):
            def onDateSet(self, view, y, m, d):
                if on_pick is not None:
                    host.post_callback(
                        invoke_handler,
                        on_pick,
                        (int(y), int(m) + 1, int(d)),
                        "date picker callback",
                    )

        dialog = DatePickerDialog(
            host.activity, own(_Listener()), jint(year), jint(month - 1), jint(day)
        )
        if title:
            dialog.setTitle(str(title))
        dialog.setCancelable(bool(cancelable))
        return dialog

    return _show_window(host, _create)


def time_picker(
    hour=None,
    minute=None,
    on_pick=None,
    *,
    is_24h=True,
    cancelable=True,
):
    """Show a native TimePickerDialog; ``on_pick(hour, minute)``."""
    host = get_host()
    _require_dialog_window(host)
    import time as _time

    now = _time.localtime()
    hour = int(now.tm_hour if hour is None else hour)
    minute = int(now.tm_min if minute is None else minute)

    def _create(own):
        from wumin.jtypes import jint

        TimePickerDialog = JavaClass("android.app.TimePickerDialog")
        OnTimeSet = JavaClass("android.app.TimePickerDialog$OnTimeSetListener")

        class _Listener(OnTimeSet, metaclass=JavaProxyMeta):
            def onTimeSet(self, view, h, m):
                if on_pick is not None:
                    host.post_callback(
                        invoke_handler,
                        on_pick,
                        (int(h), int(m)),
                        "time picker callback",
                    )

        dialog = TimePickerDialog(
            host.activity,
            own(_Listener()),
            jint(hour),
            jint(minute),
            bool(is_24h),
        )
        dialog.setCancelable(bool(cancelable))
        return dialog

    return _show_window(host, _create)


def bottom_sheet(
    title="",
    message="",
    items=None,
    on_item=None,
    content=None,
    *,
    cancelable=True,
    on_dismiss=None,
):
    """Show a Material 3 bottom sheet.

    ``content`` may be a Widget (built, bound and disposed by the sheet). When
    omitted a Column is built from ``title``/``message``/``items``; tapping an
    item dismisses the sheet and invokes ``on_item(index, item)``. Returns the
    native ``BottomSheetDialog`` handle.
    """
    from .layouts import Column
    from .widgets import Text

    host = get_host()
    _require_dialog_window(host)
    items = list(items or [])
    holder = {}
    disposed = {"done": False}
    if content is None:
        nodes = []
        if title:
            nodes.append(
                Text(str(title), text_size="20sp", text_color="@on_surface", padding="8dp")
            )
        if message:
            nodes.append(
                Text(
                    str(message),
                    text_size="15sp",
                    text_color="@on_surface_variant",
                    padding="8dp",
                )
            )
        for idx, item in enumerate(items):
            def _pick(i=idx):
                def _on_click():
                    def _finish():
                        dialog = holder.get("dialog")
                        if dialog is not None:
                            try:
                                dialog.dismiss()
                            except Exception:
                                _errors.print_error()
                        if on_item is not None:
                            host.post_callback(_on_item, i)

                    host.post(_finish)

                return _on_click

            nodes.append(
                Text(
                    str(item),
                    text_size="16sp",
                    text_color="@on_surface",
                    padding="14dp 12dp",
                    on_click=_pick(),
                )
            )
        content = Column(
            *nodes,
            width="match_parent",
            height="wrap_content",
            padding="8dp",
            background="@surface",
        )
    if not isinstance(content, Widget):
        raise TypeError("bottom_sheet content must be a Widget")
    if not content._is_fresh_root():
        raise ValueError("bottom_sheet content must be a fresh root")

    def _on_item(idx):
        if on_item is None:
            return
        invoke_handler(on_item, (idx, items[idx]), "bottom_sheet.on_item")

    def _on_dismiss_script():
        if disposed["done"]:
            return
        disposed["done"] = True
        holder.clear()
        try:
            content._dispose_subtree()
        except Exception:
            _errors.print_error()
        if on_dismiss is not None:
            try:
                invoke_handler(on_dismiss, None, "bottom_sheet.on_dismiss")
            except BaseException:
                _errors.print_error()

    def _create(own):
        sheet_cls = JavaClass("com.google.android.material.bottomsheet.BottomSheetDialog")
        dialog = sheet_cls(host.activity)
        content._build_tree_main(None)
        dialog.setContentView(content._view)
        dialog.setCancelable(bool(cancelable))

        holder["dialog"] = dialog
        return dialog

    try:
        with _MountBatch((content,), cleanup=False) as batch:
            batch.prepare()
            result = _show_window(host, _create, on_dismiss=_on_dismiss_script)
            batch.bind()
        return result
    except BaseException:
        dialog = holder.pop("dialog", None)
        if dialog is not None:
            try:
                host.run_sync(dialog.dismiss)
            except Exception:
                _errors.print_error()
        disposed["done"] = True
        content._dispose_subtree()
        raise
