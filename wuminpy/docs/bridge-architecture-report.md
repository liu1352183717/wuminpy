# wuminpy Java↔Python 桥接框架梳理报告

> 用途：给后续优化提供一份「能直接下判断」的地图 —— 每一块为什么存在、是不是必须、现在值多少、再改能拿多少、改坏了会牵连谁。
> 编写时间：2026-12-02，对应提交 `c26896d`。
> 所有数字都来自真机实测（Redmi Note 7 Pro / Android 10 / API 29 / arm64-v8a / 骁龙 675），
> **测量前必须先关掉注入钩子**（见 §7.1，否则数字会整体放大 10~37 倍）。

---

## 0. 一句话结论

正向调用（Python → Java）已经从 **4.3~12 µs 压到 0.84~3.9 µs**，其中高频的「调方法/读字段」已经贴到物理地板附近（1~2 µs）；
回调（Java → Python）从 **8.87 µs 降到 5.7~6.0 µs**，剩下的约 5.9 µs 里有 **2.9 µs 在 native 之外**（Java 侧派发 + 字符串通道），要再砍必须改 ABI。

**当前基线（µs/call）**

| 用例 | 发布版 2.6.4 | 本轮优化开始 | 现在 | 相对起点 |
|---|---|---|---|---|
| 空静态调用 | 5.40 | 4.29 | **1.24** | −71% |
| 静态带 2 个 int | 12.03 | 4.62 | **1.00** | −78% |
| 静态 float | — | 4.26 | **0.94** | −78% |
| 实例无参 | 9.17 | 3.90 | **1.51** | −61% |
| 实例带串 | — | 5.15 | **2.03** | −61% |
| 静态字段读 | — | 7.42 | **0.84** | −89% |
| `list.add(int)` | — | 5.03 | **2.03** | −60% |
| 返回 Java 对象 | — | 10.26 | **2.79** | −73% |
| 构造对象 | 6.90 | 11.57 | **3.20** | −72% |
| 构造 + 串参数 | — | 12.00 | **3.79** | −68% |
| **Java→Python 回调** | — | **8.87** | **5.7~6.0** | −33% |

参照系：一次已挂载 `TextView.setText` 约 **127 µs**，新建 `TextView`+setText 约 **3.46 ms**。
也就是说桥接开销现在只占一次普通 UI 操作的 **1% 以下**。

---

## 1. 框架总览

### 1.1 三层结构

```
┌─────────────────────────────── Python（用户脚本） ───────────────────────────────┐
│  JavaClass("java.lang.StringBuilder")  →  JavaClazz（元类）                      │
│  JavaObject（实例包装，ref 存槽位）                                              │
│  属性访问：__getattr__ / 类字典里的绑定对象 / 静态字段描述符                      │
└───────────────────────────────────┬──────────────────────────────────────────────┘
                                    │ Cython 模块 wumin.bridge（内建，编进 .so）
┌───────────────────────────────────▼──────────────────────────────────────────────┐
│  C++ 层：python_module.cpp（Python 方法表 + 回调入口）                            │
│    ├─ bound_call.cpp     绑定式可调用对象 _JavaMethod / _JavaCtor                │
│    ├─ fast_invoke.cpp    缓存 Entry、参数编组、JNI 派发、GIL 策略                │
│    ├─ type_converter.cpp Java ↔ Python 值转换（含 wrapHolder）                  │
│    ├─ jni_ref.cpp        _JniObject：持有 global ref 的原生对象                  │
│    ├─ common.cpp         env 管理、类查找缓存、计时                             │
│    ├─ method_resolver.cpp/exception_handler.cpp  方法解析与异常翻译             │
│    └─ object_registry.cpp 字符串句柄注册表（历史路径，现主要用于代理对象）        │
└───────────────────────────────────┬──────────────────────────────────────────────┘
                                    │ JNI（同进程，无 Binder、无序列化）
┌───────────────────────────────────▼──────────────────────────────────────────────┐
│  Java 层：python-bridge/                                                          │
│    ├─ PythonSubclassFactory  动态代理生成 + 回调入口 callPythonMethod            │
│    ├─ FixedMethodMatcher     方法匹配辅助                                        │
│    ├─ BatchInvoker           批量调用（保留但通用场景不划算）                     │
│    ├─ ProcessInfo            进程判定（回调异常策略用）                          │
│    └─ PythonRunner/PythonScriptService/ScriptProcessPool  脚本进程与槽位         │
└──────────────────────────────────────────────────────────────────────────────────┘
```

规模：C++ 约 8.4k 行（`python/src/main/c/*.cpp|h`，不含 Cython 生成的 `wumin/*.c`），Cython 源约 1.3k 行，Java 桥约 2k 行（不含 AgentTools 等业务文件）。

### 1.2 一次正向调用的完整旅程

以 `Math.max(1, 2)` 为例：

