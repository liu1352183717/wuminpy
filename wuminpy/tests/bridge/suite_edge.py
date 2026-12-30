# -*- coding: utf-8 -*-
"""桥接边界测试：类型、数组、集合、异常、对象生命周期。在 App 内嵌解释器运行。"""
import json, time, gc, threading, weakref
from contextlib import contextmanager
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


def skip(name, reason):
    R.append([name, None, "SKIP: " + reason])
    _pulse("%s SKIP" % name)


DIAG_AVAILABLE = callable(getattr(javabridge, "diag_get", None))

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

def reject_primitive_narrowing_overflow():
    integer = JavaClass("java.lang.Integer")
    byte_class = JavaClass("java.lang.Byte")
    if byte_class.toString(1) != "1":
        return "valid byte value changed"
    for invoke in (lambda: integer.toString(2**40), lambda: byte_class.toString(128)):
        try:
            result = invoke()
        except AttributeError:
            continue
        return "wrapped to %r" % result
    return "ok"
t("reject_primitive_narrowing_overflow", reject_primitive_narrowing_overflow, "ok")

def reject_primitive_array_narrowing_overflow():
    byte_buffer = JavaClass("java.nio.ByteBuffer").allocate(1)
    try:
        byte_buffer.put([128])
        return "byte value wrapped"
    except OverflowError:
        pass
    if byte_buffer.position() != 0:
        return "byte buffer changed after rejected value"
    byte_buffer.put([127])
    if byte_buffer.get(0) != 127:
        return "valid byte boundary changed"

    short_buffer = JavaClass("java.nio.ByteBuffer").allocate(2).asShortBuffer()
    try:
        short_buffer.put([32768])
        return "short value wrapped"
    except OverflowError:
        pass
    if short_buffer.position() != 0:
        return "short buffer changed after rejected value"
    short_buffer.put([-32768])
    if short_buffer.get(0) != -32768:
        return "valid short boundary changed"

    int_buffer = JavaClass("java.nio.ByteBuffer").allocate(4).asIntBuffer()
    try:
        int_buffer.put([2**31])
        return "int value wrapped"
    except OverflowError:
        pass
    if int_buffer.position() != 0:
        return "int buffer changed after rejected value"
    int_buffer.put([-2**31])
    if int_buffer.get(0) != -2**31:
        return "valid int boundary changed"

    string_class = JavaClass("java.lang.String")
    if string_class.copyValueOf([65]) != "A":
        return "valid char value changed"
    for value in (-1, 65536):
        try:
            string_class.copyValueOf([value])
            return "char value %d wrapped" % value
        except OverflowError:
            pass
    return "ok"
t("reject_primitive_array_narrowing_overflow",
  reject_primitive_array_narrowing_overflow, "ok")

def reject_new_array_integer_overflow():
    arrays = JavaClass("java.util.Arrays")
    for component, value in (("byte", 128), ("byte", -129),
                             ("short", 32768), ("short", -32769),
                             ("int", 2**31), ("int", -(2**31) - 1),
                             ("long", 2**63), ("long", -(2**63) - 1)):
        try:
            javabridge.new_array(component, [value])
        except OverflowError:
            continue
        return "%s value %d wrapped" % (component, value)

    for component, value, expected in (("byte", 127, "[127]"),
                                       ("short", -32768, "[-32768]"),
                                       ("int", 2147483647, "[2147483647]"),
                                       ("long", -(2**63), "[-9223372036854775808]")):
        arr = javabridge.new_array(component, [value])
        if arrays.toString(arr) != expected:
            return "%s boundary changed" % component
    return "ok"
t("reject_new_array_integer_overflow", reject_new_array_integer_overflow, "ok")

def new_array_null_elements():
    arrays = JavaClass("java.util.Arrays")
    strings = javabridge.new_array("java.lang.String", ["a", None])
    if arrays.toString(strings) != "[a, null]":
        return "reference array did not preserve null"
    for component in ("byte", "char", "int", "long", "short", "boolean", "float", "double"):
        try:
            javabridge.new_array(component, [None])
        except TypeError:
            continue
        except Exception as exc:
            return "%s null raised %s" % (component, type(exc).__name__)
        return "%s array accepted null" % component
    return "ok"
t("new_array_null_elements", new_array_null_elements, "ok")

def typed_arrays():
    from wumin.jtypes import jfloat_array, jchar_array
    for name, values in (("boolean", [True, False]), ("byte", [-128, 127]),
                         ("short", [-32768, 32767]), ("int", [-2**31, 2**31-1]),
                         ("long", [-2**63, 2**63-1]), ("float", [1.25, -2]),
                         ("double", [3.5, 4]), ("char", ["中", "\ud800", "\x00"])):
        data = values * 257
        arr = javabridge.new_array(name, iter(data))
        if Arr.copyOf(arr, len(data)) != data:
            return name
        if Arr.copyOf(javabridge.new_array(name, []), 0) != []:
            return "empty " + name
    if Arr.copyOf(jfloat_array([1, 1.25]), 2) != [1.0, 1.25]:
        return "jfloat_array"
    if Arr.copyOf(jchar_array([-1, 65536]), 2) != ["\uffff", "\x00"]:
        return "explicit char mask"
    if Arr.copyOf(javabridge.new_array("int", [Int(2), 3]), 2) != [2, 3]:
        return "Java Integer unboxing"
    if Arr.copyOf(javabridge.new_array("java.lang.Double", [1, None, 2.25]), 3) != [1.0, None, 2.25]:
        return "boxed Double"
    return "ok"
t("typed_arrays", typed_arrays, "ok")

def implicit_array_overloads():
    # Reuse a bound callable and the same mutable list across type changes.
    render, copy = Arr.toString, Arr.copyOf
    values = []
    for _ in range(3):
        for data, text, padding in (
            ([True, False], "[true, false]", False),
            ([256, -128], "[256, -128]", 0),
            ([1, 2**40], "[1, 1099511627776]", 0),
            ([1, 2.25], "[1.0, 2.25]", 0.0),
            (["中", "A"], "[中, A]", "\x00"),
            (["long", None], "[long, null]", None),
            ([1, "x", None], "[1, x, null]", None),
        ):
            values[:] = data
            if render(values) != text or render(tuple(data)) != text:
                return repr(data)
            result = copy(values, len(values) + 1)
            if result[:-1] != data or result[-1] != padding or type(result[-1]) != type(padding):
                return repr(result)
            direct = javabridge.call_static("java.util.Arrays", "toString", [values])
            if direct != text:
                return direct
    return True
t("implicit_array_overloads", implicit_array_overloads, True)

def implicit_array_batch():
    return batch([(Arr, "toString", [data]) for data in
                  ([1, 4096], [True], [2.5], [None], [2**40], [False])])
t("implicit_array_batch", implicit_array_batch,
  ["[1, 4096]", "[true]", "[2.5]", "[null]", "[1099511627776]", "[false]"])

def implicit_array_multi_argument():
    for _ in range(3):
        for left, right in (([True], [1]), ([0], [None]), (["a"], ["ab"]),
                            ([1], [2**40]), ([False], [])):
            if Arr.equals(left, right) or Arr.equals(right, left):
                return "different lists compared equal"
        if not Arr.equals([1, 2], [1.0, 2.0]):
            return "failed numeric widening"
        for values in ([2**60 + 1, 0.5], [0.5, -(2**60 + 1)]):
            if Arr.copyOf(values, 2) != values:
                return "rounded long"
    return True
