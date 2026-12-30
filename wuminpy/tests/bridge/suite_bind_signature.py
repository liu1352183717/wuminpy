"""显式签名绑定（bind_static / bind_instance 的第三个参数）回归套件。"""
import json
import threading
import time

from wumin.bridge import JavaClass
import javabridge

results = []

_pulse = globals().get("pulse") or (lambda _m: None)
_stage = globals().get("stage") or (lambda _m: None)
_out = globals().get("RESULT_PATH") or "/sdcard/PYScripts/bridge_suite_bindsig.json"


def t(name, fn, expect=None):
    _stage("run " + name)
    t0 = time.perf_counter()
    try:
        v = fn()
        ms = (time.perf_counter() - t0) * 1000
        ok = True if expect is None else (v == expect)
        results.append({"name": name, "ok": ok, "ms": round(ms, 2),
                        "value": repr(v)[:120] if ok else "got %r expect %r" % (v, expect)})
        _pulse("%s %s %.1fms" % (name, "ok" if ok else "FAIL", ms))
    except Exception as e:
        ms = (time.perf_counter() - t0) * 1000
        results.append({"name": name, "ok": False, "ms": round(ms, 2),
                        "error": "%s: %s" % (type(e).__name__, str(e)[:160])})
        _pulse("%s FAIL %.1fms" % (name, ms))


def err_type(fn):
    try:
        fn()
        return "no-error"
    except Exception as e:  # noqa: BLE001
        return type(e).__name__


# 1) 静态：显式签名
def static_basic():
    f = javabridge.bind_static("java.lang.Math", "max", "(II)I")
    return (f(3, 5), f(10, 2))


t("bindsig_static_basic", static_basic, (5, 10))


# 2) 同名重载：String.valueOf(char) vs 默认自动选择（int）
def overload_char():
    f = javabridge.bind_static("java.lang.String", "valueOf", "(C)Ljava/lang/String;")
    return f("A")  # char 参数要的是单字符字符串，不是整数


t("bindsig_overload_char", overload_char, "A")


def overload_char_differs_from_auto():
    return str(JavaClass("java.lang.String").valueOf(65))


t("bindsig_overload_auto_is_int", overload_char_differs_from_auto, "65")


# 3) 同名重载：Math.abs(long) 的显式签名
def overload_long():
    f = javabridge.bind_static("java.lang.Math", "abs", "(J)J")
    return f(-5)


t("bindsig_overload_long", overload_long, 5)


# 4) 对象参数 + 对象返回
def object_arg():
    f = javabridge.bind_static("java.lang.Integer", "parseInt", "(Ljava/lang/String;)I")
    return f("42")


t("bindsig_object_arg", object_arg, 42)


# 5) 数组参数 + 数组返回
def array_arg_return():
    f = javabridge.bind_static("java.util.Arrays", "copyOf", "([II)[I")
    return list(f([1, 2, 3], 5))


t("bindsig_array", array_arg_return, [1, 2, 3, 0, 0])


# 6) 实例绑定：显式 (C) 重载
def instance_overload():
    sb = JavaClass("java.lang.StringBuilder")("x")
    f = javabridge.bind_instance(sb.ref, "append", "(C)Ljava/lang/StringBuilder;")
    f("A")
    return str(sb.toString())


t("bindsig_instance_char", instance_overload, "xA")


def instance_default():
    sb = JavaClass("java.lang.StringBuilder")("x")
    sb.append(65)
    return str(sb.toString())


t("bindsig_instance_auto_is_int", instance_default, "x65")


# 7) 错误签名在绑定时报错
def bad_sig_unknown_overload():
    return err_type(lambda: javabridge.bind_static("java.lang.Math", "max", "(I)I"))


t("bindsig_bad_overload", bad_sig_unknown_overload, "AttributeError")


def bad_sig_malformed():
    return err_type(lambda: javabridge.bind_static("java.lang.Math", "max", "(II"))


t("bindsig_bad_descriptor", bad_sig_malformed, "AttributeError")


def bad_sig_instance():
    sb = JavaClass("java.lang.StringBuilder")("x")
    return err_type(lambda: javabridge.bind_instance(sb.ref, "append", "(ZZ)Ljava/lang/StringBuilder;"))


t("bindsig_bad_instance", bad_sig_instance, "AttributeError")


# 8) 参数与显式签名不匹配：TypeError
def arg_mismatch():
    f = javabridge.bind_static("java.lang.Math", "max", "(II)I")
    return err_type(lambda: f("a", 1))


t("bindsig_arg_mismatch", arg_mismatch, "TypeError")


def boolean_boundary():
    from wumin.jtypes import jboolean, jint
    boolean = javabridge.bind_static("java.lang.Boolean", "toString", "(Z)Ljava/lang/String;")

    class Truth:
        def __bool__(self):
            raise AssertionError("unexpected truth conversion")

    for value in ("false", 0, 1, None, jint(1), Truth()):
        if err_type(lambda: boolean(value)) != "TypeError":
            return repr(value)
    return boolean(False), boolean(jboolean(True))


