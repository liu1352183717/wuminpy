import gc, json, threading, time, weakref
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
    p.tag = "python-only"
    proxy = p.__proxy__
    if "x" in p.__dict__:
        raise AssertionError("Java 字段写入被存进 Python 实例字典")
    if (p.x, p.y, proxy.x, proxy.y) != (9, 6, 9, 6):
        raise AssertionError((p.x, p.y, proxy.x, proxy.y))
    if p.tag != "python-only" or getattr(proxy, "tag", None) is not None:
        raise AssertionError("Python 自定义属性串到 Java 对象")
    p.offset(1, 2)
    if (p.x, p.y, proxy.x, proxy.y) != (10, 8, 10, 8):
        raise AssertionError((p.x, p.y, proxy.x, proxy.y))
    if str(p.toString()) != "Point(10, 8)":
        raise AssertionError(p.toString())
    return "ok"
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

# 17) 多层 Python 代理继承：解析真正的 Java 父类/接口并合并各层覆盖方法
def multilevel_inheritance():
    Runnable = JavaClass("java.lang.Runnable")
    Thread = JavaClass("java.lang.Thread")
    calls = []
    class Base(Runnable, metaclass=JavaProxyMeta):
        def run(self):
            calls.append("base")
    class Child(Base):
        def run(self):
            calls.append("child")
    class Grand(Child):
        pass
    class ChildNoOverride(Base):
        pass
    child = Child()
    grand = Grand()
    plain_child = ChildNoOverride()
    if not (isinstance(child, Child) and isinstance(child, Base)
            and isinstance(child, Runnable)):
        raise AssertionError("child isinstance hierarchy broken")
    if not (isinstance(grand, Grand) and isinstance(grand, Child)
            and isinstance(grand, Base) and isinstance(grand, Runnable)):
        raise AssertionError("grand isinstance hierarchy broken")
    if isinstance(plain_child, Child) or isinstance(Base(), Child):
        raise AssertionError("unrelated proxy class matched")
    Thread(child).run()
    Thread(grand).run()
    Thread(ChildNoOverride()).run()
    if calls != ["child", "child", "base"]:
        raise AssertionError(calls)

    Point = JavaClass("android.graphics.Point")
    class BasePoint(Point, metaclass=JavaProxyMeta):
        pass
    class MyPoint(BasePoint):
        pass
    class SubPoint(MyPoint):
        pass
    p = SubPoint(3, 4)
    p.x = 7
    if not (isinstance(p, SubPoint) and isinstance(p, MyPoint)
            and isinstance(p, BasePoint) and isinstance(p, Point)):
        raise AssertionError("Point hierarchy isinstance broken")
    if p.__proxy__.x != 7 or str(p.toString()) != "Point(7, 4)":
        raise AssertionError((p.__proxy__.x, p.toString()))
    return "ok"
t("multilevel_proxy_inheritance", multilevel_inheritance)

# 18) 回调方法替换：实例方法优先、类方法修改后立即失效缓存
def callback_method_replacement():
    Runnable = JavaClass("java.lang.Runnable")
    Thread = JavaClass("java.lang.Thread")
    calls = []
    class Listener(Runnable, metaclass=JavaProxyMeta):
        def run(self):
            calls.append("orig")
    listener = Listener()
    Thread(listener).run()
    listener.run = lambda: calls.append("instance")
    Thread(listener).run()
    if calls != ["orig", "instance"]:
        raise AssertionError(calls)

    # 没有实例覆盖的对象：替换类方法后，已有实例与新建实例都立即使用新方法
    class ClassListener(Runnable, metaclass=JavaProxyMeta):
        def run(self):
            calls.append("class_old")
    obj = ClassListener()
    thread = Thread(obj)
    thread.run()
    ClassListener.run = lambda self: calls.append("class_new")
    thread.run()
    Thread(ClassListener()).run()
    if calls[-3:] != ["class_old", "class_new", "class_new"]:
        raise AssertionError(calls)

    class BeforeFirst(Runnable, metaclass=JavaProxyMeta):
        def run(self):
            calls.append("before_class")
    obj = BeforeFirst()
    obj.run = lambda: calls.append("before_instance")
    Thread(obj).run()
    if calls[-1] != "before_instance":
        raise AssertionError(calls)

    class BaseChanged(Runnable, metaclass=JavaProxyMeta):
        def run(self):
            calls.append("base_old")
    class SubChanged(BaseChanged):
        pass
    sub = SubChanged()
    Thread(sub).run()
    BaseChanged.run = lambda self: calls.append("base_new")
    Thread(sub).run()
    if calls[-2:] != ["base_old", "base_new"]:
        raise AssertionError(calls)
    return "ok"
