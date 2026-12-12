# Python 运行时架构

Python 运行时由 Java 层、native CPython 层和 Python bridge 包三部分组成。

## Java 层入口

### `PythonRunner`

路径：`python-bridge/src/main/java/com/wumin/python/PythonRunner.java`

职责：

- 初始化 Python 环境。
- 设置 `PYTHONHOME`、`PYTHONPATH`、`LD_LIBRARY_PATH` 等环境变量。
- 加载 `libwuminpy.so`。
- 调用 native `runPython()` 执行脚本。
- 提供停止和清理 native 脚本的入口。

重要方法：

```java
PythonRunner.ensureInitialized(context)
PythonRunner.runFileNative(pythonHome, args, context, isDebug)
PythonRunner.stopNativeScript(scriptId)
PythonRunner.cleanup()
```

`runFileNative` 会向 native 层追加：

- `--external-dir /sdcard/pyscripts`
- 可选 `--debug`

## 普通脚本进程

普通 `.py` 脚本由 `ScriptManager` 分配脚本 id，然后走 `PythonScriptService`。

```text
ScriptManager.runScript(filePath, isDebug)
  -> PythonNavigationImpl.startPythonScriptService()
  -> ScriptProcessPool.execute()
  -> PythonScriptService.launchScript()
  -> PythonRunner.runFileNative(..., ScriptContextWrapper, isDebug)
```

普通脚本使用 `ScriptContextWrapper` 作为 Context，避免脚本进程直接持有主 app Activity。

## UI 脚本进程

`.ui.py` 脚本由 `PythonUIActivity` 承载。

```text
ScriptManager.runScript()
  -> filePath.endsWith(".ui.py")
  -> PythonNavigationImpl.startPythonUIActivity()
  -> PythonUIActivity.onCreate()
  -> PythonRunner.runFileNative(..., activity, isDebug)
```

`PythonUIActivity` 维护：

- `scriptId -> Activity` 映射。
- 当前前台 Activity 引用。
- 停止广播接收器。
- 生命周期观察者注册入口。
- 返回键回调入口。

Python 侧通过 `wumin.context` 获取 Activity，而不是直接访问 Java 静态字段。

## 脚本 id 注入

运行时包装脚本位于：

`python/src/main/assets/python/wumin/build_script.py`

它会解析 `sys.argv`，提取脚本路径、脚本 id 和外部模块目录，并调用：

```python
from wumin.proxy import _set_current_script_id
_set_current_script_id(script_id)
```

之后 Python 层可以通过 `wumin.context.get_current_script_id()` 找到当前脚本 id。

## Python bridge 包

### `wumin`

路径：

- `python/src/main/assets/python/wumin`
- `python/src/main/assets/python/wumin_`

职责：

- Java class/object bridge。
- Java proxy bridge。
- Java 类型转换。
- 动态 Java 包 import hook。
- Android Context 统一入口。

`wumin_` 是源码目录，部分内容会编译成 C 扩展。修改 `wumin/context.py` 这类源码时，需要同步维护 `wumin_`。

### `wumin_ui`

路径：

`python/src/main/assets/python/wumin_ui`

职责：

- UI 脚本辅助层。
- Activity 生命周期观察者。
- View、layout、widget、dialog、floating window 等 UI 封装。

`wumin_ui` 已从旧的 `wumin.pyui` 独立出来，打包时作为独立顶层包处理。

## Context 规范

统一入口：

```python
from wumin.context import (
    get_application_context,
    get_current_activity,
    require_current_activity,
    get_current_context,
    run_on_ui_thread,
    show_toast,
)
```

规则：

- 普通脚本默认使用 Application Context。
- UI 脚本按脚本 id 精确查找 `PythonUIActivity`。
- 没有脚本 id 时，只有当前进程唯一 UI Activity 才允许 fallback。
- UI 包内需要 Activity 时使用 `wumin_ui.activity.get_current_activity()` 或 `wumin.context.require_current_activity()`。

## 停止与完成通知

停止广播：

```text
com.wumin.STOP_SCRIPT
extra: script_id
```

完成广播：

```text
com.wumin.SCRIPT_FINISHED
extra: script_id
extra: error
```

`ScriptManager` 监听完成广播，更新脚本状态并释放进程池资源。
