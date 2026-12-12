---
name: master
description: 技能体系总索引。列出所有可用技能及其适用场景，提供选择指南。当用户首次询问或需求不明确时，应优先加载此技能以了解全局。
version: 1.0
---

# 技能体系总索引

## 可用技能列表

| 技能名称                | 适用场景                             | 核心内容                                      |
|---------------------|----------------------------------|-------------------------------------------|
| `android_bridge`    | 需要从 Python 调用任意 Java/Android API | javabridge、JavaClass、JavaReflector、类型映射   |
| `ui_subclass`       | 需要创建自定义 View 并拦截回调方法             | PythonSubclassFactory、onDraw、onTouchEvent |
| `dynamic_tools`     | 需要为 AI Agent 添加新的可调用工具           | JSON 配置规范、执行器类型、参数定义、工具管理                    |
| `phone_automation`  | 需要 AI 直接操控手机（点击、滑动、输入等）          | wumin_auto、11个手机操作工具、典型操作流程                 |
| `script_management` | 需要启动/停止脚本或理解进程通信                 | PythonRunner、ScriptManager、广播、外部模块        |
| `troubleshooting`   | 遇到异常、工具不生效或脚本崩溃                  | 常见错误诊断、日志分析、调试清单                          |

## 选择指南

### 何时使用 `android_bridge`

- 用户想调用一个尚未通过动态工具暴露的 Java 方法。
- 用户询问如何从 Python 访问 Android 系统类（如 `Build`、`PackageManager`）。
- 用户遇到 `ClassNotFoundException` 或 `NoSuchMethodException`。

### 何时使用 `ui_subclass`

- 用户想在 Python 中自定义 TextView、Button 等控件的绘制或触摸行为。
- 用户询问如何拦截 View 的 `onDraw`、`onTouchEvent` 等方法。
- 用户需要动态创建 Android UI 组件而不写 Java 代码。

### 何时使用 `dynamic_tools`

- 用户想为 AI 助手增加一个新功能（如打开应用、获取电量）。
- 用户询问如何编写工具配置文件（JSON 格式）。
- 用户想知道已有工具的执行器类型和参数传递规则。

### 何时使用 `phone_automation`

- 用户要求 AI 操作手机界面（打开应用、点击按钮、输入文字）。
- 用户需要截图分析当前屏幕状态。
- 用户想让 AI 自动化执行一串手机操作（如打开微信发消息）。
- 涉及屏幕坐标点击、滑动浏览内容、按系统键等操作。

### 何时使用 `script_management`

- 用户需要启动、停止或查询正在运行的 Python 脚本。
- 用户询问脚本如何与主进程通信（广播）。
- 用户遇到脚本导入模块失败，需要了解外部模块目录。

### 何时使用 `troubleshooting`

- 任何其他技能无法直接解决的问题。
- 用户报告“工具不生效”、“脚本崩溃”、“AI 一直思考”等。
- 用户需要查看日志或分析堆栈。

## 组合使用建议

实际开发中，经常需要同时加载多个技能。例如：

- 编写动态工具时，先加载 `dynamic_tools` 了解配置格式，再加载 `android_bridge` 确定可调用的 Java 方法。
- 创建 UI 脚本时，先加载 `script_management` 了解如何启动 `.ui.py` 文件，再加载 `ui_subclass` 实现自定义控件。
- 让 AI 操作手机时，先加载 `phone_automation` 了解工具和流程，再加载 `dynamic_tools` 了解如何扩展更多手机操作工具。
- 排查复杂错误时，先加载 `troubleshooting` 定位问题，再按需加载对应技能获取详细知识。

## 加载方式

通过 `use_skill(skill_name="技能名")` 加载指定技能。例如：

```text
use_skill(skill_name="android_bridge")
```

## 注意事项

- 本索引仅提供概览，具体技术细节请务必加载对应技能获取。
- 技能会持续更新，以实际加载内容为准。