t("callback_method_replacement", callback_method_replacement)

# 19) 回调闭包引用代理类/实例时，主动释放并 GC 后不得残留 Python 对象
def callback_cache_gc():
    Runnable = JavaClass("java.lang.Runnable")
    Thread = JavaClass("java.lang.Thread")

    def make_case(kind):
        if kind == "class":
            class L(Runnable, metaclass=JavaProxyMeta):
                def run(self):
                    return L
            obj = L()
        else:
            class L(Runnable, metaclass=JavaProxyMeta):
                def run(self):
                    return obj
            obj = L()
        Thread(obj).run()
        cls_ref = weakref.ref(L)
        obj_ref = weakref.ref(obj)
        javabridge.release_object(obj.__proxy__.ref)
        return cls_ref, obj_ref

    for kind in ("class", "instance"):
        refs = [make_case(kind) for _ in range(24)]
        gc.collect()
        gc.collect()
        alive_cls = sum(1 for c, _ in refs if c() is not None)
        alive_obj = sum(1 for _, o in refs if o() is not None)
        if alive_cls or alive_obj:
            raise AssertionError("%s closure cache leaked: cls=%d obj=%d"
                                 % (kind, alive_cls, alive_obj))

    refs = [make_case("class") for _ in range(300)]
    gc.collect()
    gc.collect()
    alive = sum(1 for c, o in refs if c() is not None or o() is not None)
    if alive:
        raise AssertionError("300 proxy classes leaked: %d" % alive)
    diag = getattr(javabridge, "diag_get", None)
    if callable(diag):
        count = int(diag().get("callback_types", 0))
        if count > 256:
            raise AssertionError("callback_types=%d exceeds 256" % count)
    return "ok"
t("callback_cache_gc", callback_cache_gc)

# 20) JavaObject 相等与哈希语义一致；不再自动与 Python str 比较
def equality_hash_contract():
    SB = JavaClass("java.lang.StringBuilder")
    S = JavaClass("java.lang.String")
    a, b = SB("abc"), SB("abc")
    sa, sb = S("abc"), S("abc")
    checks = [
        (a == "abc") is False,
        ("abc" == a) is False,
        (sa == "abc") is False,
        ("abc" == sa) is False,
        bool(sa == sb) is True,
        hash(sa) == hash(sb),
        str(sa) == "abc",
        bool(a == b) is False,
    ]
    if not all(checks):
        raise AssertionError(checks)
    table = {sb: 1}
    if table.get(sa) != 1 or len({sa, sb, "abc"}) != 2:
        raise AssertionError("equals/hash contract broken")
    return "ok"
t("equality_hash_contract", equality_hash_contract)

# 21) JavaObject.ref 初始化后只读，不能重绑、重复初始化或删除
def ref_readonly():
    P = JavaClass("android.graphics.Point")
    a, b = P(2, 3), P(7, 9)
    _ = a.toString()
    old = a.ref
    try:
        a.ref = b.ref
    except AttributeError:
        pass
    else:
        raise AssertionError("ref rebind accepted")
    try:
        a.__init__(b.ref)
    except AttributeError:
        pass
    else:
        raise AssertionError("ref reinit accepted")
    try:
        del a.ref
    except AttributeError:
        pass
    else:
        raise AssertionError("ref delete accepted")
    if a.ref is not old or a.x != 2 or a.y != 3 or str(a.toString()) != "Point(2, 3)":
        raise AssertionError((a.x, a.y, a.toString()))
    return "ok"
t("ref_readonly", ref_readonly)

