# Java 桥接层（python-bridge）

`libwuminpy.so` 在 Java 侧的对偶：Python 脚本通过 `javabridge` 调用这里的
静态方法，Java 侧的回调也经由这里回到 Python。

> 配套文档：
> - C++ 层见 [`python/src/main/c/BRIDGE.md`](../../../../python/src/main/c/BRIDGE.md)
> - 对外使用说明见 [`docs/java-py-bridge.md`](../../../../docs/java-py-bridge.md)

---

## 1. 类职责

包 `com.wumin.python` 是桥接核心，`com.wumin.ui` / `com.wumin.ui2` 是基于它
构建的 UI 宿主（不属于桥接核心，见 §5）。

| 类 | 行数 | 职责 |
|----|-----:|------|
| `PythonRunner` | 197 | Python VM 生命周期：加载 so、注入环境变量、`runFileNative`/`runModuleNative`、脚本中断与对象清理（全是 native 声明） |
| `MethodMatcher` | 206 | 反射重载解析：`findBestMethod` 按参数类型评分选重载、`calculateScore`、方法查找 LRU 缓存（512 条）。**只评分不改值** |
| `ArgumentConverter` | 173 | 实参转换：`convertArguments`/`convertArgument` 把实参转成形参类型（含可变参数打包、数组逐元素转换、数值窄化） |
| `TypeUtils` | 102 | 类型判定与基本类型映射：`isWrapperType`/`isNumericType`/`isWideningConversion`/`getInheritanceDepth`/`canConvertToCharArray`。被上面两个类共用，保证「评分认为能转」与「转换真能转」一致 |
| `NativeLibLoader` | 99 | native 库加载：按路径/库名加载、从 APK 按 ABI 抽取 .so 到 `files/native_libs/<abi>/` |
| `BatchInvoker` | 147 | 批量调用服务端：把 N 次 Java 调用压成 1 次 JNI 穿越（`invokeOps`） |
| `PythonSubclassFactory` | 310 | dexmaker 代理生成：`createSubclass` 造 Java 子类/接口代理，`callPythonMethod`（native）回调 Python；代理→pyRef 用弱引用表 |
| `DexLoader` | 308 | 类加载：dex/jar（`DexClassLoader`）、apk（类 + native）、按名取类/建实例/读写字段/静态调用。.so 的加载已委托给 `NativeLibLoader`（保留 `@Deprecated` 委托方法供旧脚本） |
| `UiBatchBuilder` | 264 | UI 批量构建：把 Python 侧的控件树描述压成一次批量创建 |
| `FloatyWindow` | 158 | 悬浮窗宿主 |
| `BridgeManyArgsFixture` | 20 | 测试夹具（多参数重载） |

`com.wumin.core`：

| 类 | 行数 | 职责 |
|----|-----:|------|
| `PermissionUtils` | 187 | 权限检查/申请（`checkAll`/`checkAny`/`missing`/`request`/`requestSync`），被 `wumin.android` 直接调用 |
| `ProcessInfo` | 56 | 当前进程判定（`isScriptProcess`），回调异常策略依赖它 |

`com.wumin.ui` / `com.wumin.ui2`（UI 宿主，非桥接核心）：

`PythonUIActivity`(288)、`PythonRecyclerViewAdapter`(94)、
`PythonTextRecyclerViewAdapter`(114)、`PythonUI2Activity`(170)、
`PythonUI2Renderer`(466)、`PythonUI2TypeBehavior`(592)、
`BuiltinUi2Controls`(142)、`PythonUI2ControlRegistry`(56)。

---

## 2. 与 C++ / Python 的对应关系

```
Python 脚本
   │  from wumin.bridge import JavaClass
   ▼
wumin.bridge（Cython → libwuminpy.so）
   │  py_call_static("com.wumin.python.DexLoader", "loadDex", [...])
   ▼
Java: DexLoader.loadDex(...)          ← 本模块
   │  PythonRunner.runFileNative(...)
   ▼
C++: native_runPython（wuminpy_runner.cpp）
```

反向（Java → Python）：

```
Java 回调（如 Thread.run）
   ▼
PythonSubclassFactory.createSubclass 生成的代理
   │  InvocationHandler → callPythonMethod（native）
   ▼
C++: javabridge_callback.cpp 的 Java_..._callPythonMethod
   │  wumin.proxy.get_python_object(pyRef)
   ▼
Python 实例方法
```

---

## 3. 关键约束

### 3.1 类名被 Python 侧字符串硬引用

Python 通过 `JavaClass("com.wumin.python.Xxx")` 按**全限定名**取类，
改名会静默失效（运行时 `ImportError: Java Class not found`）。
当前被外部引用的类：