t("implicit_array_multi_argument", implicit_array_multi_argument, True)

def exact_long_array_widening():
    values = [0]
    search = Arr.binarySearch
    for number in (2**31 - 1, 2**31, 2**40, -2**40, 2**53, -(2**53), 2**31):
        values[0] = number
        key = float(number)
        if search(values, key) != 0 or search(values, key + 2) != -2:
            return "wrong search result for %d" % number
        if javabridge.call_static("java.util.Arrays", "binarySearch", [values, key]) != 0:
            return "wrong direct result"
        if not Arr.equals(values, [key]) or not Arr.equals([key], values):
            return "widening failed"
        values[0] = 2**53 + 1
        if Arr.equals(values, [float(values[0])]) or Arr.copyOf(values, 1) != values:
            return "lost integer precision"
    return batch([(Arr, "binarySearch", [[2**40], float(2**40)]),
                  (Arr, "equals", [[2**53 + 1], [float(2**53)]])])
t("exact_long_array_widening", exact_long_array_widening, [0, False])

def implicit_array_rejection():
    buf = JavaClass("java.nio.ByteBuffer").allocate(8)
    for value in (True, False, None, 1.5, "a"):
        try:
            buf.put([1, value])
        except (TypeError, AttributeError):
            continue
        return "invalid byte accepted"
    if buf.position() != 0:
        return "buffer changed"
    buf.put([1, 2])
    return buf.position() == 2
t("implicit_array_rejection", implicit_array_rejection, True)

def array_chunk_recovery():
    # 让越界出现在首块、中间块、最后一块，确认失败后还能正常写入和读回。
    for name, bits in (("byte", 8), ("short", 16), ("int", 32), ("long", 64)):
        limit = 1 << (bits - 1)
        values = [i % 127 for i in range(513)]
        for pos in (0, 255, 256, 511, 512):
            for bad in (-limit - 1, limit):
                broken = values.copy()
                broken[pos] = bad
                try:
                    javabridge.new_array(name, broken)
                except OverflowError:
                    pass
                else:
                    return "accepted overflow %s[%d]" % (name, pos)
                array = javabridge.new_array(name, values)
                if Arr.copyOf(array, len(values)) != values:
                    return "bad recovery %s[%d]" % (name, pos)
    return "ok"
t("array_chunk_recovery", array_chunk_recovery, "ok")

def boxed_array_bounds():
    for name, bits in (("Byte", 8), ("Short", 16), ("Integer", 32), ("Long", 64)):
        limit = 1 << (bits - 1)
        component = "java.lang." + name
        for value in (-limit-1, limit):
            try:
                javabridge.new_array(component, [None, value])
            except OverflowError:
                continue
            return "wrapped " + name
        data = [-limit, None, limit-1]
        if Arr.copyOf(javabridge.new_array(component, data), 3) != data:
            return name
    return "ok"
t("boxed_array_bounds", boxed_array_bounds, "ok")

def character_values():
    from wumin.jtypes import jchar
    for bad, error in (("😀", OverflowError), ("ab", TypeError), (65536, OverflowError)):
        try:
            javabridge.new_array("java.lang.Character", [bad])
        except error:
            continue
        return False
    data = ["中", "\x00", "\ud800", "\uffff"]
    chars = javabridge.new_array("java.lang.Character", data + [None, 65])
    return (Arr.copyOf(chars, 6) == data + [None, "A"]
            and all(jchar(c).value == c for c in data) and jchar(65).value == "A")
t("character_values", character_values, True)

def primitive_array_to_python():
    arrays = JavaClass("java.util.Arrays")
    source = javabridge.new_array("int", [7, 9])
    return arrays.copyOf(source, 2)
t("primitive_array_to_python", primitive_array_to_python, [7, 9])
t("char_array_to_python",
  lambda: Str("A中").toCharArray(), ["A", "中"])
t("empty_primitive_array_to_python",
  lambda: JavaClass("java.util.Arrays").copyOf(
      javabridge.new_array("int", []), 0), [])

t("double_param", lambda: Math.floor(3.7), 3.0)
t("double_return", lambda: Math.sqrt(16), 4.0)

def reject_boolean_numeric_unbox():
    float_bits = JavaClass("java.lang.Float").floatToIntBits
    for fn, valid, expected in ((Math.sqrt, 9, 3.0), (float_bits, 1.0, 1065353216)):
        for invalid in (True, False):
            try:
                fn(invalid)
            except AttributeError:
                pass
            else:
                return "boolean accepted as number"
            if fn(valid) != expected:
                return "failed after rejected boolean"
    return "ok"
t("reject_boolean_numeric_unbox", reject_boolean_numeric_unbox, "ok")
t("float_nan", lambda: Double.isNaN(Double("NaN").doubleValue()), True)
t("float_inf", lambda: Double.isInfinite(Double("Infinity").doubleValue()), True)
t("bool_param", lambda: Bool.toString(True), "true")
t("char_param", lambda: Str("A").charAt(0), "A")

def char_overload_cache_value_sensitive():
    character = JavaClass("java.lang.Character")
    if character.toString("A") != "A":
        return "valid single char changed"
    for value in ("AB", "😀"):
        try:
            character.toString(value)
        except AttributeError:
            continue
        return "accepted non-char string %r" % value
    return "ok"
t("char_overload_cache_value_sensitive", char_overload_cache_value_sensitive, "ok")
t("byte_param", lambda: JavaClass("java.lang.Byte").toString(JavaClass("java.lang.Byte").valueOf("120")), "120")

# ===== 字符串 =====
t("unicode", lambda: Str.valueOf("中文😀"), "中文😀")
t("unicode_len_java", lambda: Str("中文😀").length(), 4)
t("empty_str", lambda: Str("").length(), 0)
def long_str():
    s = "x" * 100000
    return Str(s).length()
t("str_100k", long_str, 100000)

def string_utf16_roundtrip():
    """Java String -> Python 必须按 UTF-16 码元解码。

    旧实现走 GetStringUTFChars（JNI 的 modified UTF-8 / CESU-8）：
    BMP 外字符被编成两个 3 字节代理对，PyUnicode_FromString 解码失败；
    含 U+0000 的字符串会被 C 字符串截断。下面几种输入各自覆盖一条。
    """
    SB = JavaClass("java.lang.StringBuilder")
    cases = ["hello", "a\U0001F600b", "\U00020000\U00020001", "a\x00b",
             "Orange\ud800", "a\U0001f600\x00\ud800", "\udc00\U00020000"]
    bad = []
    for s in cases:
        sb = SB()
        sb.append(s)
        if str(sb) != s:
            bad.append(repr(s))
    # Java String 允许未配对代理项，Python 侧用 surrogatepass 原样保留
    sb = SB()
    sb.append("x")
    sb.append("\ud83d")
    if str(sb) != "x" + "\ud83d":
        bad.append("lone-surrogate")
    if bad:
        raise AssertionError("mismatch: " + ", ".join(bad))
    return True
t("string_utf16_roundtrip", string_utf16_roundtrip, True)

