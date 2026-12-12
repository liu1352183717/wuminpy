# Java ↔ Python 桥接

App 内嵌 CPython（`libwuminpy.so`，JNI），注册 built-in 模块 `javabridge`，脚本进程内可直接调用 Java/Android API。

## 架构

```
App 进程
├── libwuminpy.so        内嵌 CPython（Py_Initialize）
│   ├── javabridge        built-in，JNI 直调 Java
│   ├── wumin.bridge      JavaClass / JavaObject
│   └── wumin.proxy       JavaProxyMeta（Python 实现 Java 接口）
└── 外部 python3          MCP 工具 / worker 用（无 javabridge）
```

## Python → Java

```python
from wumin.bridge import JavaClass

Math = JavaClass("java.lang.Math")
Math.max(3, 7)                                  # 7
JavaClass("android.os.Build$VERSION").SDK_INT   # 36（嵌套类用 $）
JavaClass("java.lang.Build" if False else "android.os.Build").MODEL

A = JavaClass("java.util.ArrayList")
a = A()
a.add("x"); a.get(0)                            # 'x'

P = JavaClass("android.graphics.Point")
p = P(1, 2); p.x = 9; p.x                       # 字段读写
```

也可用 import hook：

```python
from android.os import Build
Build.VERSION.SDK_INT
```

### 继承 Java 类 / 实现接口

基类必须是一个 `JavaClass(...)` 返回的 Java 类型（类或接口），再配 `metaclass=JavaProxyMeta`：

```python
from wumin.bridge import JavaClass
from wumin.proxy import JavaProxyMeta

# 继承具体类
Base = JavaClass("java.util.ArrayList")
class MyList(Base, metaclass=JavaProxyMeta):
    def size(self):
        return 42
    def super_size(self):
        return self._java_super.size()   # 调父类实现

# 实现接口（可多个）
Cmp = JavaClass("java.util.Comparator")
Ser = JavaClass("java.io.Serializable")
class Rev(Cmp, Ser, metaclass=JavaProxyMeta):
    def compare(self, a, b):
        return -1 if a > b else (1 if a < b else 0)
```

要点：

- `isinstance(instance, JavaObject)` 为真，Java 侧 `instanceof` 也为真；
- 构造参数会传给 Java 父类构造函数；
- 覆盖的方法从 Java 调用时会回调到 Python，异常会抛回 Java 调用方；
- 未覆盖的方法走 `ProxyBuilder.callSuper` 的父类实现。

必须**继承 Java 接口类**作为基类：

```python
from wumin.bridge import JavaClass
from wumin.proxy import JavaProxyMeta

Runnable = JavaClass("java.lang.Runnable")

class Task(Runnable, metaclass=JavaProxyMeta):
    def run(self):
        print("called from Java")

Thread = JavaClass("java.lang.Thread")
Thread(Task()).run()
```

Comparator 等接口同理（参数会自动转成 Python 值）。

## Java → Python

| 方式 | 说明 |
|---|---|
| `python_eval engine="app"` | 内嵌会话执行，可用 javabridge |
| `python_eval`（默认） | 外部进程，隔离，无 javabridge |
| `python_run path=...` | App 内跑脚本文件 |
| `java_call` | 不写 Python，直接调 Java 静态方法/字段/构造 |

## 性能实测

### 历史演进（跨设备，只看趋势）

下表是 2026-11~12 在 **Redmi Note 7 Pro / Android 10 / API 29**（已用
`magisk --denylist add com.wumin.wuminpy` 关掉 LSPosed 钩子）上测的，
「优化前」那一列来自更早的设备，不同列之间不要横比绝对值。

### 微基准：Python → Java 单次调用（µs/次）

用 `tests/bridge/run_bench.py` 测量（热身 300 次 + 连跑 20000 次取均值）。
三轮数据均用**同一套工具链**（NDK clang、`-O3 -flto`）从源码编译，对比只反映
源码差异。单次测量抖动约 ±10%。

| 操作 | 优化前 | A 阶段后 | **当前（B1 后）** |
|---|---|---|---|
| 空静态调用 | 1.855 | 1.480 | **0.70** |
| 带参静态调用（2 int） | 3.296 | 1.576 | **0.86** |
| 静态字段读取 | 2.822 | 2.158 | **1.20** |
| 实例方法（无参） | 3.008 | 1.124 | **0.71** |
| 实例方法（字符串参数） | 4.567 | 1.328 | **0.86** |
| 构造对象 | 5.966 | 2.359 | **2.12** |
| `list.add` | 5.677 | 1.495 | **0.88** |
| 对象返回（Python 侧包装） | 3.754 | 2.269 | **1.89** |
| 静态 float 参数 | 4.127 | 1.872 | **0.75** |
| 字符串构造 | 5.263 | 2.725 | **2.30** |

**简单调用已落在 0.7~0.9 µs**，接近物理下限（约 0.4~0.6 µs，其中 ART 的
native→managed JNI 转换占 40%+，无法压缩）。

仍偏高的是三类，各自的原因和后续方向：

| 操作 | 当前 | 主因 | 方向 |
|---|---|---|---|
| 构造对象 / 对象返回 | 1.9~2.1 µs | 对象经注册表以字符串句柄 `OBJREF:cls@ptr` 往返 | 把 `JavaObject` 做成 C 扩展类型直接持有 GlobalRef，删掉注册表 |
| 静态字段读取 | 1.20 µs | 已走 `GetStaticXxxField` 类型化快路径；剩余是 Python 侧把「类名 + 字段名」两个字符串传过桥并拼缓存键 | 若还要降，需在 C 侧按整数 ID 索引字段（代价是 Python API 变更） |
| 字符串构造 | 2.30 µs | 字符串双向转换 + 对象创建 | 同上第一行 |

