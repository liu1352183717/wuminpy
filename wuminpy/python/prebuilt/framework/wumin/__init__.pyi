# /sdcard/pyscripts/wumin/__init__.pyi

from typing import Any
import types

# 🌟 1. 显式导出：使用 `as` 语法，LSP 才会知道这些类是公开给外部用的
from .bridge import JavaClass as JavaClass
from .bridge import JavaObject as JavaObject
from .proxy import JavaProxyMeta as JavaProxyMeta

# 2. 声明你定义的内部类和函数
class _JavaPackageProxy:
    java_path: str
    def __init__(self, java_path: str = '') -> None: ...
    def __getattr__(self, name: str) -> Any: ...

class _WuminImportHook:
    def find_spec(self, fullname: str, path: Any, target: Any = None) -> Any: ...
    def create_module(self, spec: Any) -> types.ModuleType: ...
    def exec_module(self, module: types.ModuleType) -> None: ...

def install_hook() -> None:
    """注册 wumin 的全局导入钩子"""
    ...

# 🌟 3. 终极魔法（PEP 562）：模块级 __getattr__
# 这行代码告诉 VS Code："只要是你在 wumin 模块里找不到的属性（比如 wumin.java），
# 统统不要报红线，并且把它们当作 Any 类型处理！"
def __getattr__(name: str) -> Any: ...