1. **属性解析**：`Math` 是 `JavaClazz` 实例；`Math.max` 在类字典里已有 `_JavaMethod`（第一次访问时由 `bridge.py` 的 `JavaClass.__getattr__` 创建并记住）。
2. **调用**：`_JavaMethod.__call__` → `bound_call.cpp` 的 `bc_call`。
3. **快路径判定**：算出参数类型签名 `kinds[]`（`II`），与对象里缓存的一致 → 直接复用 `FastInvoke::Entry*`。
4. **取类**：`Entry` 里已存 `jclass`（全局引用），不再 FindClass。
5. **编组参数**：`JArgs`（<=8 个参数走栈上 `jvalue inline_buf[8]`，不建 vector）→ `buildArgsPy` 逐参写值。
6. **GIL**：白名单方法（`java.lang.Math` 等纯函数）用 `tls_hold_gil` 保住 GIL；其他方法 `PyEval_SaveThread` 释放。
7. **JNI 派发**：`CallStaticIntMethodA`（ART 内部 ~150~400 ns，不可压缩）。
8. **返回**：基本类型直接 `PyLong_FromLong`；`String` 走 `entry.retIsString` 快路径（不嗅探类型）；其他对象包装成 `JavaObject`。

### 1.3 一次回调的完整旅程

以 Python 实现 `Runnable`、`thread.run()` 为例：

```
Python: th.run()  ──(正向调用，1.5 µs)──▶  Java Thread.run()
Thread.run()  ──▶  ProxyBuilder 生成的子类  ──▶  InvocationHandler.invoke
             ──▶  PythonSubclassFactory.callPythonMethod(pyRef, "run", args, method)  [JNI]
             ──▶  ① 取对象：ref 弱引用缓存 → 未命中才调 wumin.proxy.get_python_object
                  ② 取函数：PyDict 两级缓存（类型 → 方法名）
                  ③ 参数：Object[] → PyTuple
                  ④ PyGILState_Ensure
                  ⑤ 调用 Python 函数（经 proxy.py 的 _wrap_with_error_handling 闭包）
                  ⑥ 返回值 → Java
             ──▶  返回给 Thread.run()
```

### 1.4 对象与生命周期的三种形态

| 形态 | 载体 | 谁释放 | 用在哪 |
|---|---|---|---|
| **原生持有者** `_JniObject` | global ref + 惰性类名 | Python 引用计数归零时 `DeleteGlobalRef` | 绝大多数 Java 对象（`toPython` / 构造 / 字段读） |
| **字符串句柄** `OBJREF:类名@指针` | `ObjectRegistry` 表项 | 脚本结束或 `release_object()` | 历史路径；**代理对象仍用它**（`PYREF:`，Python 侧按 script_id 分表） |
| **代理对象** | Java 侧 `ProxyBuilder` 子类 + Python 侧实例 | 两边各自的 GC | Python 实现 Java 接口 |

---

## 2. 逐组件：为什么存在 / 是不是必须 / 当前成本 / 还能怎么优化

### 2.1 JNIEnvManager（`common.cpp`）

- **为什么**：JNI 调用必须有 `JNIEnv*`，而它只在当前线程有效；Python 线程、Java 回调线程、脚本线程都需要。
- **现状**：线程局部 `tls_env` 快路径（一次 TLS 读，~10 ns），未命中才 `AttachCurrentThread`。
- **是不是必须**：必须。没有它无法跨线程调用。
- **还能优化**：基本没有。已是一次指针读。
- **影响面**：任何拿 env 的地方都依赖它；改它会全链路崩。

### 2.2 类查找缓存（`findClassWithAppLoader`）

- **为什么**：`FindClass` 在非引导类加载器下找不到 app 自己的类（尤其是代理子类、`wumin.*`），所以必须先 `FindClass` 再退回 `ClassLoader.loadClass`——这条兜底路径一次要 ~2~3 µs。
- **现状**：`(点号类名) → global jclass` 的进程级缓存，上限 2048；上面再叠一层「线程局部一格」缓存（长度比较 + memcmp，命中 ~20 ns），并提供 `releaseClassCache()` 用 epoch 让 TLS 失效。
- **是不是必须**：必须。删掉会回到每次调用都走 ClassLoader。
- **还能优化**：已经接近极限。真要再快，只能把「类名 → jclass」的查表整个省掉（利用 `Entry` 里已存的 jclass）。
- **影响面**：`FastInvoke`、字段路径、构造路径、`jni_ref` 都依赖；`releaseClassCache` 在类加载器变化时才需要调（目前无人调用，属安全网）。

### 2.3 FastInvoke 双 key 缓存（`fast_invoke.cpp`）

- **为什么**：每次调用都要把 `(类名, 方法名, 参数类型)` 解析成 `jmethodID`。`GetMethodID` 单次几十纳秒到几百纳秒，外加拼 key，累起来比 JNI 调用本身还贵。
- **现状**：进程级 `unordered_map`，两套 key：
  - `#B:` 结尾 = 参数已经是装箱后的 `jobject[]`；
  - `#P:` 结尾 = 参数还是 `PyObject`，**免装箱路径**直接用 Python 值写 `jvalue`。
  历史上只有 `#B:` 会被建立，`#P:` 是死代码；现在 `lookup()` 解析成功时按真实参数一并 `emplace` `#P:`，两条都活。
