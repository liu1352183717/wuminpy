class JavaError(RuntimeError):
    """Java 异常在 Python 中的表示"""
    java_class: str
    java_stacktrace: str
    def __init__(self, message: str, java_class_name: str = "java.lang.RuntimeException") -> None: ...

class JavaImportError(ImportError):
    """Java 类导入失败时抛出"""
    class_name: str
    reason: str
    def __init__(self, class_name: str, reason: str = "") -> None: ...