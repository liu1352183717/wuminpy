import json, time, gc, traceback, os

from wumin.bridge import JavaClass, JavaObject
from wumin.proxy import JavaProxyMeta
import javabridge

R = []

# 由 verify.py 的 runner 经 exec globals 注入；单独 exec 本文件时退化为无操作。
_pulse = globals().get("pulse") or (lambda _m: None)
_stage = globals().get("stage") or (lambda _m: None)
_out = globals().get("RESULT_PATH") or "/sdcard/PYScripts/bridge_brutal.json"

def t(name, fn, expect=None):
    _stage("run " + name)
    t0 = time.perf_counter()
    try:
        v = fn()
        ms = (time.perf_counter()-t0)*1000
        ok = True if expect is None else (v == expect)
        R.append({"name": name, "ok": ok, "ms": round(ms,1),
                  "v": repr(v)[:110] if ok else "got %r want %r" % (v, expect)})
        _pulse("%s %s %.1fms" % (name, "ok" if ok else "FAIL", ms))
    except Exception as e:
        ms = (time.perf_counter()-t0)*1000
        R.append({"name": name, "ok": False, "ms": round(ms,1),
                  "v": "%s: %s" % (type(e).__name__, str(e)[:140])})
        _pulse("%s FAIL %.1fms" % (name, ms))

def rss_kb():
    for line in open("/proc/self/status"):
        if line.startswith("VmRSS:"):
            return int(line.split()[1])
    return -1

rss0 = rss_kb()

Int = JavaClass("java.lang.Integer")
Long = JavaClass("java.lang.Long")
Short = JavaClass("java.lang.Short")
Byte = JavaClass("java.lang.Byte")
Char = JavaClass("java.lang.Character")
Float = JavaClass("java.lang.Float")
Double = JavaClass("java.lang.Double")
Str = JavaClass("java.lang.String")

t("type_long_max", lambda: Long.MAX_VALUE)
t("type_short_neg", lambda: Short(-1).shortValue(), -1)
t("type_byte_neg", lambda: Byte(-7).byteValue(), -7)
t("type_char", lambda: Char("A").charValue(), "A")
t("type_float_nan", lambda: Float.isNaN(Float("NaN").floatValue()), True)
t("type_double_inf", lambda: Double.isInfinite(Double("Infinity").doubleValue()), True)

def bigdecimal():
    BD = JavaClass("java.math.BigDecimal")
    return BD("1.23").add(BD("2.77")).toString()
t("type_bigdecimal", bigdecimal, "4.00")

def static_method_set():
    Sys = JavaClass("java.lang.System")
    Sys.setProperty("wumin.test.key", "v1")
    return Sys.getProperty("wumin.test.key")
t("static_setter", static_method_set, "v1")

def churn():
    A = JavaClass("java.util.ArrayList")
    total = 0
    for i in range(20000):
        a = A()
        a.add(i)
        total += a.size()
    return total
t("churn_20k_objects", churn, 20000)

def class_cache():
    t0 = time.perf_counter()
    for _ in range(10000):
        JavaClass("java.lang.Math")
    return round((time.perf_counter()-t0)*1e6/10000, 2)
t("class_lookup_us", lambda: class_cache() < 50, True)

def big_bytes():
    B = JavaClass("java.io.ByteArrayOutputStream")
    b = B()
    chunk = bytes(1024*1024)
    for _ in range(10):
        b.write(chunk, 0, len(chunk))
    return b.size()
t("bytes_10mb", big_bytes, 10*1024*1024)

def big_string():
    s = "A" * (2*1024*1024)
    j = Str(s)
    return j.length()
t("string_2mb", big_string, 2*1024*1024)

def proxy_threads():
    state = {"n": 0}
    Runnable = JavaClass("java.lang.Runnable")
    class Counter(Runnable, metaclass=JavaProxyMeta):
        def run(self):
            state["n"] += 1
    Thread = JavaClass("java.lang.Thread")
    threads = []
    for _ in range(4):
        th = Thread(Counter())
        threads.append(th)
        th.start()
    for th in threads:
        th.join(15000)
    return state["n"]
t("proxy_java_threads_4", proxy_threads, 4)

def proxy_thread_many():
    state = {"n": 0}
    Runnable = JavaClass("java.lang.Runnable")
    class Loop(Runnable, metaclass=JavaProxyMeta):
        def run(self):
            for _ in range(500):
                state["n"] += 1
    Thread = JavaClass("java.lang.Thread")
    th = Thread(Loop())
    th.start(); th.join(20000)
    return state["n"]
t("proxy_java_thread_500", proxy_thread_many, 500)

