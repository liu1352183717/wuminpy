"""Chaquopy 风格显式基本类型 wrapper（jint / jbyte / jchar ...）回归套件。"""
import json
import math
import time
import javabridge

from wumin import jtypes
from wumin.bridge import JavaClass

results = []

_pulse = globals().get("pulse") or (lambda _m: None)
_stage = globals().get("stage") or (lambda _m: None)
_out = globals().get("RESULT_PATH") or "/sdcard/PYScripts/bridge_suite_jtype.json"

_Fixture = None


def fixture():
    global _Fixture
    if _Fixture is None:
        _Fixture = JavaClass("com.wumin.python.JTypeFixture")
    return _Fixture


def t(name, fn, expect=None):
    _stage("run " + name)
    t0 = time.perf_counter()
    try:
        v = fn()
        ms = (time.perf_counter() - t0) * 1000
        ok = True if expect is None else (v == expect)
        results.append({"name": name, "ok": ok, "ms": round(ms, 2),
                        "value": repr(v)[:160] if ok else "got %r expect %r" % (v, expect)})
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


WRAPPED = [
    ("boolean", lambda: jtypes.jboolean(True)),
    ("byte", lambda: jtypes.jbyte(1)),
    ("short", lambda: jtypes.jshort(1)),
    ("char", lambda: jtypes.jchar("A")),
    ("int", lambda: jtypes.jint(1)),
    ("long", lambda: jtypes.jlong(1)),
    ("float", lambda: jtypes.jfloat(1.0)),
    ("double", lambda: jtypes.jdouble(1.0)),
]


def wrapper_type():
    w = jtypes.jint(1)
    return (type(w).__name__, isinstance(w, int), w.value)


t("jtype_wrapper_type", wrapper_type, ("_JPrimitive", False, 1))


def static_selection():
    F = fixture()
    return [F.pick(make()) for _name, make in WRAPPED]


t("jtype_static_selection", static_selection,
  ["boolean", "byte", "short", "char", "int", "long", "float", "double"])


def ctor_selection():
    F = fixture()
    return [F(make()).kind() for _name, make in WRAPPED]


t("jtype_ctor_selection", ctor_selection,
  ["boolean", "byte", "short", "char", "int", "long", "float", "double"])


def default_dynamic():
    F = fixture()
    return (F.pick(1), F.pick(1.0))


t("jtype_default_path_unchanged", default_dynamic, ("int", "double"))


def char_special():
    S = JavaClass("java.lang.String")
    return (S.valueOf(jtypes.jchar("A")), S.valueOf(65))


t("jtype_char_vs_int_overload", char_special, ("A", "65"))


def range_errors():
    return [
        err_type(lambda: jtypes.jbyte(128)),
        err_type(lambda: jtypes.jbyte(-129)),
        err_type(lambda: jtypes.jshort(32768)),
        err_type(lambda: jtypes.jint(1 << 31)),
        err_type(lambda: jtypes.jlong(1 << 63)),
        err_type(lambda: jtypes.jchar(65536)),
        err_type(lambda: jtypes.jchar("ab")),
        err_type(lambda: jtypes.jchar("😀")),
    ]


t("jtype_range_errors", range_errors,
  ["OverflowError"] * 6 + ["TypeError", "OverflowError"])


def range_ok():
    return (jtypes.jbyte(-128).value, jtypes.jbyte(127).value,
            jtypes.jint(-(1 << 31)).value, jtypes.jint((1 << 31) - 1).value,
            jtypes.jlong((1 << 63) - 1).value)


t("jtype_range_bounds_ok", range_ok,
  (-128, 127, -(1 << 31), (1 << 31) - 1, (1 << 63) - 1))


def truncate():
    return (jtypes.jbyte(128, truncate=True).value,
            jtypes.jshort(32768, truncate=True).value,
            jtypes.jint(1 << 31, truncate=True).value,
            jtypes.jlong(1 << 63, truncate=True).value,
            jtypes.jint(65, truncate=False).value)


t("jtype_truncate", truncate, (-128, -32768, -(1 << 31), -(1 << 63), 65))


def jvoid():
    return err_type(lambda: jtypes.jvoid())


t("jtype_jvoid_uninstantiable", jvoid, "TypeError")


def plain_still_works():
    Math = JavaClass("java.lang.Math")
    return (Math.max(3, 5), JavaClass("java.lang.String").valueOf(65))