A 阶段与 B1 的具体改动见提交 `afaa7ea` / `4438492`。A 阶段收益最大的一项是
**激活了原本恒 miss 的免装箱路径**（`#P:` key 从未被写入过）；B1 是
**把 `__getattr__` 的结果 memo 化**，让属性访问从"每次新建闭包"变成字典命中。

### 当前基线（PKR110 / Android 16 / API 36 / arm64-v8a）

换到新设备后重新测的绝对值（`verify.py --mode bench`，`cd930e4` + 本批两处崩溃修复）：

| 操作 | µs/call |
|---|---|
| 实例方法（无参） | **0.189** |
| 静态 float 参数 | **0.197** |
| 静态字段读取 | **0.210** |
| 字符串实参（`arr.contains`） | **0.250** |
| `list.add` | **0.256** |
| 空静态调用 | **0.345** |
| 带参静态调用（2 int） | **0.383** |
| 对象返回（Python 侧包装） | **0.479** |
| 构造对象 | **0.578** |
| 字符串构造 | **0.655** |

这台机器没有 LSPosed 钩子且 CPU 更新，同一份 `.so` 比 Redmi 上快 5~10 倍。
**简单调用 0.19~0.39 µs**，已经贴着「Python 侧属性查找 + jvalue 编组 +
ART native→managed 转换」的地板；构造/对象返回 0.48~0.66 µs 里主要是两次真实分配
（Java 对象 + Python 包装对象）。

### 端到端（MCP 层）

| 操作 | 延迟 |
|---|---|
| `java_call`（MCP 端到端） | 中位 5.1 ms |
| `python_eval engine=app`（暖机） | 中位 3.4 ms |
| 会话首启 | ~0.9 s |
| 外部进程 `python_eval` | ~110 ms |

## 对象引用的两种形态

Python 侧看到的 `JavaObject` 一直没变，但它内部持有的东西换过一代：

| | 旧形态（≤2.6.4） | 新形态（2.6.5 起） |
|---|---|---|
| 内部表示 | 字符串句柄 `OBJREF:类名@指针` | 原生类型 `_JniObject`（global ref + 类名） |
| 生命周期 | 登记在 `ObjectRegistry`，靠 `__del__`/`release_object` 摘除 | Python 引用计数，`tp_dealloc` 里释放 global ref |
| 每次创建 | 拼串 + 加锁 + 写表 + 读时钟 | `NewGlobalRef` + 一次分配 |
| 每次使用 | 双哈希查表 + 加锁 + `NewLocalRef` | 直接取指针 |
| 可观测形态 | `OBJREF:类名@0x...` | 同左（`repr()` 保持兼容，MCP 与日志照旧认得出） |

两条路现在**并存**：C 侧所有接受引用的入口走统一的 `resolveRef()`，
先认 `_JniObject`，再回退字符串句柄——旧句柄（代理对象、历史脚本）不会失效。
`javabridge.release_object()` 对 `_JniObject` 的语义是"作废"：释放 global ref
并清空句柄，之后再用会抛 `LookupError`（与原字符串句柄的行为一致）。

实测（Redmi Note 7 Pro / Android 10，去 LSPosed 钩子，四次重复取中位数，µs/call）：

| 用例 | 旧形态 | 新形态 | 变化 |
|---|---|---|---|
| `constructor`（一次构造） | 11.57 | 8.50 | **−27%** |
| `ctor_string`（带串构造） | 12.00 | 8.72 | **−27%** |
| `object_return`（返回 Java 对象） | 10.26 | 7.09 | **−31%** |
| `instance_noargs` | 3.90 | 4.11 | +5% |
| `static_noargs` | 4.29 | 5.01 | +17% |

对象密集的路径是按设计受益的；无参基本类型调用反而慢了几百纳秒，原因尚未查明
（不是"越跑越慢"——全新进程测出来也是 5.0µs），需要一次受控的 A/B 才能定论。

## 报错格式

```text
JavaError: [java.lang.NumberFormatException]
For input string: "abc"
	at java.lang.Integer.parseInt(Integer.java:786)
	... (stack truncated)

AttributeError: No matching static method 'max' for args (String, Integer)
TypeError: No suitable constructor for java.lang.Runnable with args ()
```

## 测试矩阵（109 项桥接 + MCP 工具层，全通过）

| 套件 | 项数 | 覆盖 |
|---|---|---|
| `suite_core.py` | 38 | 静态/实例调用、字段、重载、代理、异常、大对象 |
| `suite_brutal.py` | 18 | 类型边界、20k 对象、10MB 数组、线程回调、GC |
| `suite_proxy.py` | 15 | 错签名/错返回/异常/多线程/失效对象（故意写错） |
| `suite_edge.py` | 38 | long/double/数组/Map/枚举/生命周期/重载 |

另有 MCP 工具层约 30 项（`python_eval` / `java_call` / `python_run` /
会话状态 / 进程池 / 并发 / 超时恢复 / 事件 / 触发器等）。

最近的实测结论：优化前后的 `.so` 均为全通过，无回归。当时套件把 `suite_core.py` 末尾
6 例漏计，故报告为 103/103；修正后为 109 项。

## 类型转换

