# 会话交接总结（2026-11-18）

## 一、项目与环境

- 仓库：`/root/workspace/wp2/wuminpy`（Android App，包名 `com.wumin.wuminpy`）
- 设备：OnePlus PKR110 / Android 16，App 内嵌 CPython 3.14 + `javabridge`
- 当前版本：**v79**（`ASSET_BUNDLE_VERSION = 79`），APK 在 `/sdcard/Download/DSH-Go/wuminpy_新版.apk`
- MCP 服务：`http://127.0.0.1:8099/mcp?token=...`，token 文件 `/sdcard/Download/DSH-Go/.agent-token`
- 工具数：约 61 个（含找图找色、OCR、YOLO、java_call、python_eval、python_session、script_pool 等）
- 提交历史（最新）：`4e4eb01` UI 优化分析 → `7a87d88` v79 UI 报错结束界面 → `2db6576` v78 → `0965eab` 报错格式

## 二、本次会话完成的内容

### 1. 找图找色（完整能力）
- `image_find`：模板匹配，支持透明模板、多结果、**拉伸网格**（scale_x/y）、**旋转搜索**（angle_min/max/steps）
- `image_find_multi`：一次多个模板
- `feature_find`：SIFT/ORB 特征匹配 + 单应（透视/任意形变）
- `shape_find`：Hu 矩轮廓匹配（旋转/缩放不敏感）
- `color_at` / `color_check` / `color_find` / `color_find_any` / `color_find_regions` / `color_find_multi`
- 常驻 CV worker，热态 5-150ms

### 2. OpenCV 重编（含 features2d）
- OpenCV 5.0.0 用 NDK 重编，新增 `features`/`calib`/`objdetect`/`stereo`
- 得到 `SIFT_create`、`ORB_create`、`findHomography`
- 组件 `opencv-bionic` 更新为 8.5MB（已上传 Release，sha `c83942fe...`）

### 3. Java ↔ Python 桥（重点）
架构：App 进程内嵌 CPython（`libwuminpy.so`，JNI），注册 built-in `javabridge`；脚本进程池 5 个独立进程。

**已做的优化（19µs → 5µs 级别）**
- `fast_invoke.cpp`：首次解析缓存 `jmethodID`，`Call<Type>MethodA` 直调，跳过反射 invoke
- 参数免装箱：Python 参数直接按签名构造 `jvalue`
- 回调缓存：`get_python_object` + `(类型,方法)` 未绑定函数缓存
- 常驻内嵌会话（socket）：`python_eval engine=app` / `java_call` 热态 4-7ms

**修复的严重 bug**
- long 参数全卡死：拆箱用 `Long.longValue` 调 `Integer` 对象 → 改用 `Number.longValue/intValue`
- 首次调用死锁：`registerMethod` 在释放 GIL 时调 Python C-API → 移到 `release.restore()` 之后
- 代理污染：Java 侧代理表 `ConcurrentHashMap`（equals）→ `IdentityHashMap`
- `Class.getName` 取法错误导致报错 `failed to get getName method`
- 会话启动/停止不在主线程 → Toast Looper 崩溃
- UI 脚本回调报错 → 现在会结束界面（`PythonUIActivity.finish()`）
- 进程池账目泄漏 → `reapStale()` 自动回收失效槽位

**性能实测**
| 操作 | 耗时 |
|---|---|
| 空静态调用 | 5.3µs |
| 带参调用 | 12.3µs |
| 实例方法 | 9.3µs |
| 构造对象 | 6.8µs |
| long 参数 | 13.0µs |
| Java→Python 回调 | 16.3µs |
| java_call（MCP） | 中位 4-5ms |

### 4. 测试套件（已入库）

> 本节数字是当时的快照。现行入口已换成 `verify.py`（旧的 `run_all.py` /
> `run_all_windows.py` 已删除），性能数字以 `docs/java-py-bridge.md` 为准。

