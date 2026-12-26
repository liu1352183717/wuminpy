from wumin.bridge import JavaClass, JavaObject
from wumin.proxy import JavaProxyMeta
from wumin.jtypes import jint
import javabridge


AppContext = JavaClass("com.wumin.core.AppContext")
Runnable = JavaClass("java.lang.Runnable")
Handler = JavaClass("android.os.Handler")
Looper = JavaClass("android.os.Looper")
ToastJava = JavaClass("android.widget.Toast")
UiUtils = JavaClass("com.wumin.core.UiUtils")

_PYTHON_UI_ACTIVITY_CLASS = "com.wumin.ui.PythonUIActivity"
_python_ui_activity = None
_VIRTUAL_UI_WINDOW_CLASS = "com.wumin.virtualui.VirtualUiWindow"
_virtual_ui_window = None
_virtual_ui_window_checked = False


def _get_python_ui_activity_class():
    global _python_ui_activity
    if _python_ui_activity is not None:
        return _python_ui_activity
    try:
        if not javabridge.is_java_class(_PYTHON_UI_ACTIVITY_CLASS):
            return None
        _python_ui_activity = JavaClass(_PYTHON_UI_ACTIVITY_CLASS)
        return _python_ui_activity
    except Exception:
        return None


def get_application_context() -> JavaObject:
    """Return the process-wide Android Application context."""
    return AppContext.get()


def _get_virtual_ui_window(script_id):
    """Return the host-only virtual-screen window facade, or None.

    The class only exists in the host App's :ui_virtual process (virtual-screen
    Python UI debugging); standalone templates and normal script processes do
    not have it, so a missing class is a normal, silent miss.
    """
    global _virtual_ui_window, _virtual_ui_window_checked
    if not _virtual_ui_window_checked:
        _virtual_ui_window_checked = True
        try:
            if javabridge.is_java_class(_VIRTUAL_UI_WINDOW_CLASS):
                _virtual_ui_window = JavaClass(_VIRTUAL_UI_WINDOW_CLASS)
        except Exception:
            _virtual_ui_window = None
    cls = _virtual_ui_window
    if cls is None:
        return None
    try:
        if script_id:
            window = cls.getForScript(script_id)
        else:
            window = cls.getCurrent()
    except Exception:
        return None
    return window if window is not None else None


def is_virtual_ui_window(obj) -> bool:
    """True when *obj* is the host App's virtual-screen host facade.

    It behaves like a Context/Activity host for wumin.ui, but it is NOT a real
    Activity: runtime permission dialogs and Activity-only APIs are not
    available. Callers that truly need an Activity use this to fall back.
    """
    if obj is None:
        return False
    try:
        return str(obj.getClass().getName()) == _VIRTUAL_UI_WINDOW_CLASS
    except Exception:
        return False


def get_current_script_id():
    """Return the script id injected by PythonRunner, or None."""
    try:
        from wumin.proxy import _get_current_script_id, _get_script_id
        script_id = _get_current_script_id()
        if script_id:
            return script_id
        script_id = _get_script_id()
        if script_id and script_id != "global":
            return script_id
    except Exception:
        pass
    return None


def get_current_activity(required: bool = False):
    """Return the current Python UI host window for this script, or None.

    Normally this is the ``PythonUIActivity``. In the host App's virtual-screen
    debugging process it is the ``VirtualUiWindow`` facade (a ContextThemeWrapper
    with the same window-host methods), so wumin.ui's UiHost can drive a
    Presentation instead of an Activity without a separate host API.
    """
    activity = None
    ui_activity = _get_python_ui_activity_class()
    script_id = get_current_script_id()
    if ui_activity is not None:
        if script_id:
            try:
                activity = ui_activity.getActivityForScript(script_id)
            except Exception:
                activity = None
        if activity is None and script_id is None:
            try:
                activity = ui_activity.getOnlyActivity()
            except Exception:
                activity = None
    if activity is None:
        activity = _get_virtual_ui_window(script_id)
    if activity is None and required:
        raise RuntimeError("No current Python UI Activity. Run this from a .ui.py script.")
    return activity


def require_current_activity():
    """Return the current Python UI Activity, raising when unavailable."""
    return get_current_activity(required=True)


def is_ui_script() -> bool:
    """True when the current script has an active Python UI Activity."""
    return get_current_activity(required=False) is not None


def get_current_context(prefer_activity: bool = True) -> JavaObject:
    """Return Activity context for UI scripts, otherwise Application context."""
    if prefer_activity:
        activity = get_current_activity(required=False)
        if activity is not None:
            return activity
    return get_application_context()


def _create_runnable(func):
    class _Runnable(Runnable, metaclass=JavaProxyMeta):
        def run(self):
            try:
                func()
            finally:
                # 仅用于一次性 UI 投递，不让代理注册表持有已经执行完的闭包。
                javabridge.release_object(self.__proxy__.ref)
    return _Runnable()


def _is_main_thread():
    try:
        current = Looper.myLooper()
        main = Looper.getMainLooper()
        if current is None or main is None:
            return False
        return str(current.toString()) == str(main.toString())
    except Exception:
        return False


def run_on_ui_thread(func, prefer_activity: bool = True):
    """Run callable on Android main thread."""
    if _is_main_thread():
        func()
        return

    activity = get_current_activity(required=False) if prefer_activity else None
    runnable = _create_runnable(func)
    if activity is not None:
        try:
            activity.runOnUiThread(runnable)
            return
        except Exception:
            pass

    try:
        handler = Handler(Looper.getMainLooper())
        if not handler.post(runnable):
            raise RuntimeError("UI thread rejected runnable")
    except BaseException:
        javabridge.release_object(runnable.__proxy__.ref)
        raise


def show_toast(text, duration: int = 0):
    """Show an Android Toast without retaining a Python callback."""
    UiUtils.showToast(str(text), jint(duration))