| Python | Java |
|---|---|
| int | Integer / Long，也支持窄化到 short / byte / char |
| float | Double / Float |
| str（长度 1） | char（仅当没有更好的重载时） |
| str | String |
| bytes / bytearray | byte[] |
| list | Java 数组 / List |
| None | null |
| 实现接口的类 | Java 代理对象（`__proxy__`） |

注意：Java 返回的 `char` 会自动转成 Python 单字符 `str`。

## 原生库构建（改 C++ 后必做）

`libwuminpy.so` 是预编译放进 `python/src/main/jniLibs/` 的，**Gradle 不会编 C++**。
修改 `python/src/main/c/` 后必须重编并替换。构建参数以
`python/src/main/c/CMakeLists.txt` 为准（`-O3 -flto -fvisibility=hidden`
\+ FORTIFY / stack-protector，链接 `relro/now/noexecstack`）。

### 设备上 / Linux（原有流程）

```bash
cmake -G Ninja -S jni_src -B jni_build \
  -DCMAKE_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-24 \
  -DPYTHON_PREFIX_DIR=$HOME/pybridge -DPYTHON_VERSION=3.14
ninja wuminpy -j2
llvm-strip --strip-unneeded libwuminpy.so
```

`$HOME/pybridge/lib/libpython3.14.so` 需指向当前安装的 APK lib 目录（重装后路径会变）。

### Windows 主机交叉编译

```powershell
# 只生成产物到临时目录
powershell -File tools/build_native_so.ps1 -OutputSo D:\out\libwuminpy.so

# 直接写回 jniLibs（原文件自动备份 .bak_*）
powershell -File tools/build_native_so.ps1 -Install

# Release：不暴露 diag_*/stats_*/set_gil_release 诊断入口
powershell -File tools/build_native_so.ps1 -Release -OutputSo D:\out\libwuminpy_release.so

# A/B 对比：把另一次提交的源码导出到临时目录再编译
powershell -File tools/build_native_so.ps1 -SourceDir D:\tmp\preA_src -OutputSo D:\out\preA.so
```

要求：NDK（`ANDROID_NDK_HOME` 或 `$ANDROID_SDK_ROOT/ndk/*`）、Android 版
Python 头文件（`prefix/include/python3.14`）、`standalone-template/jniLibs/
arm64-v8a/libpython3.14.so` 作为链接输入。脚本带 `-Wl,--no-undefined`，
**符号缺失会在链接期直接报错**，不会拖到运行时。

### 用 Gradle 打 APK 时的三处环境适配（Windows / 非标准目录）

本仓库目录被重命名后，几处写死的构建假设会失效：

| 位置 | 假设 | 适配方式 |
|---|---|---|
| `gradle.properties:23` | `aapt2` 在 `/root/workspace/toolchain/sdk/...` | 命令行传 `-Pandroid.aapt2FromMavenOverride=D:/Android_SDK/build-tools/<ver>/aapt2.exe` |
| `apk-builder-core/build.gradle.kts` | `apksigner.jar` 同上 | 已改为 **环境变量 `APKSIGNER_JAR` 优先、原路径兜底** |
| `python/build.gradle.kts:14,84` | `ANDROID_DIR(../..)` 下有 `prefix/` 与 `android-env.sh` | 用目录 junction / 文件硬链接补齐（已 gitignore） |

`local.properties` 的 `sdk.dir` 同样需要指向本机 SDK；该文件不入库。

### 改完 C++ 的验证流程

```bash
# 1) 装好新 APK 后，确认设备上 .so 大小
adb shell "ls -l /data/app/*/com.wumin.wuminpy*/lib/arm64/libwuminpy.so"

# 2) 功能回归（109 项桥接测试 + MCP 工具层）
adb forward tcp:8099 tcp:8099
python tests/bridge/verify.py             # 全量；--mode fast 可跳过 brutal

# 3) 性能对比
python tests/bridge/run_bench.py after
```

## 测试

仓库内 `tests/bridge/`：

```bash
# 全量回归（109 项桥接 + MCP 工具层），设备需开启 MCP 服务
python3 tests/bridge/verify.py

# 迭代用：跳过 brutal（约 10s）
python3 tests/bridge/verify.py --mode fast

# 只跑指定套件
python3 tests/bridge/verify.py --mode suite --suites core,edge

# harness 自检（内置 mock MCP，不碰真机）
python3 tests/bridge/verify.py --self-test

# 单次调用微基准
python3 tests/bridge/run_bench.py before
```

进度是**逐用例实时输出**的：设备侧每跑完一例追加一行到本次运行专属的
`runs/<run_id>/<suite>.progress`，宿主增量拉取后打印。15s 没有新用例会打
"设备仍在跑（最后启动：X）"，因此"卡住"和"跑得慢"一眼可分。

前置：`adb forward tcp:8099 tcp:8099`；token 见 `tests/bridge/device.py`
的解析顺序（环境变量 `WUMIN_TOKEN` / 设备 token 文件 / adb 读取 /
`tests/bridge/.wumin_token`）。

`suite_brutal.py` 约 4 分钟，其余三套合计 ~1 秒。

## 已知坑

1. 代理必须 `class X(JavaInterface, metaclass=JavaProxyMeta)`，只写 `metaclass=` 不会生成 Java 对象。
2. 字符串返回会转成 Python `str`：Java `length()` 与 Python `len()` 对 emoji 结果不同（UTF-16 vs 码点）。
3. 嵌套类用 `$`：`android.os.Build$VERSION`。
4. 内嵌会话崩溃或超时会自动重启，命名空间状态丢失。
5. 外部进程环境没有 `javabridge`，`import android` 会失败——需要 Java 能力时用 `engine="app"`。

