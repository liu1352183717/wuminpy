# -*- coding: utf-8 -*-
"""桥接边界测试：类型、数组、集合、异常、对象生命周期。在 App 内嵌解释器运行。"""
import json, time, gc
import javabridge
from wumin import batch
from wumin.bridge import JavaClass, JavaObject
from wumin.proxy import JavaProxyMeta

R = []

# 由 verify.py 的 runner 经 exec globals 注入；单独 exec 本文件时退化为无操作。
_pulse = globals().get("pulse") or (lambda _m: None)
_stage = globals().get("stage") or (lambda _m: None)
_out = globals().get("RESULT_PATH") or "/sdcard/PYScripts/bridge_edge.json"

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

Int = JavaClass("java.lang.Integer"); Long = JavaClass("java.lang.Long")
Double = JavaClass("java.lang.Double"); Bool = JavaClass("java.lang.Boolean")
Str = JavaClass("java.lang.String"); Math = JavaClass("java.lang.Math")
A = JavaClass("java.util.ArrayList"); HM = JavaClass("java.util.HashMap")
Arr = JavaClass("java.util.Arrays")
ManyArgs = JavaClass("com.wumin.python.BridgeManyArgsFixture")

# ===== 基础类型参数/返回 =====
t("int_return", lambda: Int.toString(42), "42")
t("long_return", lambda: Long.toString(2**40), "1099511627776")
t("long_param", lambda: Long.toHexString(255), "ff")
t("long_big", lambda: Long.toString(Long.MAX_VALUE), str(Long.MAX_VALUE))
t("double_param", lambda: Math.floor(3.7), 3.0)
t("double_return", lambda: Math.sqrt(16), 4.0)
t("float_nan", lambda: Double.isNaN(Double("NaN").doubleValue()), True)
t("float_inf", lambda: Double.isInfinite(Double("Infinity").doubleValue()), True)
t("bool_param", lambda: Bool.toString(True), "true")
t("char_param", lambda: Str("A").charAt(0), "A")
t("byte_param", lambda: JavaClass("java.lang.Byte").toString(JavaClass("java.lang.Byte").valueOf("120")), "120")

# ===== 字符串 =====
t("unicode", lambda: Str.valueOf("中文😀"), "中文😀")
t("unicode_len_java", lambda: Str("中文😀").length(), 4)
t("empty_str", lambda: Str("").length(), 0)
def long_str():
    s = "x" * 100000
    return Str(s).length()
t("str_100k", long_str, 100000)

# ===== 数组/列表 =====
def string_array():
    sa = JavaClass("java.util.Arrays")
    lst = A(); lst.add("b"); lst.add("a")
    lst.sort(None)
    return [lst.get(0), lst.get(1)]
t("list_sort", string_array, ["a", "b"])

def list_to_array():
    lst = A(); lst.add(1); lst.add(2)
    arr = lst.toArray()
    if isinstance(arr, list):
        return len(arr)
    try:
        return arr.length
    except Exception:
        return len(arr)
t("list_to_array", list_to_array, 2)

def hashmap():
    m = HM(); m.put("k", "v"); m.put("n", 1)
    return [m.get("k"), m.get("n"), m.size()]
t("hashmap", hashmap, ["v", 1, 2])

def map_null():
    m = HM(); m.put("k", None)
    return [m.get("k") is None, m.containsKey("k")]
t("map_null_value", map_null, [True, True])

# ===== 对象/空值 =====
t("null_arg", lambda: JavaClass("java.util.Objects").isNull(None), True)
def _null_return():
    # 同上：避免 API 30 才有的 Objects.requireNonNullElse，换成所有版本都有的
    # System.getProperty，直接断言 Java null 映射成 Python None。
    return JavaClass("java.lang.System").getProperty("wumin.absent.key") is None
t("null_return", _null_return, True)
# ===== 异常 =====
t("arith_exception", lambda: Int.parseInt("abc"), expect_error=True)
t("npe", lambda: JavaClass("java.lang.String").valueOf(JavaClass("java.lang.Integer").parseInt("x")), expect_error=True)
t("array_oob", lambda: A().get(5), expect_error=True)
t("null_arg_primitive", lambda: Math.max(None, 1), expect_error=True)