# ===== 数组/列表 =====
def string_array():
    sa = JavaClass("java.util.Arrays")
    lst = A(); lst.add("b"); lst.add("a")
    lst.sort(None)
    return [lst.get(0), lst.get(1)]
t("list_sort", string_array, ["a", "b"])

def tuple_to_java_list():
    outer = A()
    outer.add((1, 2))
    return outer.get(0)
t("tuple_to_java_list", tuple_to_java_list, [1, 2])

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

def map_unhashable_key_error():
    mapping = HM()
    mapping.put([], "value")
    try:
        JavaClass("java.util.Collections").unmodifiableMap(mapping)
    except TypeError as exc:
        return "unhashable" in str(exc)
    return "expected TypeError for list key"
t("map_unhashable_key_error", map_unhashable_key_error, True)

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

def reject_unconvertible_object_arg():
    values = A()
    try:
        values.add(object())
    except TypeError:
        return values.size()
    return -1
t("reject_unconvertible_arg_without_mutation", reject_unconvertible_object_arg, 0)

def nested_conversion_errors():
    target = A()
    cycle = []
    cycle.append({"back": cycle})
    for bad, error in ((cycle, RecursionError), ({"key": object()}, TypeError),
                       ({object(): 1}, TypeError), ({object()}, TypeError)):
        try:
            target.add(bad)
        except error:
            continue
        return "invalid argument accepted"
    if target.size() != 0:
        return "mutation on failure"
    shared = [17]
    target.add([shared, shared])
    if target.get(0) != [[17], [17]]:
        return "shared value rejected"
    target.add(target)
    try:
        target.get(1)
    except RecursionError:
        return "ok" if target.size() == 2 else "recovery failed"
    finally:
        target.clear()
    return "Java cycle accepted"
t("nested_conversion_errors", nested_conversion_errors, "ok")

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

def field_bounds():
    p = JavaClass("android.graphics.Point")(11, 12)
    for v in (2**32 + 1, -2**31 - 1):
        try:
            p.y = v
        except OverflowError:
            if p.y != 12:
                return "modified on overflow"
        else:
            return "integer truncated"
    p.y = -2**31
    return p.y
t("field_bounds", field_bounds, -2**31)

def returned_object_fields():
    m = JavaClass("android.os.Message").obtain()
    m.obj = "value"
    if m.obj != "value" or "obj" in m.__dict__:
        return "shadowed field"
    m.obj = None
    if m.obj is not None:
        return "null rejected"
    m.custom_note = "local"
    return m.custom_note
t("returned_object_fields", returned_object_fields, "local")

def reference_field_rejection():
    info = JavaClass("android.content.pm.ApplicationInfo")()
    info.className = "original"
    if info.className != "original":
        return False
    try:
        info.className = 123
    except Exception as exc:
        return type(exc).__name__ == "JavaError" and info.className == "original"
    return False
t("reference_field_rejection", reference_field_rejection, True)

# ===== 对象生命周期 =====
def release():
    import javabridge
    o = A(); ref = o.ref
    javabridge.release_object(ref)
    return "released"
t("release_object", release, "released")
t("is_instance_nonconvertible",
  lambda: javabridge.is_instance(object(), "java.lang.String"), False)

def use_after_release():
    import javabridge
    o = A(); ref = o.ref
    javabridge.release_object(ref)
    return o.size()
t("use_after_release", use_after_release, expect_error=True)

def bound_call_after_release():
    obj = A()
    size = obj.size
    for _ in range(5):
        if size() != 0:
            return "bad warmup"
    javabridge.release_object(obj.ref)
    try:
        size()
    except LookupError:
        return "ok"
    return "released receiver reused"
t("bound_call_after_release", bound_call_after_release, "ok")

def wrapped_reference_lifetime():
    class Wrapper:
        def __init__(self):
            self.ref = self

    wrapper = Wrapper()
    try:
        javabridge.bind_instance(wrapper, "size")
    except LookupError:
        pass
    else:
        return "cyclic reference accepted"

    class FailingWrapper:
        @property
        def ref(self):
            raise RuntimeError("ref getter failed")

    try:
        javabridge.bind_instance(FailingWrapper(), "size")
    except RuntimeError as exc:
        if str(exc) != "ref getter failed":
            return str(exc)
    else:
        return "getter exception lost"

    class FreshWrapper:
        @property
        def ref(self):
            return javabridge.new_instance("java.util.ArrayList", [])

    size = javabridge.bind_instance(FreshWrapper(), "size")
    return [size() for _ in range(5)]
t("wrapped_reference_lifetime", wrapped_reference_lifetime, [0] * 5)

def concurrent_receiver_release():
    semaphore = JavaClass("java.util.concurrent.Semaphore")(1)
    alias = JavaClass("java.util.concurrent.atomic.AtomicReference")(semaphore).get()
    acquire = semaphore.acquire
    acquire()
    available = semaphore.availablePermits
    available()
    completed = []
    failures = []

    def wait_for_permit(call):
        try:
            call()
            completed.append(True)
        except BaseException as exc:
            failures.append(repr(exc))

    workers = [threading.Thread(target=wait_for_permit, args=(call,), daemon=True)
               for call in (acquire, lambda: javabridge.call_instance(semaphore.ref, "acquire", []))]
    for worker in workers:
        worker.start()
    try:
        deadline = time.monotonic() + 3
        while alias.getQueueLength() < 2 and time.monotonic() < deadline:
            time.sleep(0.01)
        if alias.getQueueLength() != 2:
            return "workers failed to enter Java: %r" % failures
        javabridge.release_object(semaphore.ref)
        javabridge.release_object(semaphore.ref)
        if semaphore.ref.handle != 0:
            return "holder still live"
        for call in (available, lambda: javabridge.call_instance(semaphore.ref, "availablePermits", [])):
            try:
                call()
            except LookupError:
                continue
            return "released receiver accepted another call"
    finally:
        alias.release(2)
        for worker in workers:
            worker.join(3)
    return len(completed) == 2 and not failures and alias.availablePermits() == 0
t("concurrent_receiver_release", concurrent_receiver_release, True)

def reentrant_receiver_release():
    runnable = JavaClass("java.lang.Runnable")
    releases = []

    class ReleaseCallback(runnable, metaclass=JavaProxyMeta):
        def run(self):
            if releases:
                javabridge.release_object(receiver.ref)
                try:
                    receiver.getId()
                except LookupError:
                    releases.append("released")
            else:
                releases.append("warm")

    callback = ReleaseCallback()
    receiver = JavaClass("java.lang.Thread")(callback)
    run = receiver.run
    try:
        run()
        run()
        try:
            run()
        except LookupError:
            return releases
        return "released receiver ran again"
    finally:
        proxy_ref = callback.__proxy__.ref
        javabridge.release_object(proxy_ref)
t("reentrant_receiver_release", reentrant_receiver_release, ["warm", "released"])