def after_callback():
    return JavaClass("java.lang.Math").max(1, 2)
t("bridge_after_callback", after_callback, 2)

def object_argument_site():
    Point = JavaClass("android.graphics.Point")
    table = JavaClass("java.util.IdentityHashMap")()
    a, b = Point(3, 4), Point(3, 4)
    table.put(a, "first")
    contains = table.containsKey
    equals = JavaClass("java.util.Objects").equals
    for _ in range(30):
        if not (contains(a) and not contains(b) and equals(a, b) and not equals(a, table)):
            return False
    # 切换 StringBuilder 的 append(StringBuffer) / append(Object) 重载。
    builder = JavaClass("java.lang.StringBuilder")()
    buf = JavaClass("java.lang.StringBuffer")("x")
    for item in (buf, buf, a, a, buf):
        builder.append(item)
    if builder.toString() != "xx" + a.toString() * 2 + "x":
        return False
    javabridge.release_object(a.ref)
    try:
        contains(a)
        return False
    except LookupError:
        return not contains(b)

t("object_argument_site", object_argument_site, True)

def callback_sites():
    Runnable = JavaClass("java.lang.Runnable")
    Thread = JavaClass("java.lang.Thread")
    seen = []
    class Listener(Runnable, metaclass=JavaProxyMeta):
        def run(self):
            seen.append(self.name)
    x, y = Listener(), Listener()
    x.name, y.name = "a", "b"
    left, right = Thread(x), Thread(y)
    for _ in range(100):
        left.run()
        right.run()
    return seen == ["a", "b"] * 100

t("callback_alternating_instances", callback_sites, True)

def local_proxy_reentry():
    Unary = JavaClass("java.util.function.IntUnaryOperator")
    class Reentrant(Unary, metaclass=JavaProxyMeta):
        def applyAsInt(self, value):
            if value == 1:
                return self.__proxy__.applyAsInt(1000) + 1
            return value + 1
    obj = Reentrant()
    invoke = obj.__proxy__.applyAsInt
    first = invoke(1)
    if hasattr(javabridge, "diag_cache_reset"):
        javabridge.diag_cache_reset()
    results = (first, invoke(1000), invoke(1))
    javabridge.release_object(obj.__proxy__.ref)
    try:
        invoke(1)
    except LookupError:
        return results
    return "released proxy remained callable"

t("local_proxy_reentry", local_proxy_reentry, (1002, 1001, 1002))

def proxy_gc():
    Runnable = JavaClass("java.lang.Runnable")
    class Noop(Runnable, metaclass=JavaProxyMeta):
        def run(self): pass
    Thread = JavaClass("java.lang.Thread")
    for _ in range(200):
        th = Thread(Noop())
        th.run()
    gc.collect()
    return "ok"
t("proxy_200_gc", proxy_gc, "ok")

def many_calls():
    M = JavaClass("java.lang.Math")
    s = 0
    for i in range(20000):
        s += M.max(i, 1)
    return s == sum(max(i,1) for i in range(20000))
t("loop_20k_calls", many_calls, True)

# ---- 已知死锁用例，必须放在最后 ----
# 现象：Java 线程回调进 Python，代理方法体里 raise → 整个内嵌引擎硬死锁，
# 连 print 都不再返回（2026-12-01 在 Redmi Note 7 Pro / Android 10 上复现，
# 45s 超时仍无返回；同一段代码用 th.run() 直接调用不触发）。
# 因为它会吞掉本套件后续所有用例，所以默认跳过，只在 --allow-hang 时执行，
# 用来在新版本上确认这个 bug 是否已修。
# 注意：「Java 线程回调进 Python 后 raise」这个用例**不能**放进套件里跑。
# 按现在的设计，回调异常会让一次性脚本进程直接崩掉（这是故意的：进程隔离、
# 失败可见、不给 Java 调用方留假结果）。套件本身就跑在脚本进程里，跑了它
# 等于把整个套件带走。回归检查放在 verify.py 的 script_crash_isolated：
# 崩一个脚本进程，断言池子能自愈、后续脚本还能跑。


rss1 = rss_kb()
summary = {"total": len(R), "passed": sum(1 for r in R if r["ok"]),
           "failed": sum(1 for r in R if not r["ok"]),
           "rss_before_kb": rss0, "rss_after_kb": rss1,
           "rss_growth_kb": rss1 - rss0, "results": R}
open(_out, "w", encoding="utf-8").write(json.dumps(summary, ensure_ascii=False, indent=1))
print("BRUTAL total=%d pass=%d fail=%d rss+%dKB" % (len(R), summary["passed"], summary["failed"], summary["rss_growth_kb"]))
