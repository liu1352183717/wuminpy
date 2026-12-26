"""Android convenience APIs for WuminPy scripts.

This module intentionally avoids the accessibility service. It is suitable for
plain scripts and UI scripts. Automation gestures/selectors still live in
``wumin.auto``.
"""

from __future__ import annotations

from typing import Iterable

from wumin.bridge import JavaClass
from wumin.util.context import (
    get_current_activity,
    get_current_context,
    is_virtual_ui_window,
    show_toast,
)


Build = JavaClass("android.os.Build")
BuildVersion = JavaClass("android.os.Build$VERSION")
ActivityCompat = JavaClass("androidx.core.app.ActivityCompat")
BroadcastReceiver = JavaClass("android.content.BroadcastReceiver")
ClipboardManager = JavaClass("android.content.ClipboardManager")
ClipData = JavaClass("android.content.ClipData")
Context = JavaClass("android.content.Context")
Intent = JavaClass("android.content.Intent")
IntentFilter = JavaClass("android.content.IntentFilter")
ManifestPermission = JavaClass("android.Manifest$permission")
PackageManager = JavaClass("android.content.pm.PackageManager")
PermissionUtils = JavaClass("com.wumin.core.PermissionUtils")
Settings = JavaClass("android.provider.Settings")
Uri = JavaClass("android.net.Uri")


CAMERA = ManifestPermission.CAMERA
INTERNET = ManifestPermission.INTERNET
POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"
READ_EXTERNAL_STORAGE = ManifestPermission.READ_EXTERNAL_STORAGE
RECORD_AUDIO = ManifestPermission.RECORD_AUDIO
VIBRATE = ManifestPermission.VIBRATE
WRITE_EXTERNAL_STORAGE = ManifestPermission.WRITE_EXTERNAL_STORAGE
MANAGE_EXTERNAL_STORAGE = "android.permission.MANAGE_EXTERNAL_STORAGE"
SYSTEM_ALERT_WINDOW = "android.permission.SYSTEM_ALERT_WINDOW"
WRITE_SETTINGS = "android.permission.WRITE_SETTINGS"
ACCESS_FINE_LOCATION = ManifestPermission.ACCESS_FINE_LOCATION
ACCESS_COARSE_LOCATION = ManifestPermission.ACCESS_COARSE_LOCATION
READ_CONTACTS = ManifestPermission.READ_CONTACTS
WRITE_CONTACTS = ManifestPermission.WRITE_CONTACTS
CALL_PHONE = ManifestPermission.CALL_PHONE
READ_PHONE_STATE = ManifestPermission.READ_PHONE_STATE
SEND_SMS = ManifestPermission.SEND_SMS
READ_SMS = ManifestPermission.READ_SMS
RECEIVE_SMS = ManifestPermission.RECEIVE_SMS


def context(prefer_activity: bool = True):
    """Return the current Activity context when available, otherwise app context."""
    return get_current_context(prefer_activity=prefer_activity)


def sdk_int() -> int:
    """Return Android SDK version."""
    return int(BuildVersion.SDK_INT)


def package_name() -> str:
    """Return this app's package name."""
    return str(context(False).getPackageName())


def toast(text, long: bool = False) -> None:
    """Show a Toast from any script thread."""
    show_toast(str(text), 1 if long else 0)


def check_permission(permission: str) -> bool:
    """Return True if an Android manifest/runtime permission is currently granted."""
    return bool(PermissionUtils.checkAll(context(False), [str(permission)]))


def has_permissions(*permissions: str) -> bool:
    """Return True when all supplied permissions are granted."""
    return bool(PermissionUtils.checkAll(context(False), _flatten_permissions(permissions)))


def has_any_permission(*permissions: str) -> bool:
    """Return True when any supplied permission is granted."""
    return bool(PermissionUtils.checkAny(context(False), _flatten_permissions(permissions)))


def missing_permissions(*permissions: str) -> list[str]:
    """Return permissions that are not currently granted."""
    return list(PermissionUtils.missing(context(False), _flatten_permissions(permissions)))