# 异常消息为 null 时，C 侧不能把 nullptr 塞进 std::string，也不能留下 pending JNI exception
t("npe_null_message", lambda: JavaClass("java.util.Objects").requireNonNull(None), expect_error=True)

def java_exception_stress():
    for i in range(500):
        try:
            Int.parseInt("bad-%d" % i)
        except Exception:
            pass
    return Int.parseInt("123")
t("java_exception_stress_500", java_exception_stress, 123)

# ===== 字段 =====
t("static_final_field", lambda: Int.MAX_VALUE)
t("instance_field", lambda: (lambda p: (p.x, p.y))(JavaClass("android.graphics.Point")(3, 4)))
def field_set():
    p = JavaClass("android.graphics.Point")(0, 0)
    p.x = 77
    return p.x
t("field_set", field_set, 77)

# ===== 对象生命周期 =====
def release():
    import javabridge
    o = A(); ref = o.ref
    javabridge.release_object(ref)
    return "released"
t("release_object", release, "released")

def use_after_release():
    import javabridge
    o = A(); ref = o.ref
    javabridge.release_object(ref)
    return o.size()
t("use_after_release", use_after_release, expect_error=True)

# ===== 枚举 / Class =====
def enum_test():
    E = JavaClass("java.util.concurrent.TimeUnit")
    return [E.SECONDS.name(), E.SECONDS.toMillis(2)]
t("enum", enum_test, ["SECONDS", 2000])

def class_name():
    return Str("x").getClass().getName()
t("get_class_name", class_name, "java.lang.String")

# ===== 重载 =====
t("overload_int", lambda: Str.valueOf(1), "1")
t("overload_bool", lambda: Str.valueOf(True), "true")
t("overload_float", lambda: Str.valueOf(1.5), "1.5")
t("overload_object", lambda: str(Str.valueOf(JavaClass("java.lang.Object")())).startswith("java.lang.Object@"), True)

# ===== 批量调用（wumin.batch / javabridge.call_batch 整链） =====
t("batch_single", lambda: batch([(Math, "max", [1, 2])])[0], 2)
t("batch_overloads", lambda: batch([(Math, "max", [1, 2]), (Math, "max", [1.5, 2.5])]), [2, 2.5])
t("batch_eight", lambda: batch([(Math, "max", [i, i + 1]) for i in range(8)]), [i + 1 for i in range(8)])

# ===== C 层只读诊断（javabridge.diag_get / stats_* / GIL 开关） =====
def diag_shape():
    d = javabridge.diag_get()
    need = {"fast_invoke_cache", "method_cache", "object_registry",
            "object_registry_strong", "object_registry_weak", "callback_objects",
            "callback_types", "proxy_refs", "python_proxies", "python_java_to_py",
            "stats_on", "gil_release"}
    return need.issubset(set(d.keys())) and all(isinstance(d[k], int) for k in need)
t("diag_get_shape", diag_shape, True)

def diag_cache_stable():
    javabridge.call_static("java.lang.Math", "max", [1, 2])
    a = javabridge.diag_get()["fast_invoke_cache"]
    javabridge.call_static("java.lang.Math", "max", [3, 4])
    b = javabridge.diag_get()["fast_invoke_cache"]
    return a > 0 and b == a
t("diag_fast_invoke_cache_hit", diag_cache_stable, True)

def diag_stats_counters():
    javabridge.stats_reset()
    javabridge.call_static("java.lang.Math", "abs", [-5])
    s = javabridge.stats_get()
    return s["calls"] >= 1 and s["jni"] > 0 and s["jni_avg_ns"] > 0
t("diag_stats_counters", diag_stats_counters, True)

def diag_gil_toggle():
    old = javabridge.set_gil_release(False)
    try:
        return javabridge.diag_get()["gil_release"] is False
    finally:
        javabridge.set_gil_release(old)
t("diag_gil_toggle", diag_gil_toggle, True)

