---
name: troubleshooting
description: 故障排查技能。提供 Java-Python 桥接、动态工具加载、脚本执行中的常见错误诊断与解决方案，包含日志分析技巧、调试清单和相关技能指引。当遇到异常、工具不生效或脚本崩溃时使用。
version: 1.0
---

# 故障排查技能

## 技能定位

本技能汇总了开发过程中最常见的错误类型及其诊断方法。当遇到 Java
调用失败、动态工具不生效、脚本执行异常等问题时，可按本指南逐步排查。若问题超出本范围，可结合
`getRecentLogs` 工具获取详细堆栈进一步分析。

## 快速诊断流程

```
出现问题
    ↓
1. 查看 Python 端 stderr 输出（Logcat 过滤 PythonRunner 或 Agent）
    ↓
2. 使用 read_logs 工具获取 Java 侧堆栈
    ↓
3. 根据错误类型匹配下方章节
    ↓
4. 按照建议修复并验证
```

## 一、Java 调用常见错误

### 1. ClassNotFoundException

**错误信息**：`java.lang.ClassNotFoundException: com.example.MyClass`

**原因**：

- 类名拼写错误或路径不正确。
- 类位于未加载的 dex/jar 中。
- 内部类使用了 `.` 而非 `$`（如 `android.view.View$OnClickListener`）。

**解决方案**：

- 核对完整类名，使用 `/` 替换 `.` 在 `Class.forName` 中。
- 对于内部类，确保使用 `$` 分隔符。
- 若为自定义类，确认已打包进 APK 且在正确的 ClassLoader 下。

### 2. NoSuchMethodException

**错误信息**：`java.lang.NoSuchMethodException: methodName`

**原因**：

- 方法名错误。
- 参数类型不匹配（如传入 `int` 但需要 `Integer`）。
- 方法非 `public static`（对于静态调用）。

**解决方案**：

- 检查方法签名是否完全一致，包括参数类型和顺序。
- 使用 `JavaClass` 封装，它自动处理基本类型装箱/拆箱。
- 对于重载方法，尝试显式指定参数类型签名（如 `["int"]` 而非空数组）。

### 3. JAVA_EXCEPTION: ... (Java 侧抛出异常)

**错误信息**：`JAVA_EXCEPTION: java.lang.NullPointerException at ...`

**原因**：Java 方法内部发生运行时异常。

**解决方案**：

- 使用 `getRecentLogs` 查看完整 Java 堆栈。
- 检查传入参数是否为 `null` 或不合法。
- 确保 Java 方法在调用前已正确初始化（如 Context 是否为空）。

### 4. 参数类型转换失败

**现象**：Python 传递 `int` 但 Java 收到 `0` 或错误值。

**解决方案**：

- 显式使用 Java 包装类型：`Integer(42)` 而非 `42`。
- 通过 `JavaClass` 调用方法，它会自动转换。

## 二、动态工具加载与执行问题

### 1. 工具配置未被加载

**现象**：Logcat 中没有 `[动态工具] 已加载: xxx` 日志，AI 无法调用新工具。

**排查步骤**：

1. 确认 JSON 文件位于 `getToolsDir()` 返回的目录（通常为 `/data/data/包名/files/ai_tools/`）。
2. 检查文件扩展名为 `.json`，内容为合法 JSON（可用在线工具校验）。
3. 查看 Agent 启动日志是否有 JSON 解析错误。

### 2. 工具执行时返回错误

**现象**：AI 调用工具后返回 `❌ 工具执行出错`。

**可能原因**：

- `executor` 配置的 `class` 或 `method` 不存在。
- 参数 `args` 数组中的名称与 `parameters.properties` 不匹配。
- Java 方法内部抛出异常。

**调试方法**：

- 在 `dynamic_loader.py` 的 `_execute_tool` 中添加 `print` 打印参数和返回值。
- 直接通过 `javabridge` 手动调用 Java 方法验证。

## 三、脚本执行异常

### 1. 脚本启动后立即退出

**现象**：`runScript` 返回成功，但 `SCRIPT_FINISHED` 广播几乎同时到达。

**排查方向**：

- 检查 Python 脚本是否有语法错误（Logcat 中会打印 `=== 脚本执行异常 ===`）。
- 确认脚本路径正确且文件存在。
- 若为 UI 脚本，检查是否有未捕获的异常导致 Activity 崩溃。

### 2. 导入模块失败

**错误信息**：`ModuleNotFoundError: No module named 'xxx'`

**解决方案**：

- 将自定义模块放入 `/sdcard/pyscripts` 目录（自动加入 `sys.path`）。
- 或在脚本开头手动添加：
  ```python
  import sys
  sys.path.insert(0, "/path/to/module")
  ```
- 确保模块文件名与导入名一致。

### 3. 脚本无法停止

**现象**：调用 `stopScript` 后脚本仍在运行。

**原因**：

- Native 层的停止信号未被 Python 循环检测到。

- 脚本阻塞在长耗时操作（如网络请求无超时）。

**解决方案**：

- 在 Python 循环中定期检查停止标志（如通过 `javabridge` 查询）。

- 为阻塞操作设置超时。

## 四、AI Agent 特有故障

### 1. Agent 一直显示“正在思考…”

**可能原因**：

- LLM API 超时（网络问题或 API Key 无效）。

- 任务队列文件损坏导致 `popNextTask` 返回空。

- `process_task` 线程异常退出但未发送结果。

**诊断命令**（在 Python 环境）：

```python
# 手动调用 API 测试
from core.bridge import java_call_static
config = java_call_static("getConfig")
print(config)  # 检查 api_key 是否正确
```

### 2. Agent 无法解析任务

**错误日志**：`[Agent] 无法解析任务: ...`

**原因**：`ai_tasks.json` 文件内容非 JSON 格式（可能被手动编辑损坏）。

**解决方案**：删除 `/data/data/包名/files/logs/ai_tasks.json` 文件，让系统重新生成。

## 五、日志分析技巧

### 使用 read_logs 工具

AI 可以调用 `read_logs` 工具获取最近日志。你可以请求 AI：“请读取最近的 30 条日志并分析错误”。

### 手动查看 Logcat

过滤关键词：

- `PythonRunner`：Python 环境初始化日志

- `AIAgentBridge`：Java 桥接调用日志

- `FixedMethodMatcher`：方法匹配评分详情（用于调试参数类型问题）

- `[Agent]`：AI Agent 运行日志

**关键日志示例**

```
[Agent] LLM 调用失败: ...              # LLM API 错误
[动态工具] 加载失败: xxx.json          # JSON 解析失败
Java 异常: java.lang.NullPointerException  # Java 侧空指针
```

## 六、常见问题快速索引

| 问题描述              | 	参考章节 |
|-------------------|-------|
| 调用 Java 方法提示类找不到	 | 一、1   |
| 方法签名正确但提示找不到方法	   | 一、2   |
| 动态工具配置后 AI 不识别	   | 二、1   |
| 脚本运行但导入模块失败	      | 三、2   |
| AI 对话卡在“正在思考”	    | 四、1   |
| 如何查看详细错误堆栈	       | 五     |

## 相关技能

- 需要理解 Java 调用机制，请使用 `use_skill(skill_name="android_bridge")`。

- 需要创建动态工具，请使用 `use_skill(skill_name="dynamic_tools")`。

- 需要管理脚本生命周期，请使用 `use_skill(skill_name="script_management")`。