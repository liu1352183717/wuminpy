# -*- coding: utf-8 -*-
"""桥接对外契约（API surface）冻结测试。

这里锁的是「上层脚本能看见的东西」：名字、可调用性、几条关键语义。
以后重构桥接内部实现，只要不破坏这些，就不该被上层感知；
一旦有人改了这里，说明是对外行为变了——要么是有意的破坏性升级（同时更新本文件与
docs/bridge-call-paths.md 的「脚本 API」章节），要么是回归。

在 App 内嵌解释器运行（由 verify.py 注入 pulse/stage/RESULT_PATH）。
"""
import json
import javabridge
from wumin.bridge import JavaClass, JavaObject

R = []

_pulse = globals().get("pulse") or (lambda _m: None)
_stage = globals().get("stage") or (lambda _m: None)
_out = globals().get("RESULT_PATH") or "/sdcard/PYScripts/bridge_api_contract.json"


def t(name, fn, expect=None, expect_error=False):
    _stage("run " + name)
    try:
        v = fn()
        if expect_error:
            R.append([name, False, "expected error, got %r" % (repr(v)[:60],)])
        else:
            ok = True if expect is None else (v == expect)
            R.append([name, ok, repr(v)[:110] if ok else "got %r want %r" % (v, expect)])
    except BaseException as e:
        msg = "%s: %s" % (type(e).__name__, str(e)[:100])
        R.append([name, expect_error, msg])
    _pulse("%s %s" % (name, "ok" if R[-1][1] else "FAIL"))


# 对外承诺的 javabridge 入口。新增函数不算破坏（用子集校验），
# 删掉或改名就会在这里红。
CONTRACT_NAMES = [
    "bind_ctor", "bind_field", "bind_instance", "bind_static",
    "call_batch", "call_instance", "call_static", "call_super",
    "clear_class_cache", "create_subclass",
    "get_field", "get_instance_members", "get_static_members",
    "is_instance", "is_java_class", "is_same_object",
    "new_array", "new_instance", "release_object",
    "set_field", "should_stop", "check_stop",
]
DIAGNOSTIC_NAMES = [
    "diag_cache_prime", "diag_cache_reset", "diag_callback_collect",
    "diag_get",
    "set_gil_release", "stats_cb_get", "stats_cb_reset", "stats_get",
    "stats_reset",
]


def names_present():
    have = set(dir(javabridge))
    return sorted(n for n in CONTRACT_NAMES if n not in have)
t("contract_names_present", names_present, [])


def names_callable():
    return [n for n in CONTRACT_NAMES
            if not callable(getattr(javabridge, n, None))]
t("contract_names_callable", names_callable, [])


def diagnostic_surface_consistent():
    visible = [n for n in DIAGNOSTIC_NAMES if hasattr(javabridge, n)]
    return (not visible or len(visible) == len(DIAGNOSTIC_NAMES)) and all(
        callable(getattr(javabridge, n, None)) for n in visible)
t("contract_diagnostic_surface", diagnostic_surface_consistent, True)


def java_class_returns_object():
    sb = JavaClass("java.lang.StringBuilder")()
    sb.append("x")
    return isinstance(sb, JavaObject) and str(sb) == "x"
t("contract_javaobject_type", java_class_returns_object, True)


def equality_semantics():
    """`==` 走 Java 实例身份/equals；不再自动与 Python str 的 toString 比较。"""
    SB = JavaClass("java.lang.StringBuilder")
    a, b = SB(), SB()
    a.append("x")
    return [a == a, a == b, a == "not-a-java-object", a == "x",
            str(a) == "x", hash(a) == hash(a)]
t("contract_equality", equality_semantics, [True, False, False, False, True, True])


def str_semantics():
    SB = JavaClass("java.lang.StringBuilder")
    sb = SB()
    sb.append("wumin")
    return str(sb)
t("contract_str", str_semantics, "wumin")


def java_exception_type():
    from wumin import JavaError
    from wumin.javaerror import JavaError as NativeError
    from wumin.bridge import JavaError as BridgeError
    try:
        JavaClass("java.lang.Integer")("abc")
    except JavaError as error:
        return (type(error) is NativeError is BridgeError
                and isinstance(error, RuntimeError)
                and error.java_class == "java.lang.NumberFormatException"
                and bool(error.java_stacktrace))
    return False
