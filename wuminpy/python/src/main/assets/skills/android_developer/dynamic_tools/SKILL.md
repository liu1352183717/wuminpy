---
name: dynamic-tools
description: 动态工具开发指南。教授如何通过编写 JSON 配置文件为 AI Agent 添加新的可调用工具（Function），包括配置规范、执行器类型、参数定义、工具管理和完整示例。当需要扩展 Agent 能力时使用。
version: 2.0
---

# 动态工具开发技能

## 技能定位

本技能教你如何为 AI Agent 添加和管理工具。工具系统分为三层：

| 层级 | 位置 | 说明 |
|------|------|------|
| 静态工具 | `registry.py` | Python 代码定义，内置固化 |
| 预置动态工具 | `tools/builtin/` | JSON 配置文件，随应用打包，优先加载 |
| 用户动态工具 | `getToolsDir()` (通常 `/data/data/包名/files/ai_tools/`) | JSON 配置文件，用户/AI 可自由增删 |

**加载优先级**：预置工具先加载，用户工具后加载。同名工具以先加载的为准（预置 > 用户）。

**去重机制**：动态工具与静态工具同名时，动态工具优先。`get_all_tools()` 确保最终工具列表中不会出现重复名称。

## 配置文件格式

每个工具是一个独立的 JSON 文件，包含以下字段：

| 字段            | 类型       | 必填 | 说明                                    |
|---------------|----------|----|---------------------------------------|
| `name`        | `string` | ✅  | 工具名称，LLM 调用的唯一标识，建议使用蛇形命名如 `open_app` |
| `description` | `string` | ✅  | 工具功能描述，帮助 LLM 理解何时调用                  |
| `parameters`  | `object` | ✅  | 输入参数的 JSON Schema，定义参数类型和必填项          |
| `executor`    | `object` | ✅  | 执行器配置，指定如何执行该工具                       |

### 参数 Schema 规范

遵循 JSON Schema 标准，常用格式：

```json
{
  "type": "object",
  "properties": {
    "param1": {
      "type": "string",
      "description": "参数说明"
    },
    "param2": {
      "type": "integer",
      "description": "参数说明",
      "default": 10
    }
  },
  "required": [
    "param1"
  ]
}
```

## 执行器类型

### 1. java_static — 调用任意 Java 静态方法

```json
{
  "executor": {
    "type": "java_static",
    "class": "完整类名",
    "method": "方法名",
    "args": [
      "参数名数组"
    ]
  }
}
```

- `args` 中的参数名对应 `parameters.properties` 的键，按顺序传递给 Java 方法。
- 参数类型默认为 `String`，若需其他类型，需在调用前由 Python 端进行类型转换。

#### 示例：打开应用

```json
{
  "name": "open_app",
  "description": "通过包名打开指定的 Android 应用",
  "parameters": {
    "type": "object",
    "properties": {
      "package_name": {
        "type": "string",
        "description": "应用包名，如 com.tencent.mm"
      }
    },
    "required": [
      "package_name"
    ]
  },
  "executor": {
    "type": "java_static",
    "class": "com.wumin.ai.AIAgentBridge",
    "method": "openApp",
    "args": [
      "package_name"
    ]
  }
}
```

### 2. java_bridge — 调用 AIAgentBridge 方法

与 `java_static` 类似，但固定调用 `com.wumin.ai.AIAgentBridge` 类，可省略 `class` 字段。

```json
{
  "executor": {
    "type": "java_bridge",
    "method": "getRecentLogs",
    "args": [
      "limit"
    ]
  }
}
```

### 3. python — 调用 Python 函数

**🆕 推荐新格式**（v3）：每个工具一个独立的 `.py` 文件，放在 `ai_tools/py/` 目录下，约定函数名为 `run`。

```json
{
  "executor": {
    "type": "python",
    "module": "工具名（即 .py 文件名，不含扩展名）",
    "function": "run"
  }
}
```

- `module` 就是工具名（也等于 `.py` 文件名），例如工具名 `get_weather` → 模块名 `get_weather` → 加载 `ai_tools/py/get_weather.py`。
- 函数固定为 `run(**kwargs)`，参数从 `kwargs` 中获取。
- `ai_tools/py/` 目录已自动加入 `sys.path`，可直接 `import`。

#### 🆕 示例：系统信息工具

**JSON** (`ai_tools/sys_info.json`)：
```json
{
  "name": "sys_info",
  "description": "获取设备完整系统信息：型号、Android版本、电量、内存、存储",
  "parameters": { "type": "object", "properties": {}, "required": [] },
  "executor": { "type": "python", "module": "sys_info", "function": "run" }
}
```

**Python** (`ai_tools/py/sys_info.py`)：
```python
from wumin.bridge import JavaClass as _JC
import os, datetime

def run(**kwargs):
    info = {}
    Build = _JC("android.os.Build")
    info["型号"] = str(Build.MODEL)
    info["Android"] = str(Build.VERSION.RELEASE)
    ...
    return "\n".join(f"{k}: {v}" for k, v in info.items())
```