# ===== 可调用对象 =====
def thread_join():
    T = JavaClass("java.lang.Thread")
    th = T(); th.start(); th.join(100)
    return th.isAlive()
t("thread_join", thread_join, False)

def sleep():
    JavaClass("java.lang.Thread").sleep(20)
    return True
t("thread_sleep", sleep, True)

# ===== ObjectRegistry：WEAK 条目必须指向真正的 WeakGlobalRef，GC 后能回收 =====
def diag_weak_refs_collected():
    javabridge.diag_object_prime(300, True)
    a = javabridge.diag_get()["object_registry_weak"]
    b = a
    for _ in range(6):
        javabridge.call_static("java.lang.System", "gc", [])
        javabridge.call_static("java.lang.System", "runFinalization", [])
        JavaClass("java.lang.Thread").sleep(500)
        javabridge.diag_object_collect()
        b = javabridge.diag_get()["object_registry_weak"]
        if b < a:
            break
    return a >= 300 and b < a
t("diag_weak_refs_collected", diag_weak_refs_collected, True)

# ===== CLOCK-LRU：淘汰旧条目、条目数恒为 256、新签名仍可准入 =====
def diag_cache_bounded():
    javabridge.diag_cache_prime(1000)
    a = javabridge.diag_get()["fast_invoke_cache"]
    javabridge.diag_cache_prime(1000)
    b = javabridge.diag_get()["fast_invoke_cache"]
    return a == 256 and b == 256
t("diag_cache_bounded", diag_cache_bounded, True)

def diag_cache_lru_admit_new():
    javabridge.diag_cache_prime(1000)
    before = javabridge.diag_get()["fast_invoke_cache"]
    value = Math.max(3, 7)
    after = javabridge.diag_get()["fast_invoke_cache"]
    return before == 256 and after == 256 and value == 7
t("diag_cache_lru_admit_new", diag_cache_lru_admit_new, True)

# ===== 多参数局部引用帧：固定 32 容量不足以容纳 40 个对象参数 =====
t("many_args_primitives", lambda: ManyArgs.sum40(*range(40)), sum(range(40)))
t("many_args_objects", lambda: ManyArgs.concat40(*(["x"] * 40)), 40)

# ===== 长稳前提：反复创建代理/回调后，Java 弱键表与 C 侧缓存都有界 =====
def proxy_callback_soak():
    import wumin.proxy as proxymod
    javabridge.diag_callback_collect()
    Runnable = JavaClass("java.lang.Runnable")
    Thread = JavaClass("java.lang.Thread")
    for _ in range(300):
        class Cb(Runnable, metaclass=JavaProxyMeta):
            def run(self):
                return None
        obj = Cb()
        Thread(obj).run()
        ref = obj.__proxy__.ref
        pyref = obj._py_ref
        javabridge.release_object(ref)
        proxymod._remove_python_object(pyref)
        proxymod._remove_python_object(ref)
        del obj
    gc.collect()
    d = javabridge.diag_get()
    for _ in range(5):
        javabridge.call_static("java.lang.System", "gc", [])
        javabridge.call_static("java.lang.System", "runFinalization", [])
        JavaClass("java.lang.Thread").sleep(500)
        d = javabridge.diag_get()
        if d["proxy_refs"] < 50:
            break
    ok = (d["proxy_refs"] < 50 and d["callback_objects"] <= 512
          and d["callback_types"] <= 256)
    javabridge.diag_callback_collect()
    d2 = javabridge.diag_get()
    return (ok and d2["callback_objects"] == 0 and d2["callback_types"] == 0
            and d2["python_proxies"] == 0 and d2["python_java_to_py"] == 0)
t("proxy_callback_soak", proxy_callback_soak, True)

summary = {"total": len(R), "passed": sum(1 for r in R if r[1]),
           "failed": sum(1 for r in R if not r[1]), "results": R}
open(_out, "w", encoding="utf-8").write(json.dumps(summary, ensure_ascii=False))
print("EDGE total=%d pass=%d fail=%d" % (len(R), summary["passed"], summary["failed"]))
