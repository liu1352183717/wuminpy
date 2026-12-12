# /sdcard/pyscripts/wumin/bridge.pyi
from typing import Any, List, Set

def report_exception(e: Exception, ctx: str = "") -> None:
    """向标准错误输出报告 Java 调用异常"""
    ...

class JavaClazz(type):
    """Java 类的元类包装器，支持静态方法调用"""
    class_name: str
    _members_loaded: bool
    _java_fields: Set[str]
    _java_methods: Set[str]

    def __getattr__(cls, name: str) -> Any: ...
    def __call__(cls, *args: Any) -> 'JavaObject':
        """调用构造函数，返回 Java 实例对象"""
        ...

class JavaObject:
    """表示一个真实的 Java 实例对象"""
    ref: str
    use_super: bool

    def __init__(self, ref: str, use_super: bool = False) -> None: ...
    def __getattr__(self, name: str) -> Any: ...
    def __setattr__(self, name: str, value: Any) -> None: ...

def JavaClass(path: str) -> Any:
    """
    通过全限定名获取 Java 类。
    例如: String = JavaClass("java.lang.String")
    """
    ...