def request_permissions(*permissions: str, request_code: int = 1001) -> bool:
    """Request runtime permissions when a UI Activity is available.

    Returns True when all permissions are already granted or a request was sent.
    Returns False for plain/background scripts where Android cannot show a
    runtime permission dialog without an Activity.
    """
    requested = _flatten_permissions(permissions)
    missing = missing_permissions(*requested)
    if not missing:
        return True

    activity = get_current_activity(required=False)
    if activity is None:
        toast("Permission dialog requires a UI script.")
        return False
    if is_virtual_ui_window(activity):
        toast("虚拟屏预览里不能弹运行时权限框，请在宿主中用「运行」授权")
        return False

    return bool(PermissionUtils.request(activity, missing))


def request_permissions_sync(*permissions: str, timeout_ms: int = 0) -> bool:
    """Request permissions and wait for the XXPermissions callback.

    This only works from a UI script because Android permission dialogs require
    an Activity. timeout_ms=0 waits indefinitely.
    """
    requested = _flatten_permissions(permissions)
    if has_permissions(requested):
        return True
    activity = get_current_activity(required=False)
    if activity is None:
        toast("Permission dialog requires a UI script.")
        return False
    if is_virtual_ui_window(activity):
        toast("虚拟屏预览里不能弹运行时权限框，请在宿主中用「运行」授权")
        return False
    return bool(PermissionUtils.requestSync(activity, requested, int(timeout_ms)))


def open_permission_settings(*permissions: str) -> bool:
    """Open XXPermissions settings page, optionally focused on permissions."""
    activity = get_current_activity(required=False)
    if activity is not None and permissions and not is_virtual_ui_window(activity):
        PermissionUtils.openSettings(activity, _flatten_permissions(permissions))
        return True
    PermissionUtils.openSettings(context(False))
    return True


def permission_name(permission: str) -> str:
    """Resolve shortcut permission names to Android permission names."""
    return str(PermissionUtils.toPermissionName(str(permission)))


def open_settings(action=None) -> bool:
    """Open an Android settings screen."""
    action = action or Settings.ACTION_SETTINGS
    return start_activity(Intent(str(action)))


def open_app_settings(pkg: str | None = None) -> bool:
    """Open this app's details settings page."""
    pkg = pkg or package_name()
    intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
    intent.setData(Uri.parse("package:" + str(pkg)))
    return start_activity(intent)


def open_accessibility_settings() -> bool:
    """Open Android accessibility settings."""
    return open_settings(Settings.ACTION_ACCESSIBILITY_SETTINGS)


def open_notification_settings() -> bool:
    """Open notification settings for this app."""
    intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
    intent.putExtra(Settings.EXTRA_APP_PACKAGE, package_name())
    return start_activity(intent)


def open_location_settings() -> bool:
    """Open Android location settings."""
    return open_settings(Settings.ACTION_LOCATION_SOURCE_SETTINGS)


def open_battery_optimization_settings() -> bool:
    """Open battery optimization settings."""
    return open_settings(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)


def open_overlay_settings(pkg: str | None = None) -> bool:
    """Open overlay permission settings for this app."""
    pkg = pkg or package_name()
    intent = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
    intent.setData(Uri.parse("package:" + str(pkg)))
    return start_activity(intent)


def can_draw_overlays() -> bool:
    """Return True if SYSTEM_ALERT_WINDOW overlay access is granted."""
    if sdk_int() < 23:
        return True
    return bool(Settings.canDrawOverlays(context(False)))


def start_activity(intent) -> bool:
    """Start an Activity, adding NEW_TASK when using application context."""
    activity = get_current_activity(required=False)
    real_activity = activity is not None and not is_virtual_ui_window(activity)
    ctx = activity if real_activity else context(prefer_activity=False)
    if not real_activity:
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    ctx.startActivity(intent)
    return True


def open_uri(uri: str, action=None) -> bool:
    """Open a URI using Android intent resolution."""
    action = action or Intent.ACTION_VIEW
    intent = Intent(str(action), Uri.parse(str(uri)))
    return start_activity(intent)


def share_text(text: str, title: str = "Share") -> bool:
    """Open Android share sheet for plain text."""
    intent = Intent(Intent.ACTION_SEND)
    intent.setType("text/plain")
    intent.putExtra(Intent.EXTRA_TEXT, str(text))
    chooser = Intent.createChooser(intent, str(title))
    return start_activity(chooser)


def set_clip(text: str, label: str = "text") -> None:
    """Set plain text to Android clipboard."""
    cm = context(False).getSystemService(Context.CLIPBOARD_SERVICE)
    cm.setPrimaryClip(ClipData.newPlainText(str(label), str(text)))