6. **缓存键没有 ClassLoader 维度**：类缓存（`findClassWithAppLoader`）与字段缓存
   （`py_get_field`/`py_set_field`）都以「类名」/「类名#字段名」为键。若通过
   `DexLoader` 加载了与 app 同名的类，会命中错误的 jclass / Field。当前 app 内
   不存在同名类冲突；将来若要支持多 ClassLoader，需要在键中加入 loader 身份。

7. **静态字段读取已走类型化快路径**：首次访问通过反射拿到字段类型，推导 JNI
   签名后缓存 `jfieldID`，之后直接用 `GetStaticXxxField`，不再走
   `java.lang.reflect.Field.get()`（后者单次约 1.5 µs）。实例字段仍走反射——
   其运行时类无法用稳定且低成本的键表示。若目标是极致的字段访问，可把
   `JavaObject` 做成 C 扩展类型（见上），在对象上直接挂字段句柄。

8. **【已修】Java 线程回调进 Python 后抛异常 → 整个引擎"卡死"（实为进程被杀）**：
   代理对象的 `run()`/回调方法体里 `raise`，若该回调是在 Java 线程上被调用的
   （`Thread.start()` 之后），历史上表现为"整个引擎永久卡住，连 `print(1)` 都不返回"。
   真相不是死锁，而是**那个进程已经死了**：

   - `python-bridge/src/main/java/com/wumin/python/PythonSubclassFactory.java` 的
     `InvocationHandler` 抓到回调异常后，用"抛回 Java 调用方便于定位"的理由把
     `RuntimeException` 重新抛出；
   - 回调都跑在线程体里（`Runnable.run`、监听器回调），**没有调用方能 catch**；
   - 异常一路走到 `App.java` 注册的 `Thread.setDefaultUncaughtExceptionHandler`，
     `crash/CrashHandler.java` 记完日志再调 `defaultHandler.uncaughtException(...)`，
     系统随即 `killProcess`。logcat 里直接可见
     `Sending signal. PID: xxxx SIG: 9` 与 `has died: vis BTOP`。

   **最终策略：按"在哪个进程"和"Python 栈帧在不在"分流。** 这个 App 是多进程的
   （`:script_1..5`、`:ui_script`、`:ui2_script` 都是一次性脚本进程，主进程只跑
   UI/MCP，且 `engine="app"` 的 Python 也跑在脚本进程里），所以"让进程死"在脚本
   进程里是**正确**的：隔离、失败可见、不给 Java 调用方留假结果，池子靠
   `onServiceDisconnected` 回收槽位。

   | 进程 | 调用来源 | 行为 | 理由 |
   |---|---|---|---|
   | 脚本进程（任意来源） | — | 异常抛出，进程崩 | 进程是隔离的，死了代价小；池子自愈；崩溃日志可见 |
   | 主进程 | Python 里直接调（`th.run()`） | 原样抛回 Python | 下面有 Python 栈帧，能 catch |
   | 主进程 | Java 自己起的线程 | 记日志 + 返回默认值 | 绝不能带崩主 App；`consumeCallbackError()` 供上层标记失败（当前主进程不执行用户 Python，这一支是安全带，不会被触发） |

   实现：`python-bridge/src/main/java/com/wumin/core/ProcessInfo.java` 读
   `/proc/self/cmdline` 判断脚本进程（读不到时按主进程处理，保守）；
   原生侧 `thread_local bool g_in_py_call` 由 `PyCallScope` 在 `py_call_*` 与
   `FastInvoke::callEntry*` 里置位，Java 经 `PythonSubclassFactory.isPythonCall()` 查询。

   顺带修掉：`Application.onCreate` 在每个进程都跑，脚本进程曾各自抢 8099 并打
   `BindException: bind failed: EADDRINUSE` —— 现在 `AgentServer`/`McpKeepAliveService`
   只在主进程启动。

   回归用例：崩溃类用例**不能**放进套件（套件自己就跑在脚本进程里，跑了等于自杀）。
   改由 `tests/bridge/verify.py` 的 `script_crash_isolated` 从外面驱动：崩一个脚本
   进程 → 断言池槽位回落到基线（实测 6.2s）→ 再跑一个正常脚本确认池子可用。

   ```python
   from wumin import JavaClass
   from wumin.proxy import JavaProxyMeta
   Runnable = JavaClass("java.lang.Runnable")
   class Boom(Runnable, metaclass=JavaProxyMeta):
       def run(self):
           raise RuntimeError("boom")
   th = JavaClass("java.lang.Thread")(Boom())
   th.start(); th.join(5000)   # 这个进程会被 SIGKILL，主 App 不受影响
   ```

### 8.5 GIL 释放策略：默认释放 + 纯函数白名单

每次调用进 Java 前会 `PyEval_SaveThread()`、回来再 `RestoreThread()`，本机实测这一趟
往返约 **890 ns**，占一次快调用的三到五成。但**不能全局关掉**：调用期间若 Java 侧
去等另一条需要 GIL 的线程（`Thread.join()`、`Future.get()`、`runOnUiThread` 后同步
等待、代理对象回调进 Python），就会互锁。

所以做成白名单：只有“确定不会阻塞、也不会回调 Java 用户代码”的方法才持锁调用。
判定条件是**两个都满足**：