- **是不是必须**：必须。否则每次调用都要反射解析。
- **还能优化**：
  - `Entry` 以 `const Entry*` 返回（依赖 `g_cache` 只增不删），已经避免了拷贝；
  - **剩余成本**：`bound_call` 已经绕开了 key 拼装，但**没有绑定对象**的调用（`javabridge.call_static` 直调、`get_field` 等）仍然每次拼 key。若把「默认路径」也改成绑定式（例如 `JavaClass.method` 一律返回 `_JavaMethod`），可再省 ~0.3~0.5 µs。
- **影响面**：`Entry` 结构被 `bound_call`、字段路径、批量路径共用，改字段要全改。缓存永不清理，属有意设计（内存换速度）；`FastInvoke::clear()` 无人调用。

### 2.4 绑定式可调用对象（`bound_call.cpp`）

- **为什么**：Python 侧原来每次属性访问都新建闭包（`def method(*args): return javabridge.call_static(...)`），一次调用要在 Python 里走一层闭包 + 关键字参数 + `_convert_args` + `list()`，实测 ~2.6 µs，比 C 层还贵。
- **现状**：`_JavaMethod`（`bc_call`，`tp_call` 实现）和 `_JavaCtor`（`ctor_call`）。绑定一次，之后每次调用只做「签名比对 + 编组 + 派发」。
  - 实例绑定**不额外建 global ref**，只 `Py_INCREF` 原引用对象；`release_object` 之后调用会如实报 `LookupError`（保住 `suite_edge.use_after_release` 的语义）。
  - 参数含 Java 对象、或 `#P:` 冷缓存时退回 `fallbackDispatch`（调旧的 `javabridge.call_static/call_instance`），保证首次调用一定成功。
- **是不是必须**：不是「必须」，但这是本轮最大的一笔收益（调用类 −55~62%）。
- **还能优化**：
  - `kinds[]` 比对是逐字节循环，参数多时可换成一次 8 字节比较（收益 ~10~20 ns，不值）；
  - `bc_call` 每次 `PyArg` 解析、`PyTuple` 取值仍有 ~100 ns 级开销；
  - **真正的下一跳**：把 `_JniObject` 和 `_JavaMethod` 合并（让对象本身携带方法表），消除「先取属性再调用」两步。
- **影响面**：`bridge.py` 的 `JavaClass.__getattr__` / `JavaObject.__getattr__` 必须返回同一形状；`test_bridge_behavior.py` 的 mock 需要实现 `bind_static` / `bind_instance` / `bind_ctor`；MCP 的 `java_call` 会碰到 `_JavaMethod` 的 `repr`。

### 2.5 字段路径（`python_module.cpp` 的 `py_get_field` / `py_set_field`）

- **为什么**：`JavaClass.PI`、`obj.size` 这类读写非常常见。
- **历史问题**：①每次都 `GetFieldID`/`GetStaticFieldID`；②每次 `NewStringUTF(字段名)`；③反射 `Field.get()` 约 1.5 µs；④每次都 `currentScriptId()`。
- **现状**（三层递进）：
  1. 反射元数据缓存（`(类名#字段名) → Field/ID`）→ 7.42 → 2.16 µs；
  2. 类型化 `jfieldID`（`Field.getType()` 推 JNI 签名）→ 2.16 → 1.20 µs；
  3. 命中缓存后直接 `GetStaticXxxField`/`GetXxxField`，把 `NewStringUTF` 与局部引用整个跳过 → **1.78 µs**（含 Python 侧属性查找）。
  4. 描述符从 Python 类换成 C 类型（`tp_descr_get` 直进 C） → **0.84 µs**。
- **是不是必须**：必须，字段读写无法用方法调用替代（语义不同）。
- **还能优化**：Python 侧那块已经拿掉了 —— 静态字段改成描述符（消掉「未命中 → 造 AttributeError」的 3.2 µs），描述符本身又下沉到 C（`wumin.bridge._JavaStaticField` 的 `tp_descr_get`），实测 5.78 → 1.78 → **0.84 µs**。剩下的 0.84 µs 已接近「一次 JNI 字段读 + 一次 Python 对象构造」的物理成本。
- **影响面**：字段缓存键含「运行时类名」（实例字段），代理子类的类名与父类不同 → 缓存会各存一份（正确但略占内存）；`py_set_field` 也走同一套，改格式串要一起改。

### 2.6 构造路径（`_JavaCtor` + `_ctor_wrap`）

