"""wumin.util.loader — 运行时动态加载 dex/jar/so/apk

用法:
    from wumin.util import loader

    # 加载 dex/jar → 返回类加载器对象
    cl = loader.load_dex("/sdcard/mylib.jar")

    # 从类加载器中拿类 → 返回可调用的类对象
    bb = cl.load_class("com.example.Foo")

    # 调用类对象创建实例（无参或带参）
    aa = bb()
    aa = bb("hello", 42)

    # 调用实例方法 — 桥接自动处理类型转换
    aa.doWork("hello", 42)
    print(bb.getName())          # 类名
    print(cl.list_classes())     # 列出所有类

    # --- .so 原生库 ---
    loader.load_so("/sdcard/libnative.so")

    # --- APK ---
    apk = loader.load_apk("/sdcard/myapp.apk")
    Foo = apk.load_class("com.example.Foo")
"""

import inspect
import os as _os

from wumin.bridge import JavaClass, JavaObject

_DexLoader = None
_NativeLibLoader = None
_script_dir = None


def _get():
    """类加载相关（dex/jar/apk → ClassLoader）。"""
    global _DexLoader
    if _DexLoader is None:
        _DexLoader = JavaClass("com.wumin.python.DexLoader")
    return _DexLoader


def _get_libs():
    """native 库加载相关（.so）。已从 DexLoader 拆到 NativeLibLoader。"""
    global _NativeLibLoader
    if _NativeLibLoader is None:
        _NativeLibLoader = JavaClass("com.wumin.python.NativeLibLoader")
    return _NativeLibLoader


def set_script_dir(path):
    """显式设置脚本目录，用作相对路径的基准。

    传入当前脚本的 __file__:
        loader.set_script_dir(__file__)

    如果不调用此函数，loader 会自动通过调用栈检测脚本目录。
    """
    global _script_dir
    _script_dir = _os.path.dirname(_os.path.abspath(path))


def _resolve(path: str) -> str:
    """将相对路径解析为绝对路径。"""
    global _script_dir

    if _os.path.isabs(path):
        return path

    base = _script_dir
    if base is None:
        base = _auto_detect_script_dir()
        if base is not None:
            _script_dir = base  # 缓存，避免重复扫描调用栈

    if base is not None:
        resolved = _os.path.join(base, path)
        if _os.path.exists(resolved):
            return resolved

    # fallback：交给 Java 侧的 resolvePath 处理
    return path


def _auto_detect_script_dir():
    """从调用栈中检测用户脚本所在目录。"""
    this_file = _os.path.abspath(__file__)
    for frame_info in inspect.stack():
        fname = frame_info.filename
        if fname.startswith('<') or 'importlib' in fname:
            continue
        abs_fname = _os.path.abspath(fname)
        if abs_fname == this_file:
            continue
        return _os.path.dirname(abs_fname)
    return None


class _DexClassLoader:
    """Java DexClassLoader 的 Python 包装。

    委托所有属性访问到底层 ClassLoader，额外提供:
        .load_class(name) → _LoadedClass
        .list_classes()   → Python list[str]
    """

    def __init__(self, path: str, java_cl):
        self._path = path
        self._cl = java_cl

    def load_class(self, class_name: str):
        """加载类，返回可调用的 _LoadedClass。

        用法: Foo = cl.load_class("com.example.Foo")
        """
        java_cls = self._cl.loadClass(class_name)
        return _LoadedClass(self._path, class_name, java_cls)

    def list_classes(self) -> list:
        """列出此 dex/jar 中所有类的完整名称。"""
        return list(_get().listDexClasses(self._path))

    def close(self) -> None:
        """从此 ClassLoader 卸载，释放缓存。下次 load_dex 会重新创建。"""
        _get().unloadDex(self._path)

    def __getattr__(self, name):
        if name.startswith('_'):
            raise AttributeError(name)
        return getattr(self._cl, name)

    def __repr__(self):
        return f"<DexClassLoader: {self._path}>"


class _LoadedClass:
    """Java Class 的 Python 包装，可直接调用创建实例。

    - 调用 bb()→ 创建实例
    - 调用 bb(arg1, arg2) → 带参构造
    - bb.method() → 访问 Java Class 的静态方法/字段
    """

    def __init__(self, path: str, class_name: str, java_cls):
        self._path = path
        self._name = class_name
        self._cls = java_cls

    def __call__(self, *args):
        if args:
            return _get().newInstanceWithArgs(self._path, self._name, *args)
        return _get().newInstance(self._path, self._name)

    def __getattr__(self, name):
        if name.startswith('_'):
            raise AttributeError(name)
        try:
            return _get().getFieldValue(self._cls, name)
        except Exception:
            pass
        def method(*args):
            return _get().callStaticMethod(self._cls, name, *args)
        return method

    def __repr__(self):
        return f"<LoadedClass: {self._name}>"