# 22) 普通 Python mixin 方法被替换后，Python 与 Java 回调都立即使用新实现
def mixin_method_replacement():
    Unary = JavaClass("java.util.function.IntUnaryOperator")
    class Mixin:
        def applyAsInt(self, x):
            return 1
    class Listener(Mixin, Unary, metaclass=JavaProxyMeta):
        pass
    obj = Listener()
    if obj.applyAsInt(5) != 1 or obj.__proxy__.applyAsInt(5) != 1:
        raise AssertionError("mixin initial callback wrong")
    old = Mixin.applyAsInt
    Mixin.applyAsInt = lambda self, x: 7
    try:
        py_value = obj.applyAsInt(5)
        java_value = obj.__proxy__.applyAsInt(5)
    finally:
        Mixin.applyAsInt = old
    if py_value != 7 or java_value != 7:
        raise AssertionError((py_value, java_value))
    return "ok"
t("mixin_method_replacement", mixin_method_replacement)

# 22b) mixin 转发器 + 多层 super()：从安装转发器的类之后继续 MRO，不能递归
def mixin_super_chain():
    Unary = JavaClass("java.util.function.IntUnaryOperator")
    calls = []
    class Mixin:
        def applyAsInt(self, x):
            calls.append("mixin")
            return 1
    class Base(Mixin, Unary, metaclass=JavaProxyMeta):
        pass
    class Mid(Base):
        def applyAsInt(self, x):
            calls.append("mid")
            return super().applyAsInt(x) + 10
    class Leaf(Mid):
        pass
    mid = Mid()
    if mid.applyAsInt(5) != 11 or mid.__proxy__.applyAsInt(5) != 11:
        raise AssertionError((mid.applyAsInt(5), mid.__proxy__.applyAsInt(5)))
    if calls != ["mid", "mixin", "mid", "mixin"]:
        raise AssertionError(calls)
    calls.clear()
    leaf = Leaf()
    if leaf.applyAsInt(5) != 11 or leaf.__proxy__.applyAsInt(5) != 11:
        raise AssertionError((leaf.applyAsInt(5), leaf.__proxy__.applyAsInt(5)))
    if calls != ["mid", "mixin", "mid", "mixin"]:
        raise AssertionError(calls)
    return "ok"
t("mixin_super_chain", mixin_super_chain)

# 23) 动态新增/删除代理类覆盖方法：后续创建的 Java 代理使用新方法集合
def dynamic_added_override():
    ArrayList = JavaClass("java.util.ArrayList")
    class MyList(ArrayList, metaclass=JavaProxyMeta):
        pass
    MyList.size = lambda self: 7
    obj = MyList()
    obj.add("a")
    if obj.size() != 7 or obj.__proxy__.size() != 7:
        raise AssertionError((obj.size(), obj.__proxy__.size()))
    del MyList.size
    # 已创建的旧实例 Java 侧仍会回调 size：Python 已无实现时回退父类实现，不能递归回调自身
    if obj.size() != 1 or obj.__proxy__.size() != 1:
        raise AssertionError((obj.size(), obj.__proxy__.size()))
    plain = MyList()
    plain.add("a")
    if plain.__proxy__.size() != 1:
        raise AssertionError(plain.__proxy__.size())
    # 接口旧代理删除覆盖后回调找不到 Python 实现：接口无父类实现返回默认值，不能递归/崩溃
    Runnable = JavaClass("java.lang.Runnable")
    Thread = JavaClass("java.lang.Thread")
    class OldRunnable(Runnable, metaclass=JavaProxyMeta):
        def run(self):
            return None
    old = OldRunnable()
    Thread(old).run()
    del OldRunnable.run
    Thread(old).run()
    Thread(OldRunnable()).run()
    return "ok"
t("dynamic_added_override", dynamic_added_override)

# 24) Java 字段与同名 Python 类属性冲突时，Java 字段优先且读写一致
def field_class_attr_priority():
    Point = JavaClass("android.graphics.Point")
    class MyPoint(Point, metaclass=JavaProxyMeta):
        x = 0
        label = "cls"
    p = MyPoint(5, 6)
    if p.x != 5 or p.label != "cls":
        raise AssertionError((p.x, p.label))
    p.x = 9
    p.label = "inst"
    if p.x != 9 or p.__proxy__.x != 9 or str(p.toString()) != "Point(9, 6)":
        raise AssertionError((p.x, p.__proxy__.x, p.toString()))
    if p.label != "inst":
        raise AssertionError(p.label)
    p.offset(1, 2)
    if p.x != 10 or p.y != 8:
        raise AssertionError((p.x, p.y))
    for action in (lambda: setattr(MyPoint, "x", 0), lambda: delattr(MyPoint, "x")):
        try:
            action()
        except AttributeError:
            pass
        else:
            raise AssertionError("Java field descriptor overwritten at runtime")
    if p.x != 10 or p.__proxy__.x != 10 or str(p.toString()) != "Point(10, 8)":
        raise AssertionError((p.x, p.__proxy__.x, p.toString()))
    return "ok"