def released_argument_rejected():
    target = A()
    released = JavaClass("java.lang.Object")()
    javabridge.release_object(released.ref)
    objects = JavaClass("java.util.Objects")
    for call in (
            lambda: target.add(released),
            lambda: javabridge.call_instance(target.ref, "add", [released.ref]),
            lambda: objects.isNull(released),
            lambda: target.add([released]),
            lambda: target.add({"key": released}),
            lambda: javabridge.new_array("java.lang.Object", [released.ref])):
        try:
            call()
        except LookupError:
            continue
        return "released argument accepted"
    if target.size() != 0 or javabridge.is_instance(released, "java.lang.Object"):
        return "unexpected side effect or type"
    result = batch([(target, "add", [released]), (target, "add", [None])])
    return (javabridge.is_instance(result[0], "java.lang.Throwable") and
            result[1] is True and target.size() == 1 and target.get(0) is None)

def literal_reference_text():
    values = ["warmup", "OBJREF:NULL", "OBJREF:abc", "OBJREF:java.lang.Object@missing",
              "OBJREF:NULL\x00suffix", "OBJREF:中文", "PYREF:123", "after"]
    target = A()
    for value in values:
        target.add(value)
    if list(target.toArray()) != values:
        return "literal string converted"
    if batch([(target, "get", [i]) for i in range(len(values))]) != values:
        return "batch converted a literal string"
    raw = javabridge.new_array("java.lang.String", values)
    if Arr.asList(raw) != values:
        return "array converted a literal string"
    target.add(None)
    if target.get(len(values)) is not None:
        return "null did not round trip"
    try:
        JavaObject(values[1])
    except TypeError:
        return True
    return "string accepted as native holder"

t("released_argument_rejected", released_argument_rejected, True)
t("literal_reference_text", literal_reference_text, True)

class HandleTask(JavaClass("java.lang.Runnable"), metaclass=JavaProxyMeta):
    def run(self):
        pass

@contextmanager
def temporary_proxy_handle():
    obj = HandleTask()
    handle = obj.__proxy__.ref
    try:
        yield handle
    finally:
        javabridge.release_object(handle)

def proxy_handle_lifetime():
    seen = set()
    previous = None
    for index in range(256):
        with temporary_proxy_handle() as handle:
            if handle in seen:
                return "reused handle at %d" % index
            seen.add(handle)
            if previous is not None:
                try:
                    javabridge.call_instance(previous, "hashCode", [])
                except LookupError:
                    pass
                else:
                    return "stale handle resolved"
                javabridge.release_object(previous)
            javabridge.call_instance(handle, "hashCode", [])
            previous = handle
    return len(seen)

def proxy_handle_exact_match():
    with temporary_proxy_handle() as handle:
        # 显示文本和拼接出来的字符串均不能冒充原生句柄。
        if type(handle) is not type(A().ref) or not handle.handle:
            return "proxy did not use the native holder"
        for invalid in (repr(handle), repr(handle) + "\x00suffix"):
            try:
                javabridge.call_instance(invalid, "hashCode", [])
            except LookupError:
                pass
            else:
                return "display text accepted as a handle"
            javabridge.release_object(invalid)
        javabridge.call_instance(handle, "hashCode", [])
        return True

t("proxy_handle_lifetime", proxy_handle_lifetime, 256)
t("proxy_handle_exact_match", proxy_handle_exact_match, True)

def proxy_single_release():
    import wumin.proxy as proxies
    task = HandleTask()
    handle = task.__proxy__.ref
    if task._java_super.ref is not handle or proxies.get_py_obj_by_java_ref(handle) is not task:
        return "different holder or wrong owner"
    ident = task._py_ref
    if type(ident) is not int or not 0 < ident < 2**63:
        return "not a positive jlong ID"
    if proxies.get_python_object(ident) is not task:
        return "wrong callback owner"
    held = A()
    held.add(task)
    if held.get(0) is not task:
        return "proxy identity lost on Java round trip"
    try:
        javabridge.create_subclass("java.lang.Object", ["java.lang.Runnable"], ident, [], ["run"])
    except LookupError:
        pass
    else:
        return "duplicate ID accepted"
    run = task.__proxy__.run
    run()
    javabridge.release_object(handle)
    if held.get(0) is not None:
        return "released proxy resolved from Java"
    try:
        javabridge.create_subclass("java.lang.Object", ["java.lang.Runnable"], ident, [], ["run"])
    except LookupError:
        pass
    else:
        return "expired ID accepted"
    new = HandleTask()
    try:
        if new._py_ref == ident:
            return "ID reused after release"
    finally:
        javabridge.release_object(new.__proxy__.ref)
    javabridge.release_object(handle)
    if (handle.handle or proxies.get_py_obj_by_java_ref(handle) is not None
            or proxies.get_python_object(task._py_ref) is not None):
        return "proxy still registered"
    for invoke in (run, lambda: javabridge.call_super(handle, "hashCode", [])):
        try:
            invoke()
        except LookupError:
            continue
        return "stale method still callable"
    return True
t("proxy_single_release", proxy_single_release, True)

def proxy_init_rollback():
    import wumin.proxy as proxies
    saved = []
    class Bad(JavaClass("java.lang.Runnable"), metaclass=JavaProxyMeta):
        def __init__(self):
            saved.append((self._py_ref, self.__proxy__.ref))
            raise failure
    for failure in (ValueError("test"), KeyboardInterrupt()):
        try:
            Bad()
        except BaseException as exc:
            if exc is not failure:
                raise
        else:
            return "exception lost"
        key, ref = saved[-1]
        if (ref.handle or proxies.get_python_object(key) is not None
                or proxies.get_py_obj_by_java_ref(ref) is not None):
            return "initialization leaked a proxy"
    return True
t("proxy_init_rollback", proxy_init_rollback, True)

def proxy_return_types():
    # 相同的 Python 小整数按 Java 的返回签名转换，不能总是装箱为 Integer。
    class LongValue(JavaClass("java.util.function.LongSupplier"), metaclass=JavaProxyMeta):
        def getAsLong(self):
            return 42
    class DoubleValue(JavaClass("java.util.function.DoubleSupplier"), metaclass=JavaProxyMeta):
        def getAsDouble(self):
            return 42
    class Interpolator(JavaClass("android.animation.TimeInterpolator"), metaclass=JavaProxyMeta):
        def getInterpolation(self, x):
            return x / 2
    class Text(JavaClass("java.lang.CharSequence"), metaclass=JavaProxyMeta):
        def charAt(self, i):
            return "桥"
    held = []
    try:
        for kind in (LongValue, DoubleValue, Interpolator, Text):
            held.append(kind().__proxy__)
        number = held[1].getAsDouble()
        return (held[0].getAsLong() == 42 and type(number) is float and number == 42.0
                and held[2].getInterpolation(0.5) == 0.25 and held[3].charAt(0) == "桥")
    finally:
        for obj in held:
            javabridge.release_object(obj.ref)

t("proxy_return_types", proxy_return_types, True)


