"""Python ↔ Java 桥接。Java 包导入由 wumin.java_imports.install() 显式启用。"""

from .bridge import JavaClass, JavaObject, batch, check_stop, should_stop
from .javaerror import JavaError, JavaImportError
from .proxy import JavaProxyMeta


def __getattr__(name):
    if name == "floaty":
        from . import float as floaty
        globals()[name] = floaty
        return floaty
    raise AttributeError(name)


__all__ = [
    "JavaClass", "JavaObject", "JavaProxyMeta", "JavaError", "JavaImportError",
    "batch", "check_stop", "should_stop",
]