t("field_class_attr_priority", field_class_attr_priority)

# 25) 普通 mixin 删除方法：失去目标的转发器回退 Java 父类；用户 AttributeError 不吞
def mixin_deleted_fallback():
    ArrayList = JavaClass("java.util.ArrayList")
    class Mix:
        def size(self):
            return 7
    class Base(Mix, ArrayList, metaclass=JavaProxyMeta):
        pass
    class Leaf(Base):
        pass
    a = Leaf()
    a.add("a")
    if a.size() != 7 or a.__proxy__.size() != 7:
        raise AssertionError(("initial", a.size(), a.__proxy__.size()))
    saved = Mix.__dict__["size"]
    del Mix.size
    try:
        if a.size() != 1 or a.__proxy__.size() != 1:
            raise AssertionError(("deleted old", a.size(), a.__proxy__.size()))
        b = Leaf()
        b.add("a")
        if b.size() != 1 or b.__proxy__.size() != 1:
            raise AssertionError(("deleted new", b.size(), b.__proxy__.size()))
        # 用户方法体内主动抛出的 AttributeError 不能被当成“方法缺失”而回退
        def _boom(self):
            raise AttributeError("user-boom")
        Mix.size = _boom
        try:
            a.size()
        except AttributeError as exc:
            if "user-boom" not in str(exc):
                raise AssertionError(("python wrong error", str(exc)))
        else:
            raise AssertionError("python swallowed user AttributeError")
        try:
            value = a.__proxy__.size()
        except BaseException:
            pass
        else:
            raise AssertionError(("java callback swallowed user AttributeError", value))
        Mix.size = saved
        if a.size() != 7 or a.__proxy__.size() != 7:
            raise AssertionError(("re-added", a.size(), a.__proxy__.size()))
        if Leaf().size() != 7:
            raise AssertionError("new instance after re-add")
    finally:
        if Mix.__dict__.get("size") is not saved:
            Mix.size = saved
    return "ok"
t("mixin_deleted_fallback", mixin_deleted_fallback)

# 26) 普通 mixin 动态新增方法：新实例校验方法集合同步到 Java hook；旧实例 hook 固定
def mixin_added_sync_after_instance():
    ArrayList = JavaClass("java.util.ArrayList")
    class Mix:
        pass
    class Base(Mix, ArrayList, metaclass=JavaProxyMeta):
        pass
    class Leaf(Base):
        pass
    a = Leaf()
    a.add("a")
    Mix.size = lambda self: 7
    try:
        if a.size() != 7:
            raise AssertionError(("python old instance", a.size()))
        if a.__proxy__.size() != 1:
            raise AssertionError(("old instance hook changed", a.__proxy__.size()))
        b = Leaf()
        b.add("a")
        if b.size() != 7 or b.__proxy__.size() != 7:
            raise AssertionError(("new instance", b.size(), b.__proxy__.size()))
        if "size" not in Leaf._defined_methods:
            raise AssertionError(("method table not refreshed", Leaf._defined_methods))
    finally:
        del Mix.size
    d = Leaf()
    d.add("a")
    if d.size() != 1 or d.__proxy__.size() != 1:
        raise AssertionError(("after delete", d.size(), d.__proxy__.size()))
    return "ok"
t("mixin_added_sync_after_instance", mixin_added_sync_after_instance)