1. 声明类在 `fast_invoke.cpp` 的 `isGilSafeClass()` 里：`Math`、`StrictMath`、
   六个装箱类、`String`、`System`、`Objects`、`Number`；
2. 参数全是基本类型或 `java.lang.String`。

第 2 条是硬约束：`String.equals(Object)`、`Objects.equals(Object,Object)` 这类一旦
收到 Python 代理对象就会在持锁状态下回调进 Python —— 参数检查把它们挡在外面。
构造器一律不进白名单（构造体是用户代码）。

实现上是一个 `thread_local bool tls_hold_gil`（`common.h`），`GILManager::ScopedRelease`
构造时看它决定要不要 `SaveThread`；`Entry::holdGil` 在缓存建立时算好，调用点用
`HoldGilScope` 临时置位，嵌套调用各自恢复。

实测（Redmi Note 7 Pro / Android 10 / API 29，µs/call）：

| 用例 | 加白名单前 | 加白名单后 |
|---|---|---|
| `Math.max(3,7)` | 1.910 | **1.062** |
| `Math.abs(-1.5)` | 1.807 | **1.014** |
| `SystemClock.elapsedRealtime()`（类不在白名单） | 2.061 | 2.568（噪声） |
| `arr.size()` / `arr.add()` / `Point(1,2)` | 1.50 / 1.97 / 3.92 | 1.66 / 2.43 / 4.16（噪声） |

白名单用例降约 44%，其余在设备自身 ±15% 的抖动范围内。

### 8.5.2 方法级白名单：按「类 + 方法名」放行

`8.5` 的白名单是按**声明类**判定的，于是 `android.os.SystemClock` 整体被挡在门外 ——
可这个类里 `elapsedRealtime()`/`uptimeMillis()` 是纯只读时钟（用户脚本常在循环里取时间），
而 `sleep()` 又绝对不能豁免，按类豁免就是一刀切错。

所以补一张方法级表，只在这几个类上才去取方法名（冷路径一次）：

| 类 | 放行的方法 |
|---|---|
| `android.os.SystemClock` | `elapsedRealtime` / `elapsedRealtimeNanos` / `uptimeMillis` / `currentThreadTimeMillis` / `currentGnssTimeClock` |
| `java.lang.Thread` | `currentThread` |
| `java.lang.Runtime` | `getRuntime` |
| `java.lang.System` | `identityHashCode` |

判定仍是 `!isCtor && 参数全为基本类型或 String && (类白名单 || 方法白名单)`。

实测（µs/call，三轮）：`SystemClock.elapsedRealtime()` **2.10 → 1.248 / 1.260 / 1.242**（−40%），
同场 `Math.max(1,2)` 1.01~1.05 未变。

### 8.5.1 Python str → jstring：按内部表示直接构造

原实现走 `PyUnicode_AsUTF16String`：先 encode 成一个带 BOM 的 bytes 对象（一次 malloc +
一次转码），再 `NewString` 复制进 Java 的 `char[]`（第二次复制）。每次传字符串都要付两遍。

CPython 3.3+ 的字符串内部就是 UCS1/UCS2/UCS4，于是改成
`TypeConverter::pyUnicodeToJString`：

| 内部表示 | 做法 |
|---|---|
| UCS2（`PyUnicode_2BYTE_KIND`） | `PyUnicode_2BYTE_DATA` 的内存布局与 `jchar[]` 完全一致 → **零拷贝** `NewString` |
| UCS1（含纯 ASCII，`PyUnicode_1BYTE_KIND`） | 逐字节扩展到 `jchar`，≤128 字符走栈缓冲，不 malloc |
| UCS4（非 BMP，需要代理对） | 退回 `PyUnicode_AsUTF16String` |

同时 `OBJREF:` 句柄判定加了首字符前置检查（长度 ≥7 且首字符是 `O` 才去生成 UTF-8 缓存），
纯 ASCII 以外的短字符串不再为此付出转码代价。

实测（Redmi Note 7 Pro / Android 10 / API 29，µs/call，三轮）：

| 用例 | 之前 | 之后 |
|---|---|---|
| `instance_str`（`arr.contains("x")`） | 2.17 | **2.01 / 2.03 / 1.99** |
| `list_add`（`arr.add("y")`） | 2.22 | **2.04 / 2.02** |

剩下的约 0.47 µs 主要花在 ART 侧 `NewString`（分配 `String` + `char[]`），属于不可压缩部分。

### 8.5.3 构造：把「绑构造器 + 调用 + 包对象」合并进一次 C 调用

构造路径拆开看是三段（µs，真机实测）：

| 段 | 耗时 |
|---|---|
| `bind_ctor` 返回的 C 构造器本身（`NewObjectA`） | 1.28 |
| 结果包成 `JavaObject`（`tp_alloc` + 建 `__dict__` + 写 `ref`） | 1.31 |
| 元类 `__call__` 的 Python 帧 + 参数元组重打包 | 约 1.6 |

第三段是唯一的软件开销，于是 `JavaClass.__call__` 改成只做一次转发：

```python
def __call__(cls, *args):
    return javabridge._ctor_wrap(cls, args)
```

`_ctor_wrap` 在 C 里完成「读/建 `_java_ctor` → `PyObject_Call` → 用 `_JniObject` 包成
`JavaObject`」。那层 Python 帧必须保留：`PyCFunction` 不是描述符，直接挂成
`JavaClass.__call__` 会因为拿不到被实例化的类对象而崩（踩过，报
`module 'javabridge' has no attribute 'class_name'`）。