# ═══════════════════════ 公开 API ═══════════════════════

def load_dex(path: str) -> _DexClassLoader:
    """加载 .dex 或 .jar，返回 _DexClassLoader。

    相对路径会自动解析到当前脚本所在目录。

    用法:
        cl = loader.load_dex("mylib.jar")         # 相对路径
        cl = loader.load_dex("/sdcard/a.jar")      # 绝对路径
        Foo = cl.load_class("com.example.Foo")
        obj = Foo()
    """
    abs_path = _resolve(path)
    java_cl = _get().loadDex(abs_path)
    return _DexClassLoader(abs_path, java_cl)


def load_jar(path: str) -> _DexClassLoader:
    """load_dex 的别名。"""
    return load_dex(path)


def load_class(dex_path: str, class_name: str) -> _LoadedClass:
    """独立函数：从 dex/jar 加载指定类，返回 _LoadedClass。

    等价于 load_dex(path).load_class(name)。
    """
    abs_path = _resolve(dex_path)
    cl = _get().loadDex(abs_path)
    java_cls = cl.loadClass(class_name)
    return _LoadedClass(abs_path, class_name, java_cls)


def list_classes(dex_path: str) -> list:
    """独立函数：列出 dex/jar 中所有类名。"""
    return list(_get().listDexClasses(_resolve(dex_path)))


def new_instance(dex_path: str, class_name: str, *args):
    """独立函数：从 dex/jar 加载类并创建实例（无参或带参）。"""
    abs_path = _resolve(dex_path)
    if args:
        return _get().newInstanceWithArgs(abs_path, class_name, *args)
    return _get().newInstance(abs_path, class_name)


# ═══════════════════════ .so 原生库 ═══════════════════════

def load_so(path: str) -> None:
    """加载 .so 原生库，支持相对路径。"""
    _get_libs().loadLibrary(_resolve(path))


def load_so_by_name(name: str) -> None:
    """按名称加载原生库（搜索标准路径）。

    load_so_by_name("mylib") → System.loadLibrary("mylib")
    """
    _get_libs().loadLibraryName(name)


# ═══════════════════════ APK ═══════════════════════

def load_apk(apk_path: str) -> _DexClassLoader:
    """加载 APK（同时提取 dex 和原生库），返回 _DexClassLoader。

    支持相对路径。

    用法:
        apk = loader.load_apk("myapp.apk")
        Foo = apk.load_class("com.example.MainActivity")
    """
    abs_path = _resolve(apk_path)
    java_cl = _get().loadApk(abs_path)
    return _DexClassLoader(abs_path, java_cl)


def get_apk_info(apk_path: str) -> dict:
    """获取 APK 包信息，返回 dict。

    键: packageName, versionName, versionCode, appName
    """
    return dict(_get().getApkInfo(_resolve(apk_path)))


# ═══════════════════════ 卸载 / 清理 ═══════════════════════

def unload(path: str) -> None:
    """从缓存中移除已加载的 dex/jar，下次 load_dex 会创建新的 ClassLoader。

    可用于热更新场景：替换同路径的 jar 文件后重新加载。
    注意：已加载的类和实例不受影响（Java 不支持真正卸载 ClassLoader）。
    """
    _get().unloadDex(_resolve(path))


def clear_cache() -> None:
    """清空所有缓存的 ClassLoader 和优化后的 dex 临时文件。

    注意：不会卸载已加载的原生库（Android 不支持 dlclose）。
    """
    _get().clearAll()


# ═══════════════════════ 反射辅助 ═══════════════════════

def get_methods(cls) -> list:
    """获取 Java 类的所有公开方法名。"""
    if isinstance(cls, str):
        raise TypeError("get_methods 需要类对象而非字符串，请先调用 load_class()")
    return list(_get().getMethods(cls._cls if hasattr(cls, '_cls') else cls))


def get_fields(cls) -> list:
    """获取 Java 类的所有公开字段名。"""
    if isinstance(cls, str):
        raise TypeError("get_fields 需要类对象而非字符串，请先调用 load_class()")
    return list(_get().getFields(cls._cls if hasattr(cls, '_cls') else cls))


def get_static_field(cls, field_name: str):
    """获取 Java 类的静态字段值。"""
    if isinstance(cls, str):
        raise TypeError("get_static_field 需要类对象而非字符串，请先调用 load_class()")
    return _get().getFieldValue(cls._cls if hasattr(cls, '_cls') else cls, field_name)
