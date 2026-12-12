from typing import Any, Callable

from wumin.bridge import JavaObject


class LifecycleObserver:
    def set_callback(self, method: str, func: Callable[..., Any]) -> None: ...


def get_current_activity() -> JavaObject: ...