- **为什么**：`JavaClass("java.lang.StringBuilder")()` 是最常见的操作之一，原来要「元类 `__call__` → Python 帧 → C 构造 → 再包成 JavaObject」三段。
- **现状**：`_ctor_wrap(cls, args)` 一次进 C：解析构造器 + 调 `NewObjectA` + 直接包成 `JavaObject`。**但外层那层 Python `__call__` 帧保留着**——因为 `PyCFunction` 不是描述符，直接挂成 `JavaClass.__call__` 拿不到类对象（真机报 `AttributeError: module 'javabridge' has no attribute 'class_name'`）。
- **是不是必须**：不是必须，但构造是 3.2 µs 里的主要场景。
- **还能优化**：真要把这层帧也省掉，得做成 C 类型并实现 `tp_call`（即 `JavaClass` 本身也用 C 类型）。收益 ~1.5 µs（构造 3.2 → ~1.7），代价是要重做元类的 `__getattr__` / `_load_members` / `__setattr__` 语义，属大改。
- **影响面**：`bridge.py` 的 `JavaClass.__call__` 与 mock 的 `_ctor_wrap`；`ctor_string` 路径还要过 `pyUnicodeToJString`。

### 2.7 参数编组（`JArgs` + `buildArgsPy`）

- **为什么**：JNI 调用要么传 `jvalue[]`，要么传 `jobjectArray`。前者不需要 Java 侧装箱，快得多。
- **现状**：`struct JArgs { jvalue inline_buf[8]; std::vector<jvalue> heap; jvalue *p; }`——8 个参数以内零堆分配；`PyUnicode_2BYTE_KIND` 直接 `NewString`（零拷贝），1 字节 kind 走栈缓冲逐字节扩展；只有 UCS4 才退回 `AsUTF16String`。
- **是不是必须**：必须。
- **还能优化**：字符串参数剩余 ~0.5 µs 几乎全是 ART `NewString` 的真实分配（要建 Java String 对象），除非改 API（例如复用 `StringBuilder`），否则压不动。
- **影响面**：`buildArgsPy` / `buildArgsBoxed` 是两个入口，签名与 `tryCall*` 一一对应，改一个要改六个。

### 2.8 返回值转换（`toPython` / `retIsString` / `wrapHolder`）

- **为什么**：Java 返回值要变成 Python 值；对象还要能被继续调用。
- **历史问题**：①每个对象都调 `Class.getName()`（~1.2 µs）判类型；②每个对象都 `PyImport_ImportModule("wumin.bridge")`；③每个对象都问一次「这是不是代理对象」（一次 Java 静态方法调用）。
- **现状**：
  - `Entry.retIsString`：描述方法时就知道返回是 `String`，直接吃快路径，不做类型嗅探；
  - `toPython` 先用 `IsSameObject` 做身份比较（字符串 / 装箱类），数组才调 `Class` 方法且方法 ID 已缓存；
  - `g_proxyUsed` 开关：本进程没创建过 Python 子类代理时，`toJava` 完全不去问 Java 侧；
  - `wrapHolder` 统一了「包装成 JavaObject」的两条路径（构造函数 vs 返回值）。
- **是不是必须**：必须。
- **还能优化**：`toPython` 每次仍会 `GetObjectClass`（~50 ns）+ 判空；对象路径剩余的大头是 `wrapHolder` 里的槽位写 + `tp_alloc`（约 0.35 µs），已接近 Python 对象分配的物理成本。
- **影响面**：`retIsString` 只在 `describe()` 里赋值，绑定对象与直调路径共用；`g_proxyUsed` 一旦置真就永久为真（保守正确，但会让代理进程一直走慢路径一小段）。

### 2.9 对象持有者 `_JniObject`（`jni_ref.cpp`）与 `ObjectRegistry`

- **为什么有 `_JniObject`**：原来对象全靠字符串句柄 `OBJREF:类名@指针`，每次 `store`/`get` 都要拼串、哈希、加锁、读时钟、写日志，包装一个对象要 1.5 µs 以上；而且句柄会随脚本结束才批量释放。
- **现状**：`_JniObject` 持有一个 global ref + 惰性缓存的类名，`tp_dealloc` 时 `DeleteGlobalRef`——生命周期交给 Python 引用计数。`resolveRef()` 同时认原生持有者和字符串句柄，所以新旧并存。
- **`ObjectRegistry` 还需要吗？** 需要，但**范围缩小了**：现在主要用于 ①代理对象的 `PYREF:` 字符串（Python 侧按 script_id 分表，跨进程/跨脚本要隔离）；②兼容历史脚本里残留的 `OBJREF:` 字符串。
- **还能优化**：
  - 注册表淘汰策略事实上**从不生效**（只淘汰 WEAK 条目，而没人创建 WEAK；现已加 `hasWeakEntries_` 短路，避免每次 store 全表扫描 + 报错刷屏）；
  - 长远可以彻底删掉 `OBJREF:` 形态，让 `_JniObject` 成为唯一载体 —— 但代理对象那块要一起改。
- **影响面**：`release_object` 的语义（释放后必须报 `LookupError`）由 `JniRef::invalidate` 保证；MCP 的 `java_call` 依赖 `ref` 的 `repr` 是 `OBJREF:...`（有测试断言）；`py_release_object` 收到 `_JniObject` 时不能 DECREF（否则双重释放）。

