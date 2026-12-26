# wumin/ui/activity.py
from wumin.bridge import JavaClass
from wumin.proxy import JavaProxyMeta
from wumin.util.context import require_current_activity
from .events import safe_call


DefaultLifecycleObserver = JavaClass("androidx.lifecycle.DefaultLifecycleObserver")


class LifecycleObserver(DefaultLifecycleObserver, metaclass=JavaProxyMeta):
    def __init__(self):
        self._callbacks = {
            "onCreate": None,
            "onStart": None,
            "onResume": None,
            "onPause": None,
            "onStop": None,
            "onDestroy": None,
        }

    def set_callback(self, method, func):
        self._callbacks[method] = func

    def _call(self, method, owner):
        cb = self._callbacks.get(method)
        if cb:
            safe_call(cb, owner, label="lifecycle %s callback" % method)

    def onCreate(self, owner):
        self._call("onCreate", owner)

    def onStart(self, owner):
        self._call("onStart", owner)

    def onResume(self, owner):
        self._call("onResume", owner)

    def onPause(self, owner):
        self._call("onPause", owner)

    def onStop(self, owner):
        self._call("onStop", owner)

    def onDestroy(self, owner):
        self._call("onDestroy", owner)


def get_current_activity():
    return require_current_activity()


__all__ = [
    "LifecycleObserver",
    "get_current_activity",
]