t("bindsig_boolean_boundary", boolean_boundary, ("false", "true"))


def numeric_boundary():
    from wumin.jtypes import jboolean
    for code in "BSIJFD":
        pick = javabridge.bind_static("com.wumin.python.JTypeFixture", "pick",
                                      "(%s)Ljava/lang/String;" % code)
        for value in (False, True, jboolean(False)):
            if err_type(lambda: pick(value)) != "TypeError":
                return code, repr(value)
    builder = JavaClass("java.lang.StringBuilder")()
    append = javabridge.bind_instance(builder.ref, "append", "(I)Ljava/lang/StringBuilder;")
    rejected = err_type(lambda: append(True))
    append(42)
    return rejected, builder.toString()


t("bindsig_numeric_boundary", numeric_boundary, ("TypeError", "42"))


def static_overload_switch():
    maximum = JavaClass("java.lang.Math").max
    for _ in range(8):
        if (maximum(3, 5), maximum(2**40, 7), maximum(1.5, 2.25)) != (5, 2**40, 2.25):
            return False
        if hasattr(javabridge, "diag_cache_reset"):
            javabridge.diag_cache_reset()
    return maximum(2, 3) == 3


t("bindsig_static_overload_switch", static_overload_switch, True)


def static_cache_eviction():
    # Exercise eviction in a release build without diag_cache_reset. Vary nine
    # signed byte/short buckets for more than the 256 cached FastInvoke entries.
    maximum = JavaClass("java.lang.Math").max
    total = JavaClass("com.wumin.python.BridgeManyArgsFixture").sum40
    for _ in range(3):
        if maximum(4, 9) != 9:
            return False
    for mask in range(300):
        args = [128 if mask & (1 << i) else 0 for i in range(9)] + [0] * 31
        if total(*args) != sum(args):
            return False
    return maximum(11, 6) == 11 and maximum(3, 8) == 8


t("bindsig_static_cache_eviction", static_cache_eviction, True)


def blocking_method_releases_gil():
    # The releasing Python thread must run while Java is waiting. Bound the
    # wait so a GIL regression fails the case instead of hanging the suite.
    semaphore = JavaClass("java.util.concurrent.Semaphore")(0)
    millis = JavaClass("java.util.concurrent.TimeUnit").MILLISECONDS
    acquire = javabridge.bind_instance(semaphore.ref, "tryAcquire",
                                      "(JLjava/util/concurrent/TimeUnit;)Z")
    start = threading.Event()

    def release():
        if start.wait(2):
            time.sleep(.05)
            semaphore.release()

    worker = threading.Thread(target=release)
    worker.start()
    try:
        start.set()
        return acquire(1500, millis)
    finally:
        worker.join(2)


t("bindsig_blocking_method", blocking_method_releases_gil, True)


def empty_signature():
    items = JavaClass("java.util.ArrayList")()
    size = javabridge.bind_instance(items.ref, "size", "()I")
    clock = javabridge.bind_static("android.os.SystemClock", "elapsedRealtime", "()J")
    before = clock()
    items.add("ok")
    return (size(), err_type(lambda: size(None)), err_type(lambda: clock(1)),
            items.size(), size(), clock() >= before)


t("bindsig_empty_arguments", empty_signature, (1, "TypeError", "TypeError", 1, 1, True))


# 9) FastInvoke 缓存清空后，显式绑定仍可用（Entry 是 BoundCallable 自己持有的）
def survives_cache_clear():
    f = javabridge.bind_static("java.lang.Math", "max", "(II)I")
    a = f(3, 5)
    if not hasattr(javabridge, "diag_cache_reset"):
        return a == 5 and f(4, 6) == 6  # Release 构建没有诊断入口，清缓存这步跳过
    javabridge.diag_cache_reset()
    return a == 5 and f(4, 6) == 6


t("bindsig_survives_cache_clear", survives_cache_clear, True)


# 10) 释放对象后，实例绑定如实报 LookupError
def released_instance():
    sb = JavaClass("java.lang.StringBuilder")("x")
    f = javabridge.bind_instance(sb.ref, "append", "(C)Ljava/lang/StringBuilder;")
    f("A")
    javabridge.release_object(sb.ref)
    return err_type(lambda: f("B"))


t("bindsig_released_object", released_instance, "LookupError")

_stage("汇总")
failures = [r for r in results if not r["ok"]]
summary = {"total": len(results), "passed": len(results) - len(failures),
           "failed": len(failures), "results": results}
open(_out, "w", encoding="utf-8").write(json.dumps(summary, ensure_ascii=False, indent=1))
print("DONE total=%d passed=%d failed=%d" % (len(results), summary["passed"], len(failures)))