def proxy_release_during_callback():
    import wumin.proxy as proxies
    entered, resume = threading.Event(), threading.Event()
    calls = []
    class Task(JavaClass("java.util.function.LongSupplier"), metaclass=JavaProxyMeta):
        def getAsLong(self):
            calls.append(1)
            if len(calls) == 2:
                entered.set()
                if not resume.wait(4):
                    return -1
            return 42
    task = Task()
    ref = task.__proxy__.ref
    invoke = task.__proxy__.getAsLong
    acc = JavaClass("java.util.OptionalLong").empty()
    stream = JavaClass("java.util.stream.LongStream").generate(task).limit(1)
    # Java 持有对象，Python 注册表注销后仍可触发迟到的回调。
    Thread = JavaClass("java.lang.Thread")
    class Late(JavaClass("java.lang.Runnable"), metaclass=JavaProxyMeta):
        def run(self):
            calls.append(2)
    late = Late()
    held = Thread(late)
    held.run()
    javabridge.release_object(late.__proxy__.ref)
    held.run()
    if calls != [2]:
        return "callback survived release"
    calls.clear()
    if acc.orElseGet(task) != 42:
        return "initial callback failed"
    failures = []
    def release():
        try:
            if not entered.wait(4):
                failures.append("not entered")
            else:
                javabridge.release_object(ref)
        except BaseException as exc:
            failures.append(str(exc))
        finally:
            resume.set()
    worker = threading.Thread(target=release)
    worker.start()
    try:
        result = invoke()
    finally:
        worker.join(5)
    return (not failures and not worker.is_alive() and result == 42 and not ref.handle
            and proxies.get_python_object(task._py_ref) is None
            and stream.sum() == 0 and calls == [1, 1])
t("proxy_release_during_callback", proxy_release_during_callback, True)

def proxy_scope_clear():
    import wumin.proxy as proxies
    runner = JavaClass("com.wumin.python.PythonRunner")
    first = HandleTask()
    previous = proxies._get_current_script_id()
    scope = "edge-proxy-%d" % time.monotonic_ns()
    try:
        proxies._set_current_script_id(scope)
        second = HandleTask()
        method = second.__proxy__.run
        method()
    finally:
        proxies._set_current_script_id(previous)
        runner.clearScriptObjects(scope)
    try:
        method()
    except LookupError:
        first.__proxy__.run()
        return (second._java_super.ref.handle == 0 and first._java_super.ref.handle != 0
                and scope not in proxies._script_proxies and scope not in proxies._script_java_to_py)
    finally:
        javabridge.release_object(first.__proxy__.ref)
    return False
t("proxy_scope_clear", proxy_scope_clear, True)


def string_signature_switch():
    value_of = Str.valueOf
    for text in ("a", "中", "\x00", "abc", "😀", "\ud800", "x"*5000, "", "a"):
        if value_of(text) != text:
            return False
    return True
t("string_signature_switch", string_signature_switch, True)

# ===== 枚举 / Class =====
def enum_test():
    E = JavaClass("java.util.concurrent.TimeUnit")
    return [E.SECONDS.name(), E.SECONDS.toMillis(2)]
t("enum", enum_test, ["SECONDS", 2000])

def class_name():
    return Str("x").getClass().getName()
t("get_class_name", class_name, "java.lang.String")

def introspect_string_arrays():
    members = javabridge.get_instance_members("java.lang.String")
    return (isinstance(members.get("fields"), list) and
            isinstance(members.get("methods"), list) and
            "length" in members["methods"])
t("introspect_string_arrays", introspect_string_arrays, True)

# ===== 重载 =====
t("overload_int", lambda: Str.valueOf(1), "1")
t("overload_bool", lambda: Str.valueOf(True), "true")
t("overload_float", lambda: Str.valueOf(1.5), "1.5")
t("overload_object", lambda: str(Str.valueOf(JavaClass("java.lang.Object")())).startswith("java.lang.Object@"), True)

def varargs_reference_arrays():
    arrays = JavaClass("java.util.Arrays")
    names = javabridge.new_array("java.lang.String", ["red", "blue"])
    empty = javabridge.new_array("java.lang.String", [])
    ints = javabridge.new_array("int", [1, 2])
    for attempt in range(3):
        if arrays.asList(names) != ["red", "blue"] or arrays.asList(empty) != []:
            return "extra array dimension"
        if arrays.asList(ints) != [[1, 2]] or arrays.asList("x", names) != ["x", ["red", "blue"]]:
            return "nested array expanded"
        if arrays.asList(None) != [None] or arrays.asList() != []:
            return "null or missing tail"
        if Str.join("/", names) != "red/blue" or Str.join("/", "a", "b") != "a/b":
            return "wrong CharSequence arguments"
        if Str.format("%s/%s", names) != "red/blue":
            return "wrong Object arguments"
    return True

def varargs_primitive_arrays():
    integers = JavaClass("java.util.stream.IntStream")
    longs = JavaClass("java.util.stream.LongStream")
    doubles = JavaClass("java.util.stream.DoubleStream")
    explicit = javabridge.new_array("int", [2, 3, 5])
    for attempt in range(3):
        if integers.of().count() != 0 or integers.of(7).sum() != 7:
            return "empty or single"
        if integers.of(explicit).sum() != 10 or integers.of(2, 3, 5).sum() != 10:
            return "int array"
        if longs.of(1, 2**40, -3).sum() != 2**40 - 2:
            return "long widening"
        if doubles.of(2, 0.25, -1).sum() != 1.25:
            return "double widening"
        for invalid in (None, 2**31, -2**31 - 1, 1.5, True):
            try:
                integers.of(1, invalid)
            except (AttributeError, TypeError, OverflowError):
                continue
            return "invalid int accepted: %r" % invalid
    return integers.of(1, 2).sum() == 3

def varargs_constructor_instance():
    builder = JavaClass("java.lang.ProcessBuilder")
    names = javabridge.new_array("java.lang.String", ["first", "second"])
    command = builder(names)
    if command.command() != ["first", "second"]:
        return "constructor array"
    command.command("a", "b", "c")
    if command.command() != ["a", "b", "c"]:
        return "expanded command"
    command.command(names)
    if command.command() != ["first", "second"]:
        return "explicit command"
    return builder("one", "two").command() == ["one", "two"]

def varargs_batch():
    names = javabridge.new_array("java.lang.String", ["first", "second"])
    return batch([(Str, "join", ["/", names]), (Str, "join", ["-", "a", "b"]),
                  (Str, "format", ["%s:%s", names])])

t("varargs_reference_arrays", varargs_reference_arrays, True)
t("varargs_primitive_arrays", varargs_primitive_arrays, True)
t("varargs_constructor_instance", varargs_constructor_instance, True)
t("varargs_batch", varargs_batch, ["first/second", "a-b", "first:second"])

def varargs_cache_switch():
    join = Str.join
    names = javabridge.new_array("java.lang.String", ["a", "b"])
    process = JavaClass("java.lang.ProcessBuilder")
    ints = JavaClass("java.util.stream.IntStream")
    for _ in range(4):
        for length in (0, 1, 2, 8, 9, 257):
            values = [str(i) for i in range(length)]
            if join("-", *values) != "-".join(values):
                return "wrong number of strings"
            if ints.of(*range(length)).sum() != sum(range(length)):
                return "wrong primitive tail"
        if join("-", names) != "a-b" or join("-", "x", "y") != "x-y":
            return "explicit and expanded tails collided"
        if Arr.asList(None) != [None] or Arr.asList([1, 2]) != [[1, 2]]:
            return "tail flattened"
        command = process("first", "second")
        command.command("a", "b", "c")
        if command.command() != ["a", "b", "c"] or process(names).command() != ["a", "b"]:
            return "constructor or instance cache collision"
    return True
t("varargs_cache_switch", varargs_cache_switch, True)