# 27) 代理类描述符解析抛真实异常：Python 与 Java 回调都传播，不能静默回退父类
def descriptor_lookup_error_propagates():
    ArrayList = JavaClass("java.util.ArrayList")
    class MyList(ArrayList, metaclass=JavaProxyMeta):
        pass
    MyList.size = lambda self: 7
    obj = MyList()
    obj.add("a")
    if obj.size() != 7 or obj.__proxy__.size() != 7:
        raise AssertionError(("before descriptor", obj.size(), obj.__proxy__.size()))
    class Boom:
        def __get__(self, instance, owner):
            raise ValueError("bad lookup")
    MyList.size = Boom()
    try:
        try:
            obj.size()
        except ValueError as exc:
            if "bad lookup" not in str(exc):
                raise AssertionError(("python wrong error", str(exc)))
        else:
            raise AssertionError("python swallowed ValueError")
        try:
            value = obj.__proxy__.size()
        except BaseException as exc:
            if "bad lookup" not in str(exc):
                raise AssertionError(("java callback wrong error",
                                      type(exc).__name__, str(exc)[:120]))
        else:
            raise AssertionError(("java callback swallowed ValueError", value))
    finally:
        del MyList.size
    if obj.size() != 1 or obj.__proxy__.size() != 1:
        raise AssertionError(("after delete", obj.size(), obj.__proxy__.size()))
    return "ok"
t("descriptor_lookup_error_propagates", descriptor_lookup_error_propagates)

# 28) 普通 mixin 删除方法的四种缓存状态：删除前是否调用过、删除后是否创建新实例。
#     同一操作必须在缓存命中/未命中/失效下给出完全一致的结果（Python 与 Java 回调一致）。
def _deleted_mixin_case(warm, refresh):
    ArrayList = JavaClass("java.util.ArrayList")
    class Mix:
        def size(self):
            return 7
    class Base(Mix, ArrayList, metaclass=JavaProxyMeta):
        pass
    class Leaf(Base):
        pass
    old = Leaf()
    old.add("row")
    if warm and old.__proxy__.size() != 7:
        raise AssertionError(("warm", old.__proxy__.size()))
    saved = Mix.__dict__["size"]
    del Mix.size
    try:
        if refresh:
            new = Leaf()
            new.add("row")
            if new.__proxy__.size() != 1 or new.size() != 1:
                raise AssertionError(("new", new.size(), new.__proxy__.size()))
        if old.__proxy__.size() != 1 or old.size() != 1:
            raise AssertionError(("old", old.size(), old.__proxy__.size()))
    finally:
        Mix.size = saved
    return "ok"

t("mixin_deleted_warm_no_refresh", lambda: _deleted_mixin_case(True, False))
t("mixin_deleted_cold_no_refresh", lambda: _deleted_mixin_case(False, False))
t("mixin_deleted_warm_then_create", lambda: _deleted_mixin_case(True, True))
t("mixin_deleted_cold_then_create", lambda: _deleted_mixin_case(False, True))

# 29) 接口代理冷缓存删除：无父类实现的接口方法回退默认值 0，不能递归/崩溃
def mixin_interface_deleted_cold():
    Unary = JavaClass("java.util.function.IntUnaryOperator")
    class Mix:
        def applyAsInt(self, x):
            return x + 1
    class Op(Mix, Unary, metaclass=JavaProxyMeta):
        pass
    old = Op()
    saved = Mix.__dict__["applyAsInt"]
    del Mix.applyAsInt
    try:
        if old.__proxy__.applyAsInt(5) != 0:
            raise AssertionError(("java default", old.__proxy__.applyAsInt(5)))
        if old.applyAsInt(5) != 0:
            raise AssertionError(("python default", old.applyAsInt(5)))
    finally:
        Mix.applyAsInt = saved
    if old.__proxy__.applyAsInt(5) != 6 or old.applyAsInt(5) != 6:
        raise AssertionError(("after restore", old.applyAsInt(5),
                              old.__proxy__.applyAsInt(5)))
    return "ok"
t("mixin_interface_deleted_cold", mixin_interface_deleted_cold)

# 30) 父类刷新递归子树时子类必须同步 _mixin_signature，否则重加方法后新旧状态错位
def mixin_parent_refresh_syncs_child_snapshot():
    ArrayList = JavaClass("java.util.ArrayList")
    class Mix:
        def size(self):
            return 7
    class Base(Mix, ArrayList, metaclass=JavaProxyMeta):
        pass
    class Leaf(Base):
        pass
    saved = Mix.__dict__["size"]
    del Mix.size
    try:
        Base()  # 触发父类及子类刷新：子类方法表清空，签名快照也要变成“无 size”
        if "size" in Leaf._defined_methods:
            raise AssertionError(("after parent refresh", Leaf._defined_methods))
        Mix.size = saved
        fresh = Leaf()
        fresh.add("row")
        if fresh.size() != 7 or fresh.__proxy__.size() != 7:
            raise AssertionError(("re-added", fresh.size(), fresh.__proxy__.size()))
        if "size" not in Leaf._defined_methods:
            raise AssertionError(("method table stale", Leaf._defined_methods))
    finally:
        if Mix.__dict__.get("size") is not saved:
            Mix.size = saved
    return "ok"