实测：`constructor` **3.92 → 3.79**、`ctor_string` **4.53 → 4.46**。收益只有 3%，
因为剩下 1.28 + 1.31 是两次真实分配（Java 对象 + Python 包装对象），软件层已经没多少可抠。

### 8.5.4 静态字段描述符下沉到 C：1.78 → 0.84 µs

静态字段（`Integer.MAX_VALUE`、`Build.VERSION.SDK_INT`）原来读一次要 5.78 µs。拆开看：

| 段 | 耗时 | 说明 |
|---|---|---|
| `JavaClazz.__getattr__` 的「未命中 → 造 AttributeError → 清掉」 | 约 3.2 | CPython 的属性查找协议决定，与我们的代码无关 |
| 描述符 `__get__`（Python 版 `_StaticField`） | 约 1.4 | 一次 Python 函数帧 + 一次 C 调用 |
| C 侧类型化快路径（`GetStaticXxxField`） | 约 1.2 | 已经省掉 `NewStringUTF`/`Field.get()` 反射 |

第一步用「把字段装成描述符放类字典」消掉（5.78 → 2.59），第二步再把描述符本身从
Python 类换成 C 类型（`tp_descr_get`）：

```c
// python_module.cpp：wumin.bridge._JavaStaticField
// descr_get 直接进「查 g_fieldCache → GetStaticXxxField → typedFieldToPython」，
// 中间没有 Python 函数帧，也没有 PyObject_Call。
{"bind_field", py_bind_field, METH_VARARGS, "Build a static-field descriptor"},
```

`bridge.py` 侧只在 `_load_members()` 里换一行，并保留 Python 版作为老 `.so` 的回退
（`javabridge.bind_field` 不存在时用 `_StaticField`）。

实测 `static_field` **1.784 → 0.842 µs**（−53%），已低于「C 侧类型化快路径」本身的
1.2 µs 估算 —— 因为描述符路径连 `PyArg_ParseTuple` 与字符串拼键都免了。

### 8.5.5 回调路径：8.87 → 5.7~6.0 µs

回调（Java → Python）在正向优化完之后是唯一还有余量的路径。逐段实测（ns/次）后修了三处：

| 修复 | 原因 | 效果 |
|---|---|---|
| `proxy.py` 的 `_get_script_id()` 按线程 id 缓存 | Java 回调线程从没被设过 `_script_id`，每次回调都真造一个 `AttributeError` 再丢掉 | 5736 → 1217 ns |
| 回调函数缓存改成「类型 → {方法名 → 未绑定函数}」两级 PyDict | 原来拼 `"%p#方法名"` 字符串 + 加锁查表，而 GIL 一定持有，锁是多余的 | 778 → 501 ns |
| 回调对象缓存改成「ref → 弱引用」 | 每次回调都走 `get_python_object()`（Python 函数 + 两层字典 + 线程 id） | 并入上面的 ref 段 |

段合计 9279 → 3935 ns，墙钟 **8.87 → 5.7~6.0 µs**；剩下的 2.9 µs 落在 native 之外
（Java handler 派发、`ProxyBuilder` 子类、两次 `GetStringUTFChars`、JNI 进出）。
再往下只能改 ABI（`pyRef` → `jlong` 句柄、方法名 → 预计算 id）。

#### 8.5.5.1 第二轮：ref 槽 + 包装类判定合并（再用同一探针测）

第一轮之后换了台探针（`ArrayList.forEach` 逐元素回调 `Consumer.accept`，实参是
装箱的 `Integer`）重测，暴露出新的两个大头：`ref` 仍是 1475 ns，而 `args` 竟有
**3.7 µs** —— 因为 `toPython` 先走 `isPrimitiveWrapper()` 的 `IsSameObject` 链，
命中后 `unboxPrimitive()` 又把同一条链走一遍，一个 `Integer` 参数要付 12 次
JNI 调用。

| 修复 | 原因 | 效果（ns/次） |
|---|---|---|
| `python_module.cpp` 加线程局部「上次 ref」槽 | 同一 listener/comparator/iterator 会被连续反复回调，而每次都要 `PyUnicode_FromString(ref)` 重建字符串再查字典 | `ref` 1475 → 820 |
| `type_converter.cpp` 把判定与拆箱合并成一次 | `isPrimitiveWrapper` + `unboxPrimitive` 各走一遍 8 次 `IsSameObject`；种类按出现频率排序（Integer 在前），`value()` 的 `jmethodID` 也缓存 | `args` 3700 → 1320 |

同一探针三条独立运行（µs/次，Redmi Note 7 Pro / Android 10 / API 29）：

```
优化前  wall 11.9 / 11.2 / 12.3    ref 1640/1407/1379   args 3714/3619/4135
优化后  wall  8.25 / 7.96 / 7.75   ref  827/ 819/ 802   args 1345/1334/1303
```

即 **11.5 → 7.9 µs（−31%）**，其中 `args` 段 −62%。注意这个绝对值和 8.5.5 里的
5.7~6.0 µs 不可直接比较：那条链路的回调不带装箱参数，探针口径不同。

「上次 ref」槽用弱引用而不是强引用：对象被回收后 `PyWeakref_GetObject` 返回
`None`，不会拿到悬垂指针；判定只做一次 `strncmp`，命中后连字典都不进。

#### 8.5.5.2 第三轮：调用点缓存（`(ref, 方法名)` 一起当 key）