| 类 | 引用点 |
|----|--------|
| `PythonSubclassFactory` | `python/src/main/cython/proxy.py`、`skills/android_developer/ui_subclass/SKILL.md` |
| `DexLoader` | `python/src/main/assets/python/wumin/loader.py` |
| `PythonRunner` | `skills/android_developer/script_management/SKILL.md`、`ScriptManager` 等 Java 调用方 |

**改名必须同步改所有引用点**，改完 grep 验证：

```bash
grep -rn "com\.wumin\.python\.<类名>" \
     python/src/main/assets/ python/src/main/cython/ app/src/ python/src/main/java/
```

`MethodMatcher`、`BatchInvoker`、`UiBatchBuilder`、`FloatyWindow` 只在
Java 内部被引用，可以安全改名。

### 3.2 参数类型必须与形参声明一致

JNI `CallStaticXxxMethodA` 会做 CheckJNI 校验，实参类型与形参不符直接
`SIGABRT`（不是抛异常）。典型：

```java
// Python 传 list 时，C 层若没按形参 String[] 还原，就会传 ArrayList 进来
public static boolean checkAll(Context ctx, String[] permissions)  // ← 必须 String[]
```

C 侧的两条还原路径见 `BRIDGE.md` §3 第 2 条。

### 3.3 回调异常的三条处置分支

`PythonSubclassFactory` 的 `InvocationHandler` 捕获 Python 异常后：

| 场景 | 行为 | 原因 |
|------|------|------|
| 脚本进程（`:script_N`/`:ui_script`） | 抛出，进程崩溃 | 进程隔离，池子靠 `onServiceDisconnected` 回收槽位，崩溃日志进 CrashHandler |
| 主进程 + Python 栈帧在下 | 抛回 Python | `th.run()` 这类调用能 catch，语义与普通 Java 异常一致 |
| 主进程 + 无 Python 栈帧 | 记日志 + 返回默认值 | 绝不能跟着死；降级结果由 `sLastCallbackError` 标记 |

### 3.4 代理表的弱引用

`PythonSubclassFactory` 用 `IdentityWeakRef` + `ReferenceQueue` 持有
"代理对象 → pyRef"映射，避免把每个代理永久钉死。判断代理身份必须用
`System.identityHashCode`（不能用 `equals`，代理可能重写它）。

---

## 4. 命名与拆分（已完成的部分 + 剩余判断）

### 已完成

| 变更 | 结果 |
|------|------|
| `FixedMethodMatcher` → `MethodMatcher` | "Fixed" 无信息量；该类无 Python 侧引用，安全改名 |
| `MethodMatcher` 拆 `MethodMatcher`(206) + `ArgumentConverter`(173) | 「评分选重载」与「改值转类型」是两件事，拆开后各自单一职责 |
| 抽出 `TypeUtils`(102) | 两条路径共用的类型判定收敛到一处，避免「评分能转、转换失败」的不一致 |
| `DexLoader` 拆出 `NativeLibLoader`(99) | 类加载（ClassNotFound）与 native 加载（UnsatisfiedLinkError）失败模式完全不同，分开排查更快 |

`DexLoader` 的 so 方法保留 `@Deprecated` 委托：Python 侧
`wumin/loader.py` 历史上是按 `DexLoader` 取类调 `loadLibrary` 的，直接删会让
现有脚本失效。`loader.py` 已改为新增的 `_get_libs()` 走 `NativeLibLoader`，
旧脚本仍能通过委托工作。

### 剩余建议与结论

| 现文件 | 建议 | 结论 |
|--------|------|------|
| `PythonSubclassFactory` (310) | 拆代理生成 / 回调派发 | **不建议拆**。`callPythonMethod` 是 JNI 导出，符号名 `Java_com_wumin_python_PythonSubclassFactory_callPythonMethod` 由**类名**决定；拆出去就必须改 C 侧 `javabridge_callback.cpp` 的函数名，得不偿失。且弱引用表与 `createSubclass` 强耦合 |
| `BatchInvoker` (147) | 改名 `BatchCallDispatcher` | 收益低。名字已能表达职责，而改名要同步 Python `batch()` 与 C 侧 `py_call_batch` 注释，纯增量风险 |
| `PythonRunner` (197) | 改名 `PythonRuntime` | 收益低。被 SKILL 文档引用，且 `Runner` 已足够直白 |
| `UiBatchBuilder` (264) | — | 单一职责（UI 批量构建），保持 |

结论：Java 桥接核心已拆到单类 ≤ 310 行，**继续拆分的边际收益低于风险**。
后续若新增职责，按本文件的原则（单一职责、被外部引用的类名不动）扩展。

---

## 5. UI 宿主不在桥接核心内

`com.wumin.ui` / `com.wumin.ui2` 是基于桥接构建的**上层**：它们消费
`JavaObject`/`javabridge`，但不被 C++ 层反向依赖。整理优先级低于
桥接核心，且 `PythonUI2TypeBehavior`(592) 是纯 UI 行为表，拆分收益有限。