### 2.10 GIL 策略（`common.h` 的 `ScopedRelease` / `tls_hold_gil`）

- **为什么**：进 Java 时释放 GIL，别的 Python 线程才能跑；不释放则 Java 若等另一条线程（`join`、`Future.get`）就互锁。
- **成本**：`PyEval_SaveThread` + `RestoreThread` 一次往返实测 **890 ns**，占快调用的三到五成。
- **现状**：默认释放；对「纯函数」白名单（`Math`/`StrictMath`/装箱类/`String`/`System`/`Objects`/`Number` 的方法，且参数全为基本类型或 `String`）+ 方法级白名单（`SystemClock.elapsedRealtime` 等）改成**保住 GIL**。实测 `Math.max` 1.91 → 1.06 µs。另有 `set_gil_release(bool)` 全局开关（诊断用）。
- **是不是必须**：必须保留默认释放。死锁是永久挂起，任何「上次很快所以这次也别释放」的自适应启发式都不可靠。
- **还能优化**：扩大白名单（例如 `StringBuilder` 的纯追加、`ArrayList` 的 `add(E)` 且参数是基础类型）。风险在于「白名单方法内部可能回调进 Python」——`String.format`、集合排序、`synchronized` 方法都不能进。
- **影响面**：白名单判定依赖 `describe()` 里的 `paramClasses` 与 `Method.getDeclaringClass()`（冷路径才知道），改判定条件要同时看 `isGilSafeClass` 与 `isGilSafeMethod`。

### 2.11 局部引用帧（`PushLocalFrame`）

- **为什么**：JNI 局部引用默认只在 native 方法返回时释放；引擎线程常驻，不主动释放就会**无限累积**。
- **踩过的坑**：`buildArgsBoxed` 里 `GetObjectArrayElement` 拿到的引用、`toJava` 为字符串新建的 `jstring`，原来都不释放 → 实测「塞 4 万个 Java 元素后，一次调用的返回转换从 4.1 µs 涨到 97 µs」。
- **现状**：6 个 `tryCall*`/`tryNewInstance*` 入口套 `PushLocalFrame(32)`，失败路径显式 `PopLocalFrame(nullptr)`，构造用 `*out = PopLocalFrame(obj)` 把返回值搬出帧。
- **是不是必须**：必须。这条不修会让程序「越跑越慢」且无法回收。
- **还能优化**：帧容量 32 对参数很多的调用可能不够（会退化成溢出警告），可以按 `nargs` 动态算。
- **影响面**：`PopLocalFrame` 的返回值必须是即将逃出帧的那个对象；改动容易造成「返回了已被弹出的局部引用」。

### 2.12 回调路径（`PythonSubclassFactory` + `callPythonMethod`）

拆解（优化后，ns/次）：

| 段 | 成本 | 能不能再降 |
|---|---|---|
| ref 找 Python 对象 | 1217 | 若 `pyRef` 改 `jlong` 句柄，可降到 ~50 |
| func 找被调函数 | 501 | 已用 PyDict 两级缓存；还能用「方法索引」直接定位 |
| args 参数转换 | 331 | 空参数时仍要建元组；可变参数场景是大头 |
| call 执行 Python | 847 | 里面是 `proxy.py` 的 `_wrap_with_error_handling` 闭包 + 用户函数 |
| conv 返回值转换 | 225 | 已很快 |
| gil 取 GIL | 814 | `PyGILState_Ensure` 的物理成本，除非改「常驻附加」模型 |
| **native 内合计** | **3935** | |
| **墙钟** | **5700~6000** | 差的 2.9 µs 在 Java 侧：handler 派发、`ProxyBuilder` 子类、两次 `GetStringUTFChars`、JNI 进出 |

- **是不是必须**：必须（Java 回调 Python 只能这么走）。
- **还能优化**（按性价比）：
  ~~`callPythonMethod` 加 `@FastNative`~~ —— 实测 4 轮中位数 6.01 → 5.71 µs（−5%，落在噪声内），且 FastNative 要求「线程不在 native 状态、不得阻塞」而本方法会分配对象并回调 Python。**已放弃**，见 `docs/java-py-bridge.md` 8.6.1。
  2. `pyRef`/`methodName` 从 `jstring` 换 `jlong` 句柄 + 方法 id —— 省掉两次 `GetStringUTFChars`、`PyUnicode_FromString`、字符串键查找，估计 **−2 µs**。代价：Java handler 与 C 签名一起改，且要处理好「句柄与代理同生命周期」，做错就是悬垂指针。
  3. 去掉 `proxy.py` 的 `_wrap_with_error_handling` 那层闭包（改用 C 包装，或只在 debug 时包）—— 估计 −0.4 µs，代价是异常语义要重新设计。
- **影响面**：异常处理策略是「按进程 + 是否有 Python 栈帧」三档（脚本进程直接抛出让它崩、主进程有 Python 栈帧抛回 Python、主进程无栈帧记日志降级），改动会牵连 `CrashHandler`、`ScriptProcessPool` 的槽位回收、`verify.py` 的 `script_crash_isolated` 用例。