t("contract_java_exception", java_exception_type, True)


def class_import_failure():
    from wumin import JavaImportError
    path = "java.lang.NoSuchWuminClass"
    try:
        JavaClass(path)
    except JavaImportError as error:
        return isinstance(error, ImportError) and error.class_name == path and bool(error.reason)
    return False
t("contract_class_import_failure", class_import_failure, True)


def public_exports():
    import wumin
    expected = {"JavaClass", "JavaObject", "JavaProxyMeta", "JavaError", "JavaImportError",
                "batch", "should_stop", "check_stop"}
    return (set(wumin.__all__) == expected
            and all(callable(getattr(wumin, name)) for name in expected)
            and wumin.should_stop() is False and wumin.check_stop() is None)
t("contract_public_exports", public_exports, True)


def no_fake_modules():
    import importlib
    for name in ("wumin.javaError", "wumin.java.lang", "wumin.misspelled"):
        try:
            importlib.import_module(name)
        except ModuleNotFoundError:
            continue
        return False
    return True
t("contract_no_fake_modules", no_fake_modules, True)


def no_ignored_arguments():
    from wumin.jtypes import jfloat, jdouble, jint
    for convert in (jfloat, jdouble):
        try:
            convert(1.25, truncate=True)
        except TypeError:
            continue
        return False
    return jint(1 << 32, truncate=True).value == 0
t("contract_no_ignored_arguments", no_ignored_arguments, True)


def no_fake_static_methods():
    return not hasattr(JavaClass("java.lang.Runnable"), "missingMethod")
t("contract_empty_members", no_fake_static_methods, True)


def missing_member_type():
    try:
        JavaClass("java.lang.StringBuilder")().nope_not_here()
        return "no-error"
    except Exception as e:  # noqa: BLE001
        return type(e).__name__
t("contract_missing_member", missing_member_type, "AttributeError")


def array_bounds_type():
    """Java 集合越界保留 JavaError。"""
    lst = JavaClass("java.util.ArrayList")()
    try:
        lst.get(5)
        return "no-error"
    except Exception as e:  # noqa: BLE001
        return type(e).__name__
t("contract_array_bounds", array_bounds_type, "JavaError")


def batch_returns_list():
    from wumin import batch
    math = JavaClass("java.lang.Math")
    a, b = batch([(math, "abs", [-7]), (math, "max", [3, 9])])
    return [a, b, isinstance(a, int)]
t("contract_batch_chain", batch_returns_list, [7, 9, True])


def subclass_factory_present():
    """脚本注册 Java 子类（回调）的入口必须还在。"""
    return callable(getattr(javabridge, "create_subclass", None))
t("contract_subclass_entry", subclass_factory_present, True)


def bind_static_rejects_instance_method():
    """把实例方法当静态方法绑定，必须在绑定阶段就失败。

    曾经这里是挂死：bind_static("java.lang.StringBuilder", "append") 返回了假句柄，
    调用时解析不出静态方法，进去的路径既不返回也不抛异常，30s/60s 都不动。
    现在 createStatic 会先按名字 + STATIC 修饰扫一遍，不存在就直接 AttributeError。
    """
    try:
        javabridge.bind_static("java.lang.StringBuilder", "append")
        return "no-error"
    except AttributeError:
        return "AttributeError"
    except BaseException as e:  # noqa: BLE001
        return type(e).__name__
t("contract_bind_static_rejects_instance", bind_static_rejects_instance_method,
  "AttributeError")


def explicit_java_imports():
    from wumin.java_imports import install
    install()
    from java.lang import Math
    return (Math.max(2, 3) == 3 and
            JavaClass("java.util.Map.Entry") is JavaClass("java.util.Map$Entry"))
t("contract_explicit_java_imports", explicit_java_imports, True)


summary = {"total": len(R), "passed": sum(1 for r in R if r[1]),
           "failed": sum(1 for r in R if not r[1]), "results": R}
open(_out, "w", encoding="utf-8").write(json.dumps(summary, ensure_ascii=False))
print("API_CONTRACT total=%d pass=%d fail=%d" % (len(R), summary["passed"], summary["failed"]))