t("jtype_math_still_works", plain_still_works, (5, "65"))


def small_cache_identity():
    return (jtypes.jint(1) is jtypes.jint(1),
            jtypes.jint(128) is jtypes.jint(128),
            jtypes.jbyte(-128) is jtypes.jbyte(-128),
            jtypes.jbyte(128, truncate=True) is jtypes.jbyte(-128),
            jtypes.jboolean(True) is jtypes.jboolean(True),
            jtypes.jchar("A") is jtypes.jchar(65))


t("jtype_small_cache_identity", small_cache_identity,
  (True, False, True, True, True, True))


def wrapper_immutable():
    w = jtypes.jint(1)
    try:
        w.value = 2
    except AttributeError:
        return w.value
    return "mutable"


t("jtype_wrapper_immutable", wrapper_immutable, 1)


def shared_wrapper_integrity():
    # 覆盖 __setattr__ 以外的入口，避免污染整个解释器共享的小值。
    w = jtypes.jint(14)
    for op in (lambda: w.__init__("J", 42),
               lambda: delattr(w, "value"),
               lambda: delattr(w, "kind"),
               lambda: object.__setattr__(w, "value", 42)):
        try:
            op()
        except (AttributeError, TypeError):
            pass
        if (getattr(w, "kind", None), getattr(w, "value", None)) != ("I", 14):
            return False
    return jtypes.jint(14) is w and fixture().pick(w) == "int"


t("jtype_shared_wrapper_integrity", shared_wrapper_integrity, True)


def float_widening():
    # 2**24 + 1 不能由 float 精确表示。首次装箱和后续快速调用必须一致。
    floor = JavaClass("java.lang.Math").floor
    x = 16777217
    return ([floor(jtypes.jfloat(x)) for _ in range(4)],
            floor(jtypes.jdouble(x)), floor(jtypes.jfloat(-x)))


t("jtype_float_widening", float_widening, ([16777216.0] * 4, 16777217.0, -16777216.0))


def long_to_float():
    # 略高于两个相邻 float 的中点，先转 double 会错误落到中点。
    bits = JavaClass("java.lang.Float").floatToRawIntBits
    value = (1 << 60) + (1 << 36) + 1
    return [bits(jtypes.jlong(value)) for _ in range(4)]


t("jtype_long_to_float", long_to_float, [0x5D800001] * 4)


def float_rounding_paths():
    # long→float 的半值及两边。先经过 double 会丢失最低位。
    mid = (1 << 60) + (1 << 36)
    values = [mid + 1, mid + 1, mid, mid - 1, -mid - 1, -mid, -mid + 1]
    expected = [0x5D800001, 0x5D800001, 0x5D800000, 0x5D800000,
                0xDD800001, 0xDD800000, 0xDD800000]
    bits = JavaClass("java.lang.Float").floatToIntBits
    fixed = javabridge.bind_static("java.lang.Float", "floatToIntBits", "(F)I")
    copy = JavaClass("java.util.Arrays").copyOf
    copy_float = javabridge.bind_static("java.util.Arrays", "copyOf", "([FI)[F")
    paths = {
        "dynamic": [bits(v) for v in values],
        "fixed": [fixed(v) for v in values],
        "jlong": [bits(jtypes.jlong(v)) for v in values],
        "jfloat": [bits(jtypes.jfloat(v)) for v in values],
        "implicit_array": [bits(v) for v in copy_float(values, len(values))],
    }
    for name, array in (("native", javabridge.new_array("float", values)),
                        ("boxed", javabridge.new_array("java.lang.Float", values)),
                        ("factory", jtypes.jfloat_array(values))):
        paths[name] = [bits(v) for v in copy(array, len(values))]
    return [name for name, raw in paths.items() if [v & 0xffffffff for v in raw] != expected]


t("float_rounding_paths", float_rounding_paths, [])


def negative_zero_sign():
    z = jtypes.jdouble(-0.0)
    return math.copysign(1.0, z.value)


t("jtype_negative_zero_sign", negative_zero_sign, -1.0)

_stage("汇总")
failures = [r for r in results if not r["ok"]]
summary = {"total": len(results), "passed": len(results) - len(failures),
           "failed": len(failures), "results": results}
open(_out, "w", encoding="utf-8").write(json.dumps(summary, ensure_ascii=False, indent=1))
print("DONE total=%d passed=%d failed=%d" % (len(results), summary["passed"], len(failures)))