### 2.13 异常路径

| 方向 | 实现 | 注意 |
|---|---|---|
| Java → Python | `PythonExceptionConverter::convertAndThrowJavaException` | 必须 `PyErr_Fetch` 后**清空**，否则下一次调用会带着残留异常 |
| Python → Java | `JavaExceptionConverter` 把 `Throwable` 转成 Python 异常 | 类名要能映射到 `wumin.javaerror` 的层级 |
| 回调内 Python 异常 | 按进程 + 栈帧三档 | 早期版本一律 rethrow，导致脚本进程被 `CrashHandler` 直接 SIGKILL（看起来像死锁） |

### 2.14 脚本进程与槽位（`ScriptProcessPool` / `PythonScriptService`）

- 这一块不在「桥接 API」里，但**它决定了桥接的可观测表现**：池子 5 个槽位，任一泄漏都会让后续所有脚本（含触发器、UI 脚本）排队不执行——用户看到的就是「桥接卡住」。
- 已修的两个真 bug：①`PythonRunner.stopNativeScript` 抛 `UnsatisfiedLinkError` 导致槽位永不归还（`onDeactivate` 整个事务失败）；②`onActivate` 早于 `onStartCommand` 1 ms 时 `launchScript` 直接 return，之后再无第二次调用（已加 `mPendingLaunch`）。
- 排查建议：先看 `script_pool status` 的 `busy`，再看 logcat 有没有 `SIG: 9`。

### 2.15 批量调用 `BatchInvoker`（负结果，保留）

- 设计：一次 JNI 把 N 个调用打包成 `Object[]` 交给 Java 侧解析执行。
- 实测：`Math.max` 逐个 5.18 µs，批量 n=2000 反而 **7.36 µs/次**（每项 14 次 JNI 编组约 6 µs，把省下的穿越全吃掉）。
- **保留理由**：只有当单个 Java 操作本身 > 2 µs（例如 `Bitmap` 处理、`View` 操作）时批量才有意义；作为可选 API 留着，不默认使用。

---

## 3. 必要性判断表

| 组件 | 是否必须 | 删掉/关掉会怎样 |
|---|---|---|
| JNIEnvManager | **必须** | 跨线程调用直接崩 |
| 类查找缓存 + TLS 一格 | 必须 | 每次调用多 2~3 µs（ClassLoader 兜底） |
| FastInvoke `#B:`/`#P:` 缓存 | 必须 | 每次反射解析方法，退回 12 µs 级 |
| 绑定式可调用对象 | 强烈建议 | 调用类回到 3.9~5.2 µs（Python 包装层） |
| 字段类型化 + 描述符 | 强烈建议 | 字段读回到 7.4 µs |
| `_JavaCtor` + `_ctor_wrap` | 建议 | 构造回到 4.7 µs |
| `_JniObject` 原生持有者 | 强烈建议 | 对象返回/构造回到 10~12 µs，且 global ref 泄漏 |
| GIL 白名单 | 建议（可关） | 纯函数调用慢 45~60% |
| 局部引用帧 | **必须** | 越跑越慢，最终单次 100 µs 级 |
| 回调两级缓存 + 弱引用 | 建议 | 回调回到 8.9 µs |
| `ObjectRegistry` 字符串句柄 | 部分必须 | 代理对象仍需要；若删 `OBJREF:` 需同步改 `release_object` 语义与 MCP 断言 |
| `BatchInvoker` | 可选 | 通用场景本来就不划算 |

---

## 4. 还能优化：按性价比排序

| # | 项目 | 预计收益 | 改动面 | 风险 |
|---|---|---|---|---|
| 1 | 回调 ABI：`pyRef`→`jlong`、方法名→id | **−2 µs**（5.9 → 3.9） | Java handler + C 签名 + 生命周期 | 中（悬垂指针） |
| 2 | ~~`callPythonMethod` 加 `@FastNative`~~（已实测，收益在噪声内且有限制，**不做**） | −0.2~0.3 µs（不显著） | 一行注解 | 中（GC/JNI 状态） |
| 3 | ~~静态字段描述符改 C 类型~~（已完成） | 1.78 → **0.84 µs** | `python_module.cpp` + `bridge.py` | 低 |
| 4 | 默认调用路径也走绑定对象（去掉未绑定调用的 key 拼装） | −0.3~0.5 µs/次 | `python_module.cpp` 的 `py_call_*` | 中（要兼容直调 API） |
| 5 | `JavaClass` 本身改成 C 类型（省掉 `__call__` 那层 Python 帧） | 构造 3.2 → ~1.7 µs | 元类整体重写 | **高** |
| 6 | 去掉 `proxy.py` 的异常包装闭包 | 回调 −0.4 µs | 异常语义 | 中 |
| 7 | 扩大 GIL 白名单（StringBuilder/集合的纯基础类型方法） | 相关调用 −0.9 µs | 白名单表 | 中（漏判会死锁） |
| 8 | 帧容量按 `nargs` 动态分配 | 参数很多时不退化 | `fast_invoke.cpp` | 低 |
| 9 | 代理回调的参数转换批量取（`GetObjectArrayRegion`） | 多参回调 −0.1~0.2 µs | 回调路径 | 低 |