t("mixin_parent_refresh_syncs_child_snapshot", mixin_parent_refresh_syncs_child_snapshot)

# 31) 代理类描述符抛真实 AttributeError：原始信息在 Python 与 Java 回调都保留
def descriptor_attribute_error_propagates():
    ArrayList = JavaClass("java.util.ArrayList")
    class MyList(ArrayList, metaclass=JavaProxyMeta):
        pass
    MyList.size = lambda self: 7
    obj = MyList()
    obj.add("a")
    if obj.size() != 7 or obj.__proxy__.size() != 7:
        raise AssertionError(("before descriptor", obj.size(), obj.__proxy__.size()))
    class Boom:
        def __get__(self, instance, owner):
            raise AttributeError("original-lookup-error")
    MyList.size = Boom()
    try:
        try:
            obj.size()
        except BaseException as exc:
            # 实例查找按 Python 协议进入 __getattr__，再走 Java 回调；回调必须原样
            # 带回描述符错误信息，不能静默返回父类 size() 或默认值。
            if "original-lookup-error" not in str(exc):
                raise AssertionError(("python path wrong error",
                                      type(exc).__name__, str(exc)[:160]))
        else:
            raise AssertionError("python path silently fell back to Java parent")
        try:
            value = obj.__proxy__.size()
        except BaseException as exc:
            if "original-lookup-error" not in str(exc):
                raise AssertionError(("java callback wrong error",
                                      type(exc).__name__, str(exc)[:160]))
        else:
            raise AssertionError(("java callback swallowed AttributeError", value))
    finally:
        del MyList.size
    if obj.size() != 1 or obj.__proxy__.size() != 1:
        raise AssertionError(("after delete", obj.size(), obj.__proxy__.size()))
    return "ok"
t("descriptor_attribute_error_propagates", descriptor_attribute_error_propagates)

# 32) 用户方法体内部嵌套 mixin 缺失属于用户异常，不得回退外层 Java 回调（冷/热缓存）
def mixin_nested_missing_not_fallback():
    ArrayList = JavaClass("java.util.ArrayList")
    for warm in (True, False):
        class Mix:
            def helper(self):
                return 7
        class Base(Mix, ArrayList, metaclass=JavaProxyMeta):
            pass
        class Leaf(Base):
            def size(self):
                return super().helper() + 10
        old = Leaf()
        old.add("row")
        if warm and (old.size() != 17 or old.__proxy__.size() != 17):
            raise AssertionError(("warm", old.size(), old.__proxy__.size()))
        saved = Mix.__dict__["helper"]
        del Mix.helper
        try:
            def expect_nested_error(obj, label):
                try:
                    obj.size()
                except BaseException as exc:
                    if "helper" not in str(exc):
                        raise AssertionError(("python wrong error", label,
                                              type(exc).__name__, str(exc)[:160]))
                else:
                    raise AssertionError(("python nested missing swallowed", label))
                try:
                    value = obj.__proxy__.size()
                except BaseException as exc:
                    if "helper" not in str(exc):
                        raise AssertionError(("java wrong error", label,
                                              type(exc).__name__, str(exc)[:160]))
                else:
                    raise AssertionError(("java nested missing fell back", label, value))

            # 先测旧实例：此时不创建新实例，避免 Leaf() 触发签名刷新把
            # _proxy_methods_version 递增并让原本要验证的暖缓存失效。
            version_before = Leaf._proxy_methods_version
            expect_nested_error(old, ("old", warm))
            if Leaf._proxy_methods_version != version_before:
                raise AssertionError(("unexpected refresh before new instance", warm,
                                      version_before, Leaf._proxy_methods_version))
            new = Leaf()
            new.add("row")
            expect_nested_error(new, ("new", warm))
            if Leaf._proxy_methods_version == version_before:
                raise AssertionError(("new instance did not refresh mixin snapshot", warm,
                                      version_before, Leaf._proxy_methods_version))
        finally:
            Mix.helper = saved
        if old.size() != 17 or old.__proxy__.size() != 17:
            raise AssertionError(("restored", warm, old.size(), old.__proxy__.size()))
    return "ok"
