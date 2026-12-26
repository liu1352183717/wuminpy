import gc, json, threading, time
from wumin.bridge import JavaClass, JavaObject
from wumin.proxy import JavaProxyMeta
import javabridge

R = []

# 由 verify.py 的 runner 经 exec globals 注入；单独 exec 本文件时退化为无操作。
_pulse = globals().get("pulse") or (lambda _m: None)
_stage = globals().get("stage") or (lambda _m: None)
_out = globals().get("RESULT_PATH") or "/sdcard/PYScripts/proxy_abuse.json"

def t(name, fn, expect_error=False):
    _stage("run " + name)
    t0 = time.perf_counter()
    try:
        v = fn()
        R.append({"name": name, "ok": (not expect_error), "v": repr(v)[:120]})
    except BaseException as e:
        R.append({"name": name, "ok": expect_error, "v": "%s: %s" % (type(e).__name__, str(e)[:110])})
    ms = (time.perf_counter() - t0) * 1000
    R[-1]["ms"] = round(ms, 1)
    _pulse("%s %s %.1fms" % (name, "ok" if R[-1]["ok"] else "FAIL", ms))

# 1) 覆盖方法签名不匹配
def wrong_signature():
    Rn = JavaClass("java.lang.Runnable")
    class Bad(Rn, metaclass=JavaProxyMeta):
        def run(self, extra):  # Java 调 run() 会 TypeError
            return extra
    task = Bad()
    JavaClass("java.lang.Thread")(task).run()
t("wrong_signature", wrong_signature, expect_error=True)

# 2) 覆盖方法返回错误类型
def wrong_return():
    Cmp = JavaClass("java.util.Comparator")
    class BadCmp(Cmp, metaclass=JavaProxyMeta):
        def compare(self, a, b):
            return "not-an-int"
    lst = JavaClass("java.util.ArrayList")()
    lst.add("x"); lst.add("y")
    JavaClass("java.util.Collections").sort(lst, BadCmp())
t("wrong_return_type", wrong_return, expect_error=True)

# 3) 覆盖里抛 SystemExit
def system_exit_in_override():
    Rn = JavaClass("java.lang.Runnable")
    class Bad(Rn, metaclass=JavaProxyMeta):
        def run(self):
            raise SystemExit(3)
    JavaClass("java.lang.Thread")(Bad()).run()
t("systemexit_in_override", system_exit_in_override, expect_error=True)

# 4) 继承 final 类
def final_class():
    S = JavaClass("java.lang.String")
    class MyStr(S, metaclass=JavaProxyMeta):
        pass
    return MyStr("x")
t("extend_final_class", final_class, expect_error=True)

# 5) 直接实例化接口
def instantiate_interface():
    return JavaClass("java.lang.Runnable")()
t("instantiate_interface", instantiate_interface, expect_error=True)

# 6) 两个具体类做基类
def two_classes():
    class X(JavaClass("java.util.ArrayList"), JavaClass("java.util.HashMap"), metaclass=JavaProxyMeta):
        pass
    return X()
t("two_concrete_bases", two_classes, expect_error=True)

# 7) 覆盖里返回 None 给 toString
def null_tostring():
    O = JavaClass("java.lang.Object")
    class N(O, metaclass=JavaProxyMeta):
        def toString(self): return None
    s = JavaClass("java.lang.String").valueOf(N())
    return str(s)[:20]
t("null_from_tostring", null_tostring)

# 8) 重载同名方法（add(Object) / add(int,Object)）
def overloads():
    L = JavaClass("java.util.ArrayList")
    class M(L, metaclass=JavaProxyMeta):
        def add(self, *args):
            return self._java_super.add(*args)
    m = M()
    m.add("a")
    m.add(0, "b")
    return [m.size(), m.get(0), m.get(1)]
t("overloaded_override", overloads)

# 9) 父类字段访问
def fields():
    P = JavaClass("android.graphics.Point")
    class Pt(P, metaclass=JavaProxyMeta):
        pass
    p = Pt(5, 6)
    p.x = 9
    return [p.x, p.y]
t("superclass_fields", fields)