`tests/bridge/`：`verify.py` 一键运行
- suite_core 32、suite_brutal 18、suite_proxy 15、suite_edge 38
- MCP 层 13 项（java_call/python_eval/python_run/超时恢复/并发/进程池）
- 合计 **20/20 检查、103 应用内 + 13 MCP**
- 运行：`python3 tests/bridge/verify.py`（约 4-5 分钟，brutal 占大部分；`--mode fast` 跳过 brutal）

### 5. 文档
- `docs/java-py-bridge.md`：用法、性能、报错格式、坑
- `docs/ui-optimization-plan.md`：**UI 优化分析（未改代码）**
- `tests/bridge/README.md`

## 三、必须知道的技术细节

### 原生库
- `libwuminpy.so` 是**预编译**放在 `python/src/main/jniLibs/arm64-v8a/`，Gradle **不编 C++**
- 改 `python/src/main/c/` 后必须手动用 NDK 编译替换：

```bash
P=$(dirname $HOME)
LIBDIR=$(dirname $(python3 -c "print([l.split()[-1] for l in open('/proc/self/maps') if 'libpython3.14.so' in l][0])"))
ln -sf $LIBDIR/libpython3.14.so $HOME/pybridge/lib/libpython3.14.so   # 重装 App 后路径会变！
cmake -G Ninja -S $HOME/jni_src -B $HOME/jni_build \
  -DCMAKE_TOOLCHAIN_FILE=$HOME/ndk/android-ndk-r29/build/cmake/android.toolchain.cmake \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-24 \
  -DPYTHON_PREFIX_DIR=$HOME/pybridge -DPYTHON_VERSION=3.14
ninja -C $HOME/jni_build wuminpy
llvm-strip --strip-unneeded libwuminpy.so
```
- 源码要先推到 `/sdcard/Download/DSH-Go/jni_src.tar.gz` 再在设备上解包编译

### GIL 规则
- 任何 Python C-API（`PySequence_Fast`/`PyLong_As*`/`PyImport_*`）**必须在持有 GIL 时调用**
- 释放 GIL 的 `ScopedRelease` 区域内只能做 JNI

### 代理（继承/接口）
```python
from wumin.bridge import JavaClass
from wumin.proxy import JavaProxyMeta
Runnable = JavaClass("java.lang.Runnable")
class Task(Runnable, metaclass=JavaProxyMeta):
    def run(self): ...
```
- 必须**继承 Java 接口类**作为基类
- 可用 `_java_super` 调父类；UI 线程回调异常会关闭界面，后台线程异常抛回 Java

### 脚本进程池
- 5 个槽（script_1..5），常驻会话占 1 个
- `script_pool action=status|reset`
- 卡死恢复：`script_pool action=reset`（会同时停会话）

### MCP 常用工具
```python
call("java_call", **{"class": "java.lang.Long", "method": "toHexString", "args": "[255]"})
call("python_eval", engine="app", code="print(1)")     # 内嵌，可用 javabridge
call("python_eval", code="print(1)")                     # 外部进程，隔离
call("python_run", path="/sdcard/PYScripts/x.py")
call("python_session", action="status|start|stop")
```

## 四、已知限制

- `feature_find` 依赖纹理；纯色/重复图案可能匹配失败（用 template/shape 兜底）
- OpenCV 组件包较大（8.5MB），更新需重新上传 Release
- `suite_brutal.py` 耗时约 4 分钟
- 报错信息里 Java 堆栈截断到 6 行
- UI 优化尚未实施（仅分析）

## 五、下一步（建议）

1. **UI 优化 P0**（见 `docs/ui-optimization-plan.md`）：
   - 去掉重复 `_apply_layout_params`（每节点省 5-10µs）
   - 共享监听器（单代理 + 回调表，每控件省 ~140µs）
   - 属性批量应用（每节点 5-6 次 JNI → 1 次）
2. 加帧耗时/挂载耗时埋点，建立基线后再改
3. 其他未做：matplotlib 中文字体、常驻 torch worker、MediaProjection 持久截屏

## 六、回滚与备份

- git tag `pre-bridge-opt`（优化前）
- `/sdcard/Download/DSH-Go/bridge-backup/`：仓库包 + v58 原生库 + v58 APK