上一轮之后剩下的大头是 `func` 段 700 ns —— 即使对象已经命中缓存，方法仍要走
「类型 → {方法名 → 未绑定函数}」两级字典。而最常见的形状是**同一个对象反复
回调同一个方法**（listener / comparator / iterator），所以把 `(ref, 方法名)`
当成一个调用点整体缓存，命中时一次拿到 `(py_obj, 未绑定函数)`，两段一起消失。

`python_module.cpp` 新增线程局部 `LastSiteSlot { ref[160]; meth[96]; valid; wr; func; }`：

- 命中条件：两次 `strncmp`（ref 与方法名都相同）+ 一次弱引用解引用；
- 只缓存**未绑定函数**：绑定方法（实例属性取到的）自身持有实例引用，缓存会让
  对象永不回收；
- 弱引用失效时清空槽位，退回「ref 槽 + 两级字典」的慢路径。

实测（同一探针，各三条独立运行，µs/次）：

```
上一轮  wall 8.25 / 7.96 / 7.75    func 733 / 698 / 672
本轮    wall 6.48 / 7.42 / 7.36    func 0 / 0 / 0
```

`func` 段归零，墙钟再降约 **0.5 µs（−7%）**。`args` / `call` 两段在两条之间来回
±20%，属于这台机器的测量噪声，不是本次改动带来的（两段代码没动）。

到这里回调从最初的 **11.5 → 7.4 µs（−36%）**，其中 native 侧只剩
`ref 0.84 + args 1.4 + call 0.9 + conv 0.21 + gil 0.95 ≈ 4.3 µs`，其余在 Java 侧
（`ProxyBuilder` 子类 + handler 派发 + JNI 进出）。再往下只有
`pyRef` → `jlong` 句柄的 ABI 大改，收益约 1 µs、风险不对称，已决定不做。

改造后 `verify.py --mode full` = PASS 31 / FAIL 0 / SKIP 1。

### 8.6 试过但不划算：把构造结果的包装挪到 C 侧

构造路径原本是「C 返回 `_JniObject` 持有者 → Python 侧 `JavaObject(holder)`」。
既然 Python 侧那次构造实测要 1.5 µs，就想把它挪进 C：`ctor_call` 里直接
`TypeConverter::toPython(env, obj)`，或者更省的 `JniRef::create` + `wrapHolder`。

**两次都更慢**，且可重复（同一台机，各跑两轮）：

| 做法 | constructor | object_return | ctor_string |
|---|---|---|---|
| Python 侧 `JavaObject(holder)`（现状） | 3.90 / 3.97 | 3.51 / 3.59 | 4.67 / 4.81 |
| C 侧 `TypeConverter::toPython` | 6.97 | 6.93 | 5.56 |
| C 侧 `JniRef::create` + `wrapHolder`（免类型嗅探） | 5.18 / 5.21 | 4.74 / 4.74 | 5.99 / 6.05 |

即使绕开了 `toPython` 的 String/包装类/数组嗅探，C 侧仍比 Python 侧慢约 1.2 µs。
推测是 `PyObject_GenericGetDict` + `PyDict_SetItemString` 这条路径比
`__init__` 里 `self.__dict__['ref'] = ref` 的字节码更贵（少了 dict 的快速路径），
但没有再深挖 —— 结论已经足够：**构造结果留在 Python 侧包装**。

### 8.6.1 试过但不划算：`@FastNative` 修饰回调入口

给 `PythonSubclassFactory.callPythonMethod` 加 `@dalvik.annotation.optimization.FastNative`
（`android.jar` 里就有这个注解），想省掉「Runnable → Native」状态切换的开销。

同一探针（预热 300 次 + 连测 3000 次，各 4 轮，µs/次）：

| 版本 | 4 轮结果 | 中位数 |
|---|---|---|
| 不加注解 | 6.944 / 6.053 / 5.970 / 5.703 | 6.01 |
| 加 `@FastNative` | 7.336 / 5.749 / 5.551 / 5.675 | 5.71 |

差约 5%，落在设备噪声（±15%）内，但方向与理论一致（约 0.2~0.3 µs）。**最终没有保留**：

- 收益不可靠（同一轮里 5.55 与 7.34 都出现过）；
- ART 对 FastNative 的约束是「方法体内不得长时间阻塞、线程不处于 native 状态」，而本方法
  内部确实会分配 Java 对象并回调 Python，存在 GC/JNI 相关崩溃的潜在风险；
- 用 3000 次回调 + 每 250 次 `System.gc()` 的压力测试虽然通过，但一次通过不足以证明安全。

结论写在代码注释里（`PythonSubclassFactory.java`），要重试的话先做这几件事：在
`proxy_200_gc` 一类用例上加大分配压力、在 Android 8/10/16 三代设备上各跑一遍、并准备
「一出现 JNI abort 就回退」的开关。

### 9. 局部引用漏释放 —— "桥接越跑越慢"的真正原因

`buildArgsBoxed()` 里 `GetObjectArrayElement()` 每取一个实参就产生一个局部引用，
`buildArgsPy()` 里 `TypeConverter::toJava()` 为字符串实参新建的 `jstring` 同理，
两者在调用结束后都**从不释放**。引擎线程是常驻的，这些局部引用就永久挂在它的
引用表上：Java 侧对象全部被钉住，每次 JNI 调用的根集合越滚越大。