# ===== 批量调用（wumin.batch / javabridge.call_batch 整链） =====
t("batch_single", lambda: batch([(Math, "max", [1, 2])])[0], 2)
t("batch_overloads", lambda: batch([(Math, "max", [1, 2]), (Math, "max", [1.5, 2.5])]), [2, 2.5])
t("batch_eight", lambda: batch([(Math, "max", [i, i + 1]) for i in range(8)]), [i + 1 for i in range(8)])

def batch_mixed_sites():
    left, right = A(), A()
    calls = [(left, "add", "left"), (right, "add", "right"),
             (Math, "max", (1, 2)), (Math, "min", (1, 2)),
             (Math, "max", (1.5, 2.5)), (Math, "max", (1, 2**40)),
             (left, "get", 0), (right.ref, "get", 0),
             (Math, "max", (3, 4)), (left, "size", None)]
    return batch(iter(calls * 2))
t("batch_mixed_sites", batch_mixed_sites,
  [True, True, 2, 1, 2.5, 2**40, "left", "right", 4, 1,
   True, True, 2, 1, 2.5, 2**40, "left", "right", 4, 2])

def batch_reentrant_release():
    target = A()
    current = [-4]
    seen = []
    class Change(JavaClass("java.lang.Runnable"), metaclass=JavaProxyMeta):
        def run(self):
            seen.extend(batch([(Math, "abs", -7)] * 2))
            current[0] = -1.5
            javabridge.release_object(target.ref)
    change = Change()
    thread = JavaClass("java.lang.Thread")(change)
    read = (False, target.ref, "size", ())
    absolute = (True, "java.lang.Math", "abs", current)
    results = javabridge.call_batch([read, read, absolute, absolute,
                                     (False, thread.ref, "run", ()), read, absolute])
    return (seen == [7, 7] and results[:5] == [0, 0, 4, 4, None]
            and javabridge.is_instance(results[5], "java.lang.Throwable")
            and results[6] == 1.5)
t("batch_reentrant_release", batch_reentrant_release, True)

def batch_snapshot_arguments():
    args = [0]
    def rows():
        for i in range(10):
            args[0] = -i
            yield Math, "abs", args
    return batch(rows())
t("batch_snapshot_arguments", batch_snapshot_arguments, list(range(10)))

def batch_live_class_name():
    # Reusing a Java class must not freeze its name while consuming a generator.
    original = Math.__java_name__
    def rows():
        yield Math, "max", [2, 3]
        type.__setattr__(Math, "__java_name__", "java.lang.Integer")
        yield Math, "parseInt", ["42"]
        type.__setattr__(Math, "__java_name__", original)
        yield Math, "abs", [-4]
    try:
        return batch(rows())
    finally:
        type.__setattr__(Math, "__java_name__", original)
t("batch_live_class_name", batch_live_class_name, [3, 42, 4])

def batch_live_descriptor():
    original = Math.__java_name__
    reads = []
    class Name:
        def __get__(self, obj, owner):
            reads.append(owner)
            return "java.lang.Integer"
    def rows():
        yield Math, "abs", -3
        type.__setattr__(Math, "__java_name__", Name())
        yield Math, "parseInt", "42"
    try:
        return batch(rows()) == [3, 42] and reads == [Math]
    finally:
        type.__setattr__(Math, "__java_name__", original)
t("batch_live_descriptor", batch_live_descriptor, True)

def batch_custom_meta():
    names = iter(["java.lang.Math", "java.lang.Integer"])
    class Meta(type):
        @property
        def __java_name__(cls):
            return next(names)
    class Dynamic(metaclass=Meta):
        __java_name__ = "ignored"
    return batch([(Dynamic, "abs", -3), (Dynamic, "parseInt", "42")])
t("batch_custom_meta", batch_custom_meta, [3, 42])

def batch_deleted_class_name():
    original = Math.__java_name__
    target = A()
    def rows():
        yield target, "add", "unexpected"
        yield Math, "abs", -1
        type.__delattr__(Math, "__java_name__")
        yield Math, "abs", -2
    try:
        batch(rows())
    except TypeError as exc:
        return target.size() == 0 and "第 2 项" in str(exc)
    finally:
        type.__setattr__(Math, "__java_name__", original)
    return False
t("batch_deleted_class_name", batch_deleted_class_name, True)

def batch_throw_once():
    # A failing Java call has already modified the target. Never retry it.
    calls = []
    class Task(JavaClass("java.lang.Runnable"), metaclass=JavaProxyMeta):
        def run(self):
            calls.append(len(calls))
            if len(calls) == 3:
                raise ValueError("third call")
    task = Task()
    thread = JavaClass("java.lang.Thread")(task)
    results = batch([(thread, "run", ())] * 4)
    return (len(calls) == 4 and results[:2] == [None, None] and results[3] is None
            and javabridge.is_instance(results[2], "java.lang.Throwable"))
t("batch_throw_once", batch_throw_once, True)

def batch_cache_reset():
    class Reset(JavaClass("java.lang.Runnable"), metaclass=JavaProxyMeta):
        def run(self):
            javabridge.clear_class_cache()
    reset = Reset()
    thread = JavaClass("java.lang.Thread")(reset)
    target = A()
    ops = [(Math, "abs", -3), (target, "add", 1)] * 3
    return batch(ops + [(thread, "run", ())] + ops + [(target, "size", ())])
t("batch_cache_reset", batch_cache_reset, [3, True] * 3 + [None] + [3, True] * 3 + [6])

def bound_ctor_after_clear():
    # Only the generic _convert_args fallback probes an int's proxy dictionary.
    # Check that the same bound constructor recovers without switching overloads.
    probes = []
    class Capacity(int):
        def __getattribute__(self, name):
            if name == "__dict__":
                probes.append(name)
            return super().__getattribute__(name)
    ctor = javabridge.bind_ctor("java.util.ArrayList")
    capacity = Capacity(3)
    def call():
        ref = ctor(capacity)
        try:
            assert javabridge.call_instance(ref, "size", ()) == 0
        finally:
            javabridge.release_object(ref)
    call()
    call()
    for _ in range(3):
        javabridge.clear_class_cache()
        call()
        probes.clear()
        for _ in range(4):
            call()
        if probes:
            return "still falling back after clear: %d lookups" % len(probes)
    return True
t("bound_ctor_after_clear", bound_ctor_after_clear, True)

def batch_cache_rotation():
    targets = [A() for _ in range(13)]
    calls = [(v, "add", i) for i, v in enumerate(targets)]
    calls.extend((v, "get", 0) for v in targets)
    calls.extend([(Arr, "asList", [[1, 2]]), (ManyArgs, "sum40", tuple(range(40)))])
    return batch(calls * 4)
t("batch_cache_rotation", batch_cache_rotation,
  ([True] * 13 + list(range(13)) + [[[1, 2]], sum(range(40))]) * 4)

def batch_dynamic_receiver():
    left, right = A(), A()
    left.add("left")
    right.add("right")
    reads = []
    class Dynamic(JavaObject):
        @property
        def ref(self):
            reads.append(len(reads))
            return left.ref if len(reads) % 2 else right.ref
    target = Dynamic.__new__(Dynamic)
    results = batch([(target, "get", 0)] * 4)
    return results, len(reads)
t("batch_dynamic_receiver", batch_dynamic_receiver, (["left", "right"] * 2, 4))