**不建议再做的**：

- 正向调用再抠 100 ns 级：一次 UI 操作 100 µs 起，边际收益接近 0。
- 通用批量 API 优化：已经证明不划算。
- 换运行时（GraalPy 在 Android 不可用）、`@FastNative` 用于正向调用（方向不对，只对 Java→native 有效）。

---

## 5. 改动影响面矩阵

| 你要是改… | 会牵连 |
|---|---|
| `Entry` 结构 | `bound_call.cpp`（缓存 `Entry*`）、字段路径、批量路径、`fast_invoke.cpp` 全部 `tryCall*` |
| `toPython` / `wrapHolder` | `jni_ref`（`_JniObject`）、`bridge.py`（`ref` 槽位）、MCP `java_call` 的 `ref` 序列化断言 |
| `bridge.py` 的 `JavaObject` 形状 | `test_bridge_behavior.py` 的 mock、`_load_members`、`__setattr__`/`__getattr__` 守卫、`proxy.py` 的 `_wrap_with_error_handling` |
| `JavaClass.__call__` / `_ctor_wrap` | 构造探针、mock 的 `_ctor_wrap`、`bridge.py` 的 `_memo_static` / `_JavaMethod` 返回形状 |
| 回调签名（`callPythonMethod`） | `PythonSubclassFactory` 的 handler、`proxy.py` 的 ref 格式、`verify.py` 的崩溃隔离用例 |
| 异常策略 | `CrashHandler`、`ScriptProcessPool` 回收、`suite_brutal` 的 `wrong_signature`/`systemexit_in_override` |
| `ObjectRegistry` | `release_object` 语义、代理对象 `PYREF:`、`suite_edge.use_after_release` |
| GIL 策略 | 所有并发场景；漏判白名单会造成**不可复现的死锁**（比崩溃难查） |
| 脚本进程/池 | 触发器、UI 脚本、MCP 的 `python_run`，以及验证脚本自己的常驻会话 |

---

## 6. 已知坑清单（症状 → 原因 → 修法）

1. **`GetStringUTFChars` 之后忘了 `Release`**：内存泄漏，长跑后 OOM。
2. **局部引用累积**：单次调用从 4 µs 涨到 97 µs（`buildArgsBoxed`/`toJava`），修法是 `PushLocalFrame`。
3. **`PyErr_Format` 用中文字符串**：真机直接报 `expects an ASCII-encoded format string` 并吞掉真正的错误；中文只能用 `PyErr_SetString`。
4. **槽位化只改 Python 侧**：C 侧 `makeJavaObjectFast` 仍往 `__dict__` 写 `ref`，于是 `s.ref` 读到未赋值的槽 → `__getattr__` → `_load_members` → 再读 `self.ref` → 无限递归，表现为引擎卡死 30 s（连 `repr` 都不返回）。两条包装路径必须统一。
5. **`use_super` 与槽位同名**：类属性与槽位冲突，读未赋值的槽抛 `AttributeError`。
6. **`PyCFunction` 挂成 `JavaClass.__call__`**：拿不到类对象（`PyCFunction` 不是描述符），报 `module 'javabridge' has no attribute 'class_name'`。保留那层 Python 帧是有原因的。
7. **`PyObject_CallMethod(descr, "__set__", ...)`**：格式串解析 + 重新查 `__set__`，比缓存 setter 慢近一倍。
8. **回调里 raise → 进程 SIGKILL**：`CallPythonMethod` 把异常 rethrow 回「不存在的调用方」，`CrashHandler` 直接 `killProcess`。现在按进程维度分档。
9. **`ObjectRegistry` 淘汰从不生效**：只淘汰 WEAK 条目而无人创建 WEAK，导致 `store` 每次全表扫描 + 报错刷屏。
10. **`stopNativeScript` 抛 `UnsatisfiedLinkError`**：脚本池槽位永不归还，攒满 5 个后一切脚本任务卡住。
11. **`onActivate`/`onStartCommand` 竞态**：`run_id` 有值但脚本永不执行（`mPendingLaunch` 修复）。
12. **`fields` 缓存写在实例字典上**：每个新对象首次访问属性都全量反射一次（已加类属性默认值 + 惰性）。

---

## 7. 测量方法

### 7.1 前置：关掉注入钩子（否则数字不可信）

本机实测同一 `.so` 在 LSPosed 注入下会慢 **10~37 倍**（`static_int2` 4.59 µs → 104 µs）。措施：

```bash
adb shell su -c "magisk --denylist add com.wumin.wuminpy"
adb reboot
# 验证：进程映射里不应再有 lsposed/lspatch/xposed/frida/gadget
adb shell "su -c 'cat /proc/\$(pidof com.wumin.wuminpy)/maps'" | grep -cE "lsposed|lspatch|xposed|frida|gadget"
```