t("mixin_nested_missing_not_fallback", mixin_nested_missing_not_fallback)

# 33) mixin 方法赋值为 None：属性存在但不可调用，不能当作删除回退 Java 父类
def mixin_none_not_deleted():
    ArrayList = JavaClass("java.util.ArrayList")
    for warm in (True, False):
        class Mix:
            def size(self):
                return 7
        class Base(Mix, ArrayList, metaclass=JavaProxyMeta):
            pass
        a = Base()
        a.add("row")
        if warm and (a.size() != 7 or a.__proxy__.size() != 7):
            raise AssertionError(("warm", a.size(), a.__proxy__.size()))
        saved = Mix.__dict__["size"]
        Mix.size = None
        try:
            if a.size is not None:
                raise AssertionError(("python attr not None", warm, a.size))
            try:
                a.size()
            except TypeError:
                pass
            else:
                raise AssertionError(("python None accepted or fell back", warm))
            try:
                value = a.__proxy__.size()
            except BaseException as exc:
                text = str(exc)
                if "not callable" not in text and "NoneType" not in text and "size" not in text:
                    raise AssertionError(("java wrong error", warm, text[:160]))
            else:
                raise AssertionError(("java fell back for None", warm, value))
        finally:
            Mix.size = saved
        if a.size() != 7 or a.__proxy__.size() != 7:
            raise AssertionError(("restored", warm, a.size(), a.__proxy__.size()))
    return "ok"
t("mixin_none_not_deleted", mixin_none_not_deleted)

# 34) void 回调的 Python 返回值一律忽略（Runnable.run 可以返回任意对象）
def void_callback_ignores_return_value():
    Runnable = JavaClass("java.lang.Runnable")
    Thread = JavaClass("java.lang.Thread")
    calls = []
    class IntReturn(Runnable, metaclass=JavaProxyMeta):
        def run(self):
            calls.append("int")
            return 42
    Thread(IntReturn()).run()
    if calls != ["int"]:
        raise AssertionError(("int run not executed", calls))
    class ClassReturn(Runnable, metaclass=JavaProxyMeta):
        def run(self):
            calls.append("class")
            return ClassReturn
    Thread(ClassReturn()).run()
    if calls != ["int", "class"]:
        raise AssertionError(("class run not executed", calls))
    return "ok"
t("void_callback_ignores_return_value", void_callback_ignores_return_value)

# 35) 代理类本身把方法改成不可调用属性：Java 回调必须报错并带消息，不能降级成默认值
def noncallable_proxy_method_reports_error():
    ArrayList = JavaClass("java.util.ArrayList")
    class MyList(ArrayList, metaclass=JavaProxyMeta):
        def size(self):
            return 7
    a = MyList()
    a.add("row")
    if a.size() != 7 or a.__proxy__.size() != 7:
        raise AssertionError(("initial", a.size(), a.__proxy__.size()))
    MyList.size = 42
    try:
        try:
            value = a.__proxy__.size()
        except BaseException as exc:
            text = str(exc)
            if "not callable" not in text and "size" not in text:
                raise AssertionError(("lost error message", text[:160]))
        else:
            raise AssertionError(("non-callable silently returned", value))
    finally:
        del MyList.size
    if a.size() != 1 or a.__proxy__.size() != 1:
        raise AssertionError(("after delete", a.size(), a.__proxy__.size()))
    return "ok"
t("noncallable_proxy_method_reports_error", noncallable_proxy_method_reports_error)

summary = {"total": len(R), "passed": sum(1 for r in R if r["ok"]),
           "failed": sum(1 for r in R if not r["ok"]), "results": R}
open(_out, "w", encoding="utf-8").write(json.dumps(summary, ensure_ascii=False, indent=1))
print("ABUSE total=%d pass=%d fail=%d" % (len(R), summary["passed"], summary["failed"]))