def batch_wrapped_arguments():
    class Task(JavaClass("java.lang.Runnable"), metaclass=JavaProxyMeta):
        def run(self):
            pass
    task = Task()
    target = A()
    obj = JavaClass("java.lang.StringBuilder")("sample")
    values = batch([(target, "add", task), (target, "add", obj),
                    (target, "get", 1), (target, "toArray", None)])
    return (values[:2] == [True, True] and isinstance(values[2], JavaObject)
            and javabridge.is_same_object(values[2], obj)
            and javabridge.is_same_object(values[3][0], task.__proxy__)
            and javabridge.is_same_object(values[3][1], obj))
t("batch_wrapped_arguments", batch_wrapped_arguments, True)

def scalar_returns_with_proxies():
    from wumin.jtypes import jboolean, jbyte, jshort, jint, jlong, jfloat, jdouble, jchar
    class ListProxy(A, metaclass=JavaProxyMeta):
        pass
    class MapProxy(HM, metaclass=JavaProxyMeta):
        pass
    proxies = [ListProxy(), MapProxy()]
    values = [jboolean(True), jbyte(-7), jshort(1000), jint(123), jlong(2**40),
              jfloat(1.25), jdouble(2.5), jchar("中"), "a\x00😀", None]
    expected = [True, -7, 1000, 123, 2**40, 1.25, 2.5, "中", "a\x00😀", None]
    target = A()
    for obj in values + proxies:
        target.add(obj)
    def valid(items):
        return (len(items) == len(expected) + 2 and items[-2] is proxies[0]
                and items[-1] is proxies[1]
                and all(type(x) is type(y) and x == y for x, y in zip(items, expected)))
    indices = range(target.size())
    return (valid([target.get(i) for i in indices]) and valid(target.toArray())
            and valid(batch([(target, "get", i) for i in indices])))
t("scalar_returns_with_proxies", scalar_returns_with_proxies, True)