实测（Redmi Note 7 Pro / Android 10）：干净进程里无参调用 4.1 µs；累计 4 万个
字符串实参后劣化到 **97.5 µs**（24 倍），`JavaClass` 侧 `clear()` + `gc.collect()`
也收不回来。用 int 实参做对照则完全不劣化，证明问题在"调用时的对象实参"路径。

修法：6 个 `tryCall*` / `tryNewInstance*` 入口都套一个 `PushLocalFrame(32)` /
`PopLocalFrame()`，出帧自动释放建参期间的所有局部引用；`tryNewInstance*` 的
返回值用 `PopLocalFrame(obj)` 单独弹出，避免把要交出去的引用也一起释放。
修后同样的 8 万次带参调用全程稳定在 4.1~4.8 µs。

### 10. `ObjectRegistry` 的淘汰策略事实上从不生效

`Config::maxCacheSize = 1000`、`maxCacheSize` 一超就整表扫描挑 `refType != STRONG`
的条目淘汰，但 `store()` 默认就是 `RefType::STRONG`，全项目没有任何地方创建
`WEAK` 条目 —— 扫描注定一无所获，表无上限增长，而且每次 `store()` 都重跑一遍
O(n) 扫描、再打一条 `LOGE`。

修法：新增 `hasWeakEntries_` 原子标志，从未出现过 WEAK 条目时直接短路掉扫描；
"淘汰不动"的告警用 `std::atomic<bool>` 保证整个进程只报一次。
注意这只是止血 —— 已经存进去的强引用在进程退出前仍不会回收，
真正的解法是让 `JavaObject` 的生命周期由 Python 侧驱动（见"后续方向"）。

### 11. 脚本池每个脚本泄漏一个槽位（"跑几个脚本之后全都卡住"）

现象：连续跑 5 个脚本之后，`python_run`、触发器、UI 脚本全部没有反应，
`script_pool` 显示 `busy` 只增不减，重启 App 才能恢复。

根因：`PythonRunner.stopNativeScript()` 直接调用原生方法
`stopPythonNativeExecution()`，而这个方法是在 `JNI_OnLoad` 里用 `RegisterNatives`
注册到"`FindClass` 找到的那份 `PythonRunner`"上的。脚本进程里同一个类可能被
插件类加载器再加载一份，那份类上没有任何原生实现，于是抛
`java.lang.UnsatisfiedLinkError: No implementation found for void
com.wumin.python.PythonRunner.stopPythonNativeExecution(java.lang.String)`。
异常从 `PythonScriptService$1.onDeactivate()` 抛出，Binder 事务整体失败，
脚本池就认为这个槽位还在跑 —— 每跑完一个脚本泄漏一个槽位，攒满池大小
（5 个）之后所有脚本任务排队等死。

修法：`stopNativeScript()` 与 `clearScriptObjects()` 里的原生调用都包
`try / catch (UnsatisfiedLinkError)` 并打一条 `Log.w`。修完实测
`script_pool` 从 `0/5 → 跑完回到 0/5`（修前 `2/3 → 3/2`）。

诊断要点：这类"任务卡住"先看 `adb logcat -b crash`，崩溃发生在脚本子进程
（`com.wumin.wuminpy:script_N`）而不是主进程，主进程看起来完全正常。

### 12. 「Attempt to delete global reference as local JNI reference」—— 表现为调用超时

2026-12-03 在 PKR110（Android 16 / API 36）上首次跑验证时，凡是**传 Java 对象当实参**
的调用全部超时（`Str.valueOf(42)` 正常、`Str.valueOf(obj)` 卡死，`arr.add(obj)`、
`javabridge.is_instance(Int(1), "java.lang.Object")` 也一样），套件报告「已执行 44 个
用例」却永不写汇总。

不是死锁 —— 进程被 ART **abort** 了。`/data/tombstones/tombstone_NN` 里是

```
signal 6 (SIGABRT)
Abort message: 'Attempt to delete global reference as local JNI reference'
    #00 art::JNI::DeleteLocalRef
    #01 ... libwuminpy.so   ← TypeConverter::toJavaArray
    #02 ... libwuminpy.so   ← py_call_static
```

两处成因相同：`_JniObject` 持有的是 **global ref**，但被当成局部引用交给了
`DeleteLocalRef` / `LocalRefGuard`。

1. `type_converter.cpp` 的 `toJava()` 对持有者原本 `return JniRef::handle(obj);`（全局），
   而 `toJavaArray()` 随后 `DeleteLocalRef(jitem)`。改为 `return env->NewLocalRef(...)`
   —— 回到「JNI 函数返回局部引用」的约定，代价是每个对象实参多一次 `NewLocalRef`（约 50 ns）。
2. `python_module.cpp` 的 `is_instance` 用 `JniRef::handle(py_obj) ? nullptr : raw` 判归属，
   而 `py_obj` 是 `JavaObject` **包装**（`handle` 为空），`resolveRef` 内部却返回了它
   `.ref` 持有者的全局引用 → guard 删除它 → 同样 abort。改为显式判断「结果是不是借来的」
   （包装自身或其 `.ref` 是持有者即为借用）。

定位技巧：`Android 16` 上 tombstone 需要 root 读；若手头没有 root，先 `-NoStrip` 出带
符号的 `.so`，再用 `llvm-addr2line -e <so> -f -C -i <帧地址>` 解栈，比猜快得多。
另外 `python_eval` 超时（`内嵌执行超时（60000ms）`）在本项目里**既可能是死锁、也可能是
进程自杀**，两者只能靠 tombstone / logcat 区分。
