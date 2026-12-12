---
name: script-management
description: 脚本管理与进程通信技能。教授如何启动、停止 Python 脚本，理解脚本运行模式（后台服务/UI界面），处理脚本生命周期广播，以及配置外部模块搜索路径。当需要管理脚本执行或理解多进程架构时使用。
version: 1.0
---

# 脚本管理技能

## 技能定位

本技能讲解如何通过 `PythonRunner`、`ScriptManager` 和相关服务启动和管理 Python 脚本。脚本可运行在独立进程（后台服务或
UI 界面），并通过广播与主进程通信。掌握这些知识有助于你编写需要执行脚本或与运行中脚本交互的工具。

## 脚本运行模式

| 模式           | 对应组件                   | 适用场景                                   |
|--------------|------------------------|----------------------------------------|
| **后台脚本**     | `PythonScriptService`  | 无 UI 的纯逻辑脚本，如数据处理、网络请求                 |
| **UI 脚本**    | `PythonUIActivity`     | 带用户界面的脚本（`.ui.py` 文件），可创建 Android 布局   |
| **AI Agent** | `PythonAIAgentService` | 专用于 AI 对话 Agent，运行在独立 `:ai_service` 进程 |

## 启动脚本的方式

### 1. 通过 PythonRunner 直接启动

```python
from wumin.bridge import JavaClass

PythonRunner = JavaClass("com.wumin.python.PythonRunner")

# 启动普通脚本
PythonRunner.runFile(context, "/sdcard/pyscripts/my_script.py")

# 启动带外部模块目录的脚本（自动将目录加入 sys.path）
PythonRunner.runFile(context, "/sdcard/pyscripts/my_script.py", "/sdcard/ext_modules")
```

### 2. 通过 ScriptManager 启动（推荐）

ScriptManager 提供统一的管理接口，自动处理进程隔离和状态跟踪。

```python
ScriptManager = JavaClass("com.wumin.python.ScriptManager")
nav = ...  # 获取 PythonNavigation 实例

# 启动脚本（自动判断 UI 或后台）
script_id = ScriptManager.getInstance().runScript(nav, "/path/to/script.py")

# 停止脚本
ScriptManager.getInstance().stopScript(script_id)

# 停止所有脚本
ScriptManager.getInstance().stopAll()
```

### 3. 确保 AI Agent 运行

```python
# 确保 AI Agent 进程已启动（若未运行则启动）
agent_id = ScriptManager.getInstance().ensureAIAgent(nav, "/path/to/ai_agent.py")
```

### 脚本生命周期广播

脚本启动、停止、崩溃时都会发送广播，主进程通过监听这些广播更新 UI 状态。

| Action                      | 	Extra 键	                          | 说明                      |
|-----------------------------|------------------------------------|-------------------------|
| `com.wumin.SCRIPT_FINISHED` | 	`script_id`                       | 	脚本正常结束或崩溃              |
| `com.wumin.STOP_SCRIPT`     | 	`script_id`	                      | 请求停止脚本（由主进程发送）          |
| `com.wumin.AI_RESULT`	      | `task_id`, `result`, `tools_used`	 | AI Agent 返回最终结果         |
| `com.wumin.AI_STATUS`	      | `task_id`, `status`	               | AI Agent 状态更新（如"正在思考…"） |
| `com.wumin.AI_RUN_SCRIPT`	  | `file_path`	                       | AI Agent 请求执行脚本         |

### 在 Python 中发送/监听广播

通过 `AIAgentBridge` 发送状态和结果：

```python
import javabridge

# 发送状态更新
javabridge.call_static(
    "com.wumin.ai.AIAgentBridge",
    "sendStatus",
    ["java.lang.String", "java.lang.String"],
    [task_id, "正在处理..."]
)

# 发送最终结果
javabridge.call_static(
    "com.wumin.ai.AIAgentBridge",
    "sendResult",
    ["java.lang.String", "java.lang.String", "java.lang.String"],
    [task_id, "回答内容", "[\"tool1\", \"tool2\"]"]
)
```

### 外部模块目录

所有通过 `PythonRunner.runFile` 启动的脚本，其 `sys.path` 会自动包含 `/sdcard/pyscripts` 目录。你可以将公共
Python 模块放置于此，供所有脚本导入使用。

### 在脚本中导入外部模块

```python
import sys
# /sdcard/pyscripts 已在 sys.path 中，可直接导入
import my_common_module

my_common_module.do_something()
```

### 为特定脚本指定额外目录

```python
PythonRunner.runFile(context, script_path, "/sdcard/custom_libs")
```

该目录将被添加到 `sys.path` 的开头。

### 停止脚本

### 通过 ScriptManager

```python
ScriptManager.getInstance().stopScript(script_id)
```

### 在脚本内部主动退出

Python 脚本可以通过 `sys.exit()` 自然结束，或者响应 `STOP_SCRIPT` 广播（由 `PythonScriptService` 处理）。

### 进程隔离说明

- 每个脚本运行在独立进程，避免相互干扰。

- AI Agent 运行在 `:ai_service` 进程，与普通脚本隔离。

- UI 脚本运行在 `:ui_script` 进程。

- 主进程负责 UI 和 ScriptManager 状态管理。

### 常见问题

#### Q: 如何判断某个脚本是否正在运行？

A: 通过 `ScriptManager.getInstance().isRunning(script_id)` 查询。

#### Q: 如何获取所有运行中脚本的列表？

A: 观察 `ScriptManager.getScriptListLive()` LiveData，或调用 `getRunningScriptCount()`。

#### Q: 脚本执行时找不到自定义模块？

A: 确保模块位于 `/sdcard/pyscripts` 下，或通过 `runFile` 的第三个参数显式指定目录。

### 相关技能

- 如需调用具体的 Java 方法，请使用 `use_skill(skill_name="android_bridge")`。

- 如需为 AI Agent 添加新工具，请使用 `use_skill(skill_name="dynamic_tools")`。

- 如需排查脚本运行错误，请使用 `use_skill(skill_name="troubleshooting")`。