def batch_invalid_before_dispatch():
    class BadFlag:
        def __bool__(self):
            raise ValueError("flag failed")

    for count in (1, 8, 9, 64):
        target = A()
        for invalid, expected in (
                ((True,), TypeError),
                ((True, "java.lang.Math", 7, []), TypeError),
                ((True, "java.lang.Math", "max", None), TypeError),
                ((BadFlag(), target, "clear", []), ValueError)):
            calls = [(False, target, "add", ["unexpected"])] * count
            calls[count // 2] = invalid
            try:
                javabridge.call_batch(calls)
            except expected as exc:
                if expected is TypeError and str(count // 2) not in str(exc):
                    return str(exc)
            else:
                return "invalid batch accepted"
            if target.size() != 0:
                return "partial execution before validation"
    return True
t("batch_invalid_before_dispatch", batch_invalid_before_dispatch, True)

def batch_error_position():
    for count in (1, 8, 9, 64):
        target = A()
        calls = [(target, "add", [index]) for index in range(count)]
        middle = count // 2
        calls[middle] = (target, "get", [count])
        results = batch(calls)
        if len(results) != count or not javabridge.is_instance(results[middle], "java.lang.Throwable"):
            return "lost exception at %d" % middle
        if any(value is not True for index, value in enumerate(results) if index != middle):
            return "unexpected failed item"
        if target.toArray() != [index for index in range(count) if index != middle]:
            return "wrong side effects"
    return Math.max(3, 7)
t("batch_error_position", batch_error_position, 7)

def batch_snapshot():
    class MutatingFlag:
        def __bool__(self):
            calls.clear()
            return True

    calls = [(MutatingFlag(), "java.lang.Math", "abs", [-5]),
             (True, "java.lang.Math", "abs", [-7])]
    return javabridge.call_batch(calls)
t("batch_snapshot", batch_snapshot, [5, 7])

def batch_invalid_names():
    target = A()
    results = javabridge.call_batch([
        (True, "java.lang.Math\x00suffix", "abs", [-1]),
        (True, "java.lang.Math", "abs\x00suffix", [-2]),
        (False, target, "add\x00suffix", ["bad"]),
        (False, target, "add", ["ok"]),
        (True, "java.lang.Math", "abs", [-3]),
    ])
    return (all(javabridge.is_instance(e, "java.lang.Throwable") for e in results[:3])
            and results[3:] == [True, 3] and target.toArray() == ["ok"])
t("batch_invalid_names", batch_invalid_names, True)

def dispatch_kind_isolation():
    target = A()
    for _ in range(3):
        if target.size() != 0 or Int.parseInt("42") != 42:
            return "valid dispatch failed"
        for entry, receiver, name, args in (
                (javabridge.call_static, "java.util.ArrayList", "size", []),
                (javabridge.call_instance, Int(42), "parseInt", ["42"]),
                (javabridge.call_instance, target, "<init>", [])):
            try:
                entry(receiver, name, args)
            except AttributeError:
                continue
            return "accepted wrong dispatch for " + name
    return javabridge.call_instance(target, "size", [])
t("dispatch_kind_isolation", dispatch_kind_isolation, 0)

def missing_array_component():
    try:
        javabridge.new_array("java.lang.NoSuchComponent", [])
    except ImportError as exc:
        return "java.lang.NoSuchComponent" in str(exc)
    return False
t("missing_array_component", missing_array_component, True)

# ===== C 层只读诊断（javabridge.diag_get / stats_* / GIL 开关） =====
def diag_shape():
    d = javabridge.diag_get()
    need = {"fast_invoke_cache", "method_cache", "jni_live_refs", "callback_objects",
            "callback_types", "proxy_refs", "python_proxies", "python_java_to_py",
            "stats_on", "gil_release"}
    return need.issubset(set(d.keys())) and all(isinstance(d[k], int) for k in need)
if DIAG_AVAILABLE:
    t("diag_get_shape", diag_shape, True)
else:
    skip("diag_get_shape", "native diagnostics are disabled in this build")

def diag_cache_stable():
    javabridge.call_static("java.lang.Math", "max", [1, 2])
    a = javabridge.diag_get()["fast_invoke_cache"]
    javabridge.call_static("java.lang.Math", "max", [3, 4])
    b = javabridge.diag_get()["fast_invoke_cache"]
    return a > 0 and b == a
if DIAG_AVAILABLE:
    t("diag_fast_invoke_cache_hit", diag_cache_stable, True)
else:
    skip("diag_fast_invoke_cache_hit", "native diagnostics are disabled in this build")

def diag_stats_counters():
    javabridge.stats_reset()
    javabridge.call_static("java.lang.Math", "abs", [-5])
    s = javabridge.stats_get()
    return s["calls"] >= 1 and s["jni"] > 0 and s["jni_avg_ns"] > 0
if DIAG_AVAILABLE:
    t("diag_stats_counters", diag_stats_counters, True)
else:
    skip("diag_stats_counters", "native diagnostics are disabled in this build")

def diag_gil_toggle():
    old = javabridge.set_gil_release(False)
    try:
        return javabridge.diag_get()["gil_release"] is False
    finally:
        javabridge.set_gil_release(old)
if DIAG_AVAILABLE:
    t("diag_gil_toggle", diag_gil_toggle, True)
else:
    skip("diag_gil_toggle", "native diagnostics are disabled in this build")

# ===== 可调用对象 =====
def thread_join():
    T = JavaClass("java.lang.Thread")
    th = T(); th.start(); th.join(100)
    return th.isAlive()
t("thread_join", thread_join, False)

def jni_python_thread_detach():
    system = JavaClass("java.lang.System")
    system.nanoTime()

    def process_threads():
        with open("/proc/self/status", "r") as status:
            for line in status:
                if line.startswith("Threads:"):
                    return int(line.split(":", 1)[1].strip())
        raise RuntimeError("Threads entry missing from /proc/self/status")

    baseline = process_threads()
    failures = []

    def call_java():
        try:
            system.nanoTime()
        except BaseException as exc:
            failures.append(exc)

    for _ in range(10):
        workers = [threading.Thread(target=call_java) for _ in range(12)]
        for worker in workers:
            worker.start()
        for worker in workers:
            worker.join()

    deadline = time.time() + 3
    current = process_threads()
    while current > baseline + 2 and time.time() < deadline:
        time.sleep(0.1)
        current = process_threads()
    return not failures and current <= baseline + 2
t("jni_python_thread_detach_120", jni_python_thread_detach, True)

def sleep():
    JavaClass("java.lang.Thread").sleep(20)
    return True
t("thread_sleep", sleep, True)

def native_ref_lifetime():
    gc.collect()
    before = javabridge.diag_get()["jni_live_refs"]
    refs = [A().ref for _ in range(300)]
    if javabridge.diag_get()["jni_live_refs"] != before + len(refs):
        return "wrong live count"
    for ref in refs[:150]:
        javabridge.release_object(ref)
        javabridge.release_object(ref)
    if javabridge.diag_get()["jni_live_refs"] != before + 150:
        return "wrong explicit release count"
    del refs
    gc.collect()
    return javabridge.diag_get()["jni_live_refs"] == before

if DIAG_AVAILABLE:
    t("native_ref_lifetime", native_ref_lifetime, True)
else:
    skip("native_ref_lifetime", "native diagnostics are disabled in this build")

# ===== CLOCK-LRU：淘汰旧条目、条目数恒为 256、新签名仍可准入 =====
def diag_array_cache_concurrent():
    join = Str.join
    render = Arr.toString
    names = javabridge.new_array("java.lang.String", ["x", "y"])
    integers = JavaClass("java.util.stream.IntStream")
    cases = (([True], "[true]"), ([1, 2], "[1, 2]"), ([0.5], "[0.5]"),
             ([2**40], "[1099511627776]"), ([None, "x"], "[null, x]"))
    failed = []
    ready = threading.Barrier(5, timeout=10)

    def worker(offset):
        try:
            ready.wait()
            for i in range(100):
                data, expected = cases[(i + offset) % len(cases)]
                if (render(data) != expected or join("/", names) != "x/y"
                        or join("/", "x", "y") != "x/y" or integers.of(1, 2, 3).sum() != 6):
                    failed.append((offset, i))
                    return
        except BaseException as exc:
            failed.append(repr(exc))

    threads = [threading.Thread(target=worker, args=(i,)) for i in range(4)]
    for thread in threads:
        thread.start()
    ready.wait()
    for _ in range(5):
        javabridge.diag_cache_prime(280)
        javabridge.diag_cache_reset()
        time.sleep(0.001)
    for thread in threads:
        thread.join(5)
    return failed or not any(thread.is_alive() for thread in threads)

if DIAG_AVAILABLE:
    t("diag_array_cache_concurrent", diag_array_cache_concurrent, True)
else:
    skip("diag_array_cache_concurrent", "native diagnostics are disabled in this build")

def diag_cache_bounded():
    javabridge.diag_cache_prime(1000)
    a = javabridge.diag_get()["fast_invoke_cache"]
    javabridge.diag_cache_prime(1000)
    b = javabridge.diag_get()["fast_invoke_cache"]
    return a == 256 and b == 256
if DIAG_AVAILABLE:
    t("diag_cache_bounded", diag_cache_bounded, True)
else:
    skip("diag_cache_bounded", "native diagnostics are disabled in this build")

def diag_cache_lru_admit_new():
    javabridge.diag_cache_prime(1000)
    before = javabridge.diag_get()["fast_invoke_cache"]
    value = Math.max(3, 7)
    after = javabridge.diag_get()["fast_invoke_cache"]
    return before == 256 and after == 256 and value == 7
if DIAG_AVAILABLE:
    t("diag_cache_lru_admit_new", diag_cache_lru_admit_new, True)
else:
    skip("diag_cache_lru_admit_new", "native diagnostics are disabled in this build")

# ===== 多参数局部引用帧：固定 32 容量不足以容纳 40 个对象参数 =====
t("many_args_primitives", lambda: ManyArgs.sum40(*range(40)), sum(range(40)))
t("many_args_objects", lambda: ManyArgs.concat40(*(["x"] * 40)), 40)

# ===== 长稳前提：反复创建代理/回调后，Java 弱键表与 C 侧缓存都有界 =====
def proxy_callback_soak():
    if DIAG_AVAILABLE:
        javabridge.diag_callback_collect()
    Runnable = JavaClass("java.lang.Runnable")
    Thread = JavaClass("java.lang.Thread")
    collected = []
    for _ in range(300):
        class Cb(Runnable, metaclass=JavaProxyMeta):
            def run(self):
                return None
        obj = Cb()
        collected.append(weakref.ref(obj))
        Thread(obj).run()
        ref = obj.__proxy__.ref
        javabridge.release_object(ref)
        del obj
    Cb = None
    gc.collect()
    python_objects_collected = all(ref() is None for ref in collected)
    if not DIAG_AVAILABLE:
        return python_objects_collected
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
    return (ok and python_objects_collected and d2["callback_objects"] == 0
            and d2["callback_types"] == 0
            and d2["python_proxies"] == 0 and d2["python_java_to_py"] == 0)
t("proxy_callback_soak", proxy_callback_soak, True)

def proxy_callback_thread_cache_released():
    refs = []
    Runnable = JavaClass("java.lang.Runnable")
    Thread = JavaClass("java.lang.Thread")
    import javabridge

    def run_worker_callback():
        class WorkerCallback(Runnable, metaclass=JavaProxyMeta):
            def run(self):
                return None
        callback = WorkerCallback()
        refs.append((weakref.ref(WorkerCallback), weakref.ref(WorkerCallback.run),
                     weakref.ref(callback)))
        worker = Thread(callback)
        worker.start()
        worker.join(5000)
        proxy_ref = callback.__proxy__.ref
        javabridge.release_object(proxy_ref)
        del worker, callback

    run_worker_callback()
    if DIAG_AVAILABLE:
        javabridge.diag_callback_collect()
    gc.collect()
    return [[cls() is None, method() is None, instance() is None]
            for cls, method, instance in refs]
t("proxy_callback_thread_cache_released", proxy_callback_thread_cache_released, [[True, True, True]])

summary = {"total": len(R), "passed": sum(1 for r in R if r[1] is True),
           "skipped": sum(1 for r in R if r[1] is None),
           "failed": sum(1 for r in R if r[1] is False), "results": R}
open(_out, "w", encoding="utf-8").write(json.dumps(summary, ensure_ascii=False))
print("EDGE total=%d pass=%d fail=%d" % (len(R), summary["passed"], summary["failed"]))