# 10) 错误 instanceof
def wrong_instanceof():
    Rn = JavaClass("java.lang.Runnable")
    class T(Rn, metaclass=JavaProxyMeta):
        def run(self): pass
    o = T()
    return [javabridge.is_instance(o, "java.lang.Runnable"),
            javabridge.is_instance(o, "java.lang.String")]
t("instanceof_check", wrong_instanceof)

# 11) 仅 Java 侧保留监听器时，注册表必须保证 Python 回调存活。
def dead_proxy():
    Rn = JavaClass("java.lang.Runnable")
    calls = []
    class D(Rn, metaclass=JavaProxyMeta):
        def run(self):
            calls.append("called")
    task = D()
    th = JavaClass("java.lang.Thread")(task)
    del task
    gc.collect()
    th.run()
    if calls != ["called"]:
        raise AssertionError(calls)
    return "survived"
t("proxy_after_gc", dead_proxy)

# 12) 递归/重入：覆盖方法里调父类
def reentrant():
    L = JavaClass("java.util.ArrayList")
    class R2(L, metaclass=JavaProxyMeta):
        def size(self):
            return self._java_super.size()
    r = R2(); r.add("a"); r.add("b")
    return r.size()
t("reentrant_super", reentrant)

# 13) 多线程并发回调
def multi_thread():
    state = {"n": 0}
    lock = threading.Lock()
    Rn = JavaClass("java.lang.Runnable")
    class C(Rn, metaclass=JavaProxyMeta):
        def run(self):
            with lock:
                state["n"] += 1
    cnt = C()
    T = JavaClass("java.lang.Thread")
    ths = [T(cnt) for _ in range(4)]
    for th in ths: th.start()
    for th in ths: th.join(15000)
    if any(th.isAlive() for th in ths) or state["n"] != len(ths):
        raise AssertionError("incomplete callbacks: %d/%d" % (state["n"], len(ths)))
    return state["n"]
t("multi_thread_callbacks", multi_thread)

# 14) 未知方法名挂钩（不应该崩）
def unknown_hook():
    Rn = JavaClass("java.lang.Runnable")
    class U(Rn, metaclass=JavaProxyMeta):
        def notAJavaMethod(self):
            return 1
    return "ok"
t("unknown_method", unknown_hook)

# 15) 代理对象传给多个不同 Java 方法
def pass_around():
    Cmp = JavaClass("java.util.Comparator")
    class Rev(Cmp, metaclass=JavaProxyMeta):
        def compare(self, a, b): return -1 if a > b else (1 if a < b else 0)
    lst = JavaClass("java.util.ArrayList")()
    for v in (3, 1, 2): lst.add(v)
    Collections = JavaClass("java.util.Collections")
    Collections.sort(lst, Rev())
    return [lst.get(0), lst.get(1), lst.get(2)]
t("pass_proxy_around", pass_around)

# 16) Java 侧交替回调同一代理的两个方法，首个命中不能干扰其他方法或其他实例。
def alternating_hooks():
    Enumeration = JavaClass("java.util.Enumeration")
    Collections = JavaClass("java.util.Collections")
    class Items(Enumeration, metaclass=JavaProxyMeta):
        def hasMoreElements(self):
            self.calls.append("has")
            return bool(self.items)
        def nextElement(self):
            self.calls.append("next")
            return self.items.pop(0)
    for prefix in ("one", "two"):
        obj = Items()
        expected = [prefix + str(i) for i in range(4)]
        obj.items, obj.calls = expected[:], []
        actual = Collections.list(obj)  # 返回的 ArrayList 由桥接层转换成 Python list
        if actual != expected or obj.calls != ["has", "next"] * 4 + ["has"]:
            raise AssertionError((actual, obj.calls))
    return "ok"
t("alternating_proxy_hooks", alternating_hooks)

summary = {"total": len(R), "passed": sum(1 for r in R if r["ok"]),
           "failed": sum(1 for r in R if not r["ok"]), "results": R}
open(_out, "w", encoding="utf-8").write(json.dumps(summary, ensure_ascii=False, indent=1))
print("ABUSE total=%d pass=%d fail=%d" % (len(R), summary["passed"], summary["failed"]))