### 7.2 正向基线

```bash
cd wuminpy_src_v2.6.4/wuminpy/tests/bridge
python verify.py --mode bench        # 10 项微基准，热身 300 + 连跑 20000 取均值
python verify.py --mode fast         # 30 项功能验证（约 40 s）
python verify.py --mode full         # 32 项（含 brutal 与崩溃隔离，约 2 min）
python selftest.py                   # harness 自身的 10 项自检
```

### 7.3 分段插桩

```python
import javabridge as jb
jb.stats_reset();   ...跑一批调用...;  st = jb.stats_get()      # 正向：env/cls/key/lookup/marshal/jni/conv
jb.stats_cb_reset(); ...跑一批回调...; st = jb.stats_cb_get()    # 回调：ref/func/args/call/conv/gil
jb.set_gil_release(False)                                        # 对照：关掉 GIL 释放
```

插桩本身有 ~100 ns/取样点 的基准，读数字时要扣掉（短段尤其明显）。
`run_bench.py` 的 `measure()` 跑两遍只取第二遍，因为第一遍 ART/JIT 与内部缓存全是冷的。

### 7.4 结果可信度

- 同一设备 run-to-run 抖动可达 ±15%，结论至少要三次中位数。
- 引擎进程是**常驻**的，历次测量会互相污染；换 `.so` 后必须 `force-stop` 再启动。
- 真机 A/B 时只换 `jniLibs/arm64-v8a/libwuminpy.so`，Java 侧不变，才能把差异归因到原生代码。

---

## 8. 建议路线

**A. 停手（推荐给「脚本主要调 Java 干活」的用法）**
当前 1~2 µs 对一次 UI 操作（≥100 µs）是噪声。维护现有测试套件即可。

**B. 只做低风险两项**
① ~~静态字段描述符改 C 类型~~（已完成：字段 1.78 → 0.84 µs）；② ~~`callPythonMethod` 加 `@FastNative`~~（已实测：收益在噪声内，不做）。两者都已验完，结论见 §4 与 8.6.1。

**C. 回调 ABI 那一轮（给「Python 实现 Java 接口且被循环调用」的用法）**
`jlong` 句柄 + 方法 id，预计回调 6.8 → 4.8 µs；1000 元素 `Collections.sort` 从 6.8 ms 降到 4.8 ms。需要重新设计句柄生命周期，建议单独一个分支、配合 `suite_proxy` + `suite_brutal` 全绿再合并。

**D. 结构升级（大改，非必要不做）**
`JavaClass` / `JavaObject` 全部改成 C 类型，构造可到 ~1.7 µs、属性访问可到 ~0.8 µs，但要重写元类的属性解析、成员缓存与异常包装，回归面覆盖整个 `bridge.py` 语义。

---

## 附：关键文件索引

| 文件 | 职责 |
|---|---|
| `python/src/main/c/python_module.cpp` | Python 方法表（`call_static`/`call_instance`/`get_field`/`set_field`/`bind_*`/`_ctor_wrap`/`_wrap`）、回调入口 `callPythonMethod`、`isPythonCall`、插桩入口 |
| `python/src/main/c/bound_call.cpp` | `_JavaMethod`、`_JavaCtor` 的 `tp_call` 与 fallback |
| `python/src/main/c/fast_invoke.cpp` | `Entry` 缓存、`lookup`、参数编组、GIL 白名单、六个 `tryCall*` |
| `python/src/main/c/type_converter.cpp` | `toPython` / `toJava` / `wrapHolder` / 字符串快路径 |
| `python/src/main/c/jni_ref.cpp` | `_JniObject`（global ref 持有者） |
| `python/src/main/c/common.cpp` | env 管理、类查找缓存、`now_ns` |
| `python/src/main/c/object_registry.cpp` | 字符串句柄注册表（代理对象与历史兼容） |
| `python/src/main/cython/bridge.py` | `JavaClass`（元类）、`JavaObject`、`_StaticField`、`batch` |
| `python/src/main/cython/proxy.py` | `JavaProxyMeta`、`get_python_object`、`_get_script_id` |
| `python-bridge/src/main/java/com/wumin/python/PythonSubclassFactory.java` | 代理生成、回调派发、异常三档策略 |
| `python-bridge/src/main/java/com/wumin/python/BatchInvoker.java` | 批量调用（负结果保留） |
| `python-bridge/src/main/java/com/wumin/core/ProcessInfo.java` | 进程判定 |
| `python/src/main/java/com/wumin/python/PythonRunner.java` | 脚本执行与原生停止（槽位泄漏修复点） |
| `python/src/main/java/com/wumin/python/PythonScriptService.java` | 脚本服务（`mPendingLaunch` 竞态修复点） |
| `tests/bridge/verify.py` | 统一验证入口（fast/full/suite/bench + 崩溃隔离） |
| `tests/bridge/bench_code.py` | 10 项微基准的实现 |