**文件结构**：
```
ai_tools/
├── sys_info.json          ← 工具定义
└── py/
    └── sys_info.py        ← Python 实现（run 函数）
```

#### 旧格式（兼容，仍可用）

```json
{
  "executor": {
    "type": "python",
    "module": "tools.builtin_helpers",
    "function": "函数名"
  }
}
```

模块路径相对于 `wumin_ai` 包。

## 现有工具一览

### 服务管理（2个）

| 工具名 | 功能 | 模块 |
|--------|------|------|
| `check_accessibility` | 检查无障碍服务状态 | `tools.auto_helpers` |
| `open_accessibility_settings` | 打开无障碍设置页面 | `tools.auto_helpers` |

### 手机自动化（wumin_auto，11个）

| 工具名 | 功能 | 模块 |
|--------|------|------|
| `screenshot` | 屏幕截图 | `tools.auto_helpers` |
| `dump_screen` | 获取 UI 层级树 | `tools.auto_helpers` |
| `current_app_info` | 当前前台应用信息 | `tools.auto_helpers` |
| `click_at` | 点击指定坐标 | `tools.auto_helpers` |
| `long_click_at` | 长按指定坐标 | `tools.auto_helpers` |
| `swipe_screen` | 滑动屏幕 | `tools.auto_helpers` |
| `scroll_screen` | 方向性滚动 | `tools.auto_helpers` |
| `type_text` | 输入文字 | `tools.auto_helpers` |
| `find_and_click_text` | 查找文字并点击 | `tools.auto_helpers` |
| `press_key` | 按系统键 | `tools.auto_helpers` |
| `launch_app_v2` | 启动应用 | `tools.auto_helpers` |

### 设备与系统（4个）

| 工具名 | 功能 | 模块 |
|--------|------|------|
| `open_app` | 启动应用（Java bridge） | `java_bridge` |
| `device_info` | 获取设备信息 | `tools.builtin_helpers` |
| `clipboard` | 读写剪贴板 | `tools.builtin_helpers` |
| `read_logs` | 读取应用日志 | `java_bridge` |

## 工具管理

系统提供了三个元工具用于管理工具生态：

### save_tool — 创建新工具

AI 可以自行创建工具。**推荐方式**：同时提供 JSON 定义 + Python 代码。

```text
save_tool(name="get_weather", description="查询天气",
          executor_type="python",
          code="# Python 代码")
```

- `name`: 工具名（英文下划线），同时用作 JSON 文件名、`.py` 文件名和模块名
- `code`: **🆕** Python 实现代码。提供后自动保存到 `ai_tools/py/{name}.py`
- `executor_type="python"` + 有 `code` → **自动使用 `{name}.run` 格式**，无需手动填 `executor_method`
- 调用 `reload_tools` 后立即生效

**Python 代码规范**：
- 必须定义 `def run(**kwargs):` 函数
- 参数从 `kwargs` 中获取
- 返回字符串结果

实现位于 `tools.builtin_helpers.save_tool()`，同时写入 JSON 和 PY 文件。

### list_tools — 列出所有工具

列出当前可用的全部工具名称及其来源（静态/预置/用户）。实现位于 `tools.executor._list_tools()`。

### reload_tools — 重新加载工具

修改或新增工具 JSON 后，调用此工具让变更立即生效，无需重启。实现位于 `tools.executor._reload_tools()`。

**典型工作流**：
1. AI 判断现有工具不足以完成任务
2. 调用 `list_tools` 确认没有现成的
3. 调用 `save_tool` 创建新工具 JSON
4. 调用 `reload_tools` 使其立即生效
5. 调用新工具完成任务

## 调试技巧

1. **查看加载日志**：Logcat 中搜索 `[DynamicLoader]`，确认配置文件被正确解析及来源。
2. **测试工具调用**：在对话中直接请求 LLM 使用该工具，观察是否返回正确结果。
3. **检查 JSON 格式**：使用 JSON 校验工具确保格式正确。
4. **查看错误信息**：如果工具执行失败，LLM 会返回包含错误详情的消息，可根据堆栈定位问题。

## 注意事项

- **文件命名**：JSON 文件必须以 `.json` 结尾，文件名任意。
- **参数顺序**：`args` 数组的顺序必须与 Java/Python 方法的参数顺序一致。
- **类型转换**：建议 Java 方法参数全部使用 `String` 类型，在方法内部转换。
- **权限**：若工具需要敏感权限，需在应用中提前申请并授权。
- **同名冲突**：不要创建与已有工具同名的文件，否则会被去重机制忽略。

## 相关技能

- 手机自动化工具的详细使用方法，请使用 `use_skill(skill_name="phone_automation")`。
- 如需了解可调用的 Java 方法详情，请使用 `use_skill(skill_name="android_bridge")`。
- 如需排查工具执行错误，请使用 `use_skill(skill_name="troubleshooting")`。