def get_clip(default: str = "") -> str:
    """Return Android clipboard plain text when available."""
    cm = context(False).getSystemService(Context.CLIPBOARD_SERVICE)
    clip = cm.getPrimaryClip()
    if clip is None or int(clip.getItemCount()) <= 0:
        return default
    text = clip.getItemAt(0).coerceToText(context(False))
    return default if text is None else str(text)


def version_name(package: str | None = None) -> str:
    """Return the versionName of this app or another installed package."""
    ctx = context(False)
    pkg = str(package or ctx.getPackageName())
    info = ctx.getPackageManager().getPackageInfo(pkg, 0)
    return str(info.versionName or "")


def version_code(package: str | None = None) -> int:
    """Return the versionCode of this app or another installed package."""
    ctx = context(False)
    pkg = str(package or ctx.getPackageName())
    info = ctx.getPackageManager().getPackageInfo(pkg, 0)
    if sdk_int() >= 28:
        return int(info.getLongVersionCode())
    return int(info.versionCode)


def is_installed(package: str) -> bool:
    """Return whether the given package is installed on the device."""
    pm = context(False).getPackageManager()
    try:
        pm.getPackageInfo(str(package), 0)
        return True
    except Exception:
        return False


_receiver_proxy_cls = None


def _get_receiver_proxy_cls():
    global _receiver_proxy_cls
    if _receiver_proxy_cls is None:
        from wumin.proxy import JavaProxyMeta

        class _CallbackReceiver(BroadcastReceiver, metaclass=JavaProxyMeta):
            def onReceive(self, ctx, intent):
                cb = getattr(self, "_callback", None)
                if cb is not None:
                    cb(intent)

        _receiver_proxy_cls = _CallbackReceiver
    return _receiver_proxy_cls


def register_receiver(callback, *actions, context=None):
    """Register a Python callback for broadcasts; returns an unregister function.

    ``actions`` may be given as separate arguments or a single iterable.  The
    receiver is unregistered automatically when the current script task exits.
    """
    if not callable(callback):
        raise TypeError("callback must be callable")
    names = []
    for action in actions:
        if isinstance(action, (list, tuple, set)):
            names.extend(str(a) for a in action if a)
        elif action:
            names.append(str(action))
    if not names:
        raise ValueError("at least one broadcast action is required")

    import threading
    import javabridge
    from wumin.util import resources

    resources._check_open()
    intent_filter = IntentFilter()
    for action in names:
        intent_filter.addAction(action)
    ctx = context if context is not None else get_current_context(prefer_activity=False)
    lock = threading.Lock()
    cancel_exit = None
    closing = False
    receiver = _get_receiver_proxy_cls()()

    def unregister():
        nonlocal receiver, ctx, cancel_exit, closing
        with lock:
            if receiver is None or closing:
                return False
            closing = True
        try:
            # JNI 调用会释放 GIL，不持锁等待 Android。
            ctx.unregisterReceiver(receiver)
        except BaseException as exc:
            with lock:
                closing = False
            # Android 注销失败时保留退出登记，允许稍后重试。
            if isinstance(exc, Exception):
                return False
            raise
        with lock:
            old, receiver = receiver, None
            ctx = None
            undo, cancel_exit = cancel_exit, None
        if undo is not None:
            undo()
        old._callback = None
        javabridge.release_object(old.__proxy__.ref)
        return True

    registered = False
    try:
        receiver._callback = callback
        if int(BuildVersion.SDK_INT) >= 33:
            ctx.registerReceiver(receiver, intent_filter, int(Context.RECEIVER_NOT_EXPORTED))
        else:
            ctx.registerReceiver(receiver, intent_filter)
        registered = True
        with lock:
            cancel_exit = resources._auto_kind("receiver", unregister)
    except BaseException:
        # 在 registerReceiver 返回前任务可能已进入退出阶段。
        if registered:
            try:
                ctx.unregisterReceiver(receiver)
            except Exception:
                pass
        receiver._callback = None
        javabridge.release_object(receiver.__proxy__.ref)
        raise
    return unregister


def _flatten_permissions(values: Iterable) -> list[str]:
    result: list[str] = []
    for value in values:
        if value is None:
            continue
        if isinstance(value, (list, tuple, set)):
            result.extend(_flatten_permissions(value))
        else:
            result.append(str(value))
    return result
