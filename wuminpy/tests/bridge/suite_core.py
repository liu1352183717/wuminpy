import json, time, traceback

from wumin.bridge import JavaClass, JavaObject
import javabridge

results = []

# 由 verify.py 的 runner 经 exec globals 注入；单独 exec 本文件时退化为无操作。
_pulse = globals().get("pulse") or (lambda _m: None)
_stage = globals().get("stage") or (lambda _m: None)
_out = globals().get("RESULT_PATH") or "/sdcard/PYScripts/bridge_suite_py2java.json"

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

Math = JavaClass("java.lang.Math")
Str = JavaClass("java.lang.String")
Sys = JavaClass("java.lang.System")
Int = JavaClass("java.lang.Integer")
Objects = JavaClass("java.util.Objects")

t("static_method_int", lambda: Math.max(3, 7), 7)
t("static_method_float", lambda: Math.abs(-2.5), 2.5)
t("static_field", lambda: JavaClass("android.os.Build$VERSION").SDK_INT)
t("static_field_str", lambda: JavaClass("android.os.Build").MODEL)
t("nested_via_import", lambda: __import__("android.os", fromlist=["Build"]).Build.VERSION.SDK_INT)

def ctor_instance():
    A = JavaClass("java.util.ArrayList")
    a = A()
    return a.size()
t("ctor_instance_method", ctor_instance, 0)

def instance_mutate():
    A = JavaClass("java.util.ArrayList")
    a = A()
    a.add("x")
    a.add("y")
    return [a.size(), a.get(0), a.get(1)]
t("instance_mutate", instance_mutate, [2, "x", "y"])

def field_get():
    P = JavaClass("android.graphics.Point")
    p = P(11, 22)
    return [p.x, p.y]
t("instance_field_get", field_get, [11, 22])

def field_set():
    P = JavaClass("android.graphics.Point")
    p = P(0, 0)
    p.x = 55
    return p.x
t("instance_field_set", field_set, 55)

t("overload_int", lambda: Str.valueOf(42), "42")
t("overload_float", lambda: Str.valueOf(1.5), "1.5")
t("overload_bool", lambda: Str.valueOf(True), "true")

def exception_java():
    try:
        Int.parseInt("abc")
        return "no-exception"
    except Exception as e:
        return "raised:%s:%s" % (type(e).__name__, "abc" in str(e))
t("java_exception", exception_java)

t("null_arg", lambda: Objects.isNull(None), True)
def _null_result():
    # 用 System.getProperty 造 null 返回：API 26 就有，不依赖 API 30 才加的
    # Objects.requireNonNullElse（那会让老设备假失败，且测不出桥接行为）。
    return JavaClass("java.lang.System").getProperty("wumin.absent.key") is None
t("null_result", _null_result, True)

def char_array():
    arr = Str("abc").toCharArray()
    return len(arr) if not isinstance(arr, JavaObject) else arr.length
t("char_array", char_array, 3)

def bytes_big():
    B = JavaClass("java.io.ByteArrayOutputStream")
    b = B()
    data = bytes(1_000_000)
    b.write(data, 0, len(data))
    return b.size()
t("bytes_1mb", bytes_big, 1_000_000)

t("unicode_len_java", lambda: Str("中文😀").length(), 4)
t("unicode_len_py", lambda: len(Str("中文😀").toString()), 3)

def roundtrip():
    s = Str("hello桥")
    return Str.valueOf(s)
t("string_roundtrip", roundtrip, "hello桥")

def equals_test():
    a = Int(5)
    b = Int(5)
    return a.equals(b)
t("equals", equals_test, True)
t("to_string", lambda: Int(7).toString(), "7")
t("instanceof", lambda: javabridge.is_instance(Int(1), "java.lang.Object"), True)

def static_members():
    m = javabridge.get_static_members("java.lang.Math")
    return isinstance(m, dict) and len(m.get("methods", [])) > 10
t("static_members", static_members, True)

def context_test():
    import wumin.util.context as C
    ctx = C.get_current_context()
    return ctx is not None
t("android_context", context_test, True)

def toast_test():
    import wumin.util.context as C
    done = []
    C.run_on_ui_thread(lambda: done.append(1))
    time.sleep(0.2)
    return bool(done)
t("run_on_ui_thread", toast_test, True)

def proxy_test():
    from wumin.proxy import JavaProxyMeta
    state = {"called": 0}
    Runnable = JavaClass("java.lang.Runnable")
    class Task(Runnable, metaclass=JavaProxyMeta):
        def run(self):
            state["called"] += 1
    task = Task()
    Thread = JavaClass("java.lang.Thread")
    Thread(task).run()
    return state["called"]
t("python_proxy_runnable", proxy_test, 1)

def proxy_comparator():
    from wumin.proxy import JavaProxyMeta
    Comparator = JavaClass("java.util.Comparator")
    class Rev(Comparator, metaclass=JavaProxyMeta):
        def compare(self, a, b):
            return -1 if a < b else (1 if a > b else 0)
    A = JavaClass("java.util.ArrayList")
    arr = A()
    for v in ("b", "c", "a"):
        arr.add(v)
    Collections = JavaClass("java.util.Collections")
    Collections.sort(arr, Rev())
    return [arr.get(0), arr.get(1), arr.get(2)]
t("python_proxy_comparator", proxy_comparator, ["a", "b", "c"])

def release_test():
    o = Int(99)
    ref = getattr(o, "ref", None)
    if ref:
        javabridge.release_object(ref)
    return True
t("release_object", release_test, True)

def expect_error(fn):
    try:
        fn()
        return "no-error"
    except Exception as e:
        return "raised:" + type(e).__name__
t("err_missing_class", lambda: expect_error(lambda: JavaClass("no.such.ClassXyz")).startswith("raised"), True)
t("err_missing_method", lambda: expect_error(lambda: Math.notExists()).startswith("raised"), True)
t("err_bad_arg_type", lambda: expect_error(lambda: Math.max("a", 1)).startswith("raised"), True)

t("array_to_py", lambda: len(Str("abcd").toCharArray()), 4)
def byte_roundtrip():
    B = JavaClass("java.io.ByteArrayOutputStream")
    b = B()
    b.write(bytes([0, 1, 2, 255]), 0, 4)
    return b.size()
t("byte_write", byte_roundtrip, 4)
t("static_field_bool", lambda: JavaClass("java.lang.Boolean").TRUE, True)
t("string_format_unicode", lambda: Str.valueOf("a中文b"), "a中文b")
def obj_identity():
    a = Int(7)
    b = Int(7)
    return [a.equals(b), a is b]
t("object_identity", obj_identity, [True, False])
def collection_to_py():
    A = JavaClass("java.util.ArrayList")
    a = A()
    a.add(1); a.add(2)
    return a.size()
t("collection_size", collection_to_py, 2)

# 汇总必须放在最后：旧版把这段写在文件中部，后面 8 个用例的进度被静默丢弃。
_stage("汇总")
failures = [r for r in results if not r["ok"]]
summary = {"total": len(results), "passed": len(results) - len(failures),
           "failed": len(failures), "results": results}
open(_out, "w", encoding="utf-8").write(
    json.dumps(summary, ensure_ascii=False, indent=1))
print("DONE total=%d passed=%d failed=%d" % (len(results), summary["passed"], len(failures)))
