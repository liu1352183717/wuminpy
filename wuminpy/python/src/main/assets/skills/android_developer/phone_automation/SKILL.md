---
name: phone-automation
description: 手机自动化操作指南。教授如何使用 wumin_auto 工具集控制 Android 手机：服务检查、截屏、点击、滑动、输入文字、启动应用等 13 个工具，以及典型的 AI 操作手机流程。当需要让 AI 直接操控手机界面时使用。
version: 1.0
---

# 手机自动化操作技能

## 技能定位

本技能教你使用 `wumin_auto` 模块提供的 13 个手机相关工具。这些工具通过 Android 无障碍服务（AccessibilityService）实现，AI 可以直接截屏、分析 UI 层级、点击、滑动、输入文字，完成端到端的手机操作任务。

**前提条件**：设备的无障碍服务必须已开启并授权给本应用。

## 典型操作流程

在操作手机之前，务必先检查无障碍服务状态：

```text
0. check_accessibility  →  确认无障碍服务已开启
   ↓ 如果未开启
   open_accessibility_settings →  引导用户去设置页开启
   ↓ 已开启
1. current_app_info     →  了解当前前台应用、屏幕分辨率
2. dump_screen          →  获取 UI 层级树，定位目标元素坐标
3. click_at / type_text / swipe_screen →  执行操作
4. screenshot           →  截屏确认操作结果
```

每次关键操作后都应截图确认，避免基于过时 UI 状态做出错误判断。

## 工具分类详解

### 服务检查（前置条件）

| 工具 | 用途 | 关键参数 |
|------|------|----------|
| `check_accessibility` | 检查无障碍服务是否已在系统中开启 | 无 |
| `open_accessibility_settings` | 打开系统无障碍设置页面 | 无 |

这两个工具通过 Java bridge 直接调用 Android API，不依赖无障碍服务 socket，因此即使在无障碍服务未运行时也能正常工作。

### 屏幕信息（感知环境）

| 工具 | 用途 | 关键参数 |
|------|------|----------|
| `screenshot` | 截取当前屏幕，返回文件路径和分辨率 | 无 |
| `dump_screen` | 获取 UI 层级树的文本描述，包含元素坐标 | `max_depth`(默认8), `max_nodes`(默认80) |
| `current_app_info` | 获取前台应用包名、Activity、屏幕分辨率 | 无 |

**使用建议**：
- 截图用于视觉确认，dump_screen 用于获取精确坐标
- 如果 dump_screen 返回的节点太多，减小 `max_nodes` 或增大 `max_depth`
- 注意 `dump_screen` 返回的是简化文本树，不是截图

### 手势操作（操控屏幕）

| 工具 | 用途 | 关键参数 |
|------|------|----------|
| `click_at` | 点击指定坐标 | `x`, `y` |
| `long_click_at` | 长按指定坐标 | `x`, `y`, `duration`(默认1000ms) |
| `swipe_screen` | 从起止点滑动 | `x1`, `y1`, `x2`, `y2`, `duration`(默认300ms) |
| `scroll_screen` | 方向性滚动（上/下/左/右） | `direction`(up/down/left/right) |

**使用建议**：
- 坐标从 `dump_screen` 获取，注意分辨率和坐标范围
- `scroll_screen` 在屏幕中间区域执行，适合浏览内容
- `swipe_screen` 适合精确控制滑动路径
- 每次点击后等待约 500ms-1s 让界面响应

### 文本输入

| 工具 | 用途 | 关键参数 |
|------|------|----------|
| `type_text` | 向当前焦点输入框输入文字 | `text` |
| `find_and_click_text` | 查找包含指定文字的 UI 元素并点击 | `text` |

**使用建议**：
- 输入前先点击输入框使其获得焦点
- `find_and_click_text` 适合点击按钮/菜单等有文字标签的元素
- 输入中文可能受输入法限制，若失败可尝试剪贴板方式

### 系统按键

| 工具 | 用途 |
|------|------|
| `press_key` | 按系统级按键 |

支持的按键名称：
- `back` — 返回
- `home` — 桌面
- `recents` — 最近任务
- `notifications` — 通知栏
- `quick_settings` — 快捷设置
- `power` — 电源菜单
- `enter` — 确认键
- `delete` — 删除键

### 应用启动

| 工具 | 用途 | 关键参数 |
|------|------|----------|
| `launch_app_v2` | 通过包名启动应用 | `package_name` |

## 常用应用包名速查

| 应用 | 包名 |
|------|------|
| 微信 | `com.tencent.mm` |
| QQ | `com.tencent.mobileqq` |
| 淘宝 | `com.taobao.taobao` |
| 抖音 | `com.ss.android.ugc.aweme` |
| 支付宝 | `com.eg.android.AlipayGphone` |
| 美团 | `com.sankuai.meituan` |
| 京东 | `com.jingdong.app.mall` |
| 设置 | `com.android.settings` |
| 相机 | `com.android.camera` |
| 相册 | `com.android.gallery3d` |

## 完整操作示例

### 示例：打开微信发消息

```text
1. launch_app_v2(package_name="com.tencent.mm")  -- 启动微信
2. screenshot()                                    -- 确认已启动
3. dump_screen()                                   -- 获取 UI 树，找到搜索/联系人坐标
4. click_at(x=..., y=...)                          -- 点击目标
5. type_text(text="你好")                           -- 输入消息
6. screenshot()                                    -- 确认结果
```

### 示例：截图并滚动浏览

```text
1. screenshot()                  -- 初始截图
2. scroll_screen(direction="up") -- 向上滚动查看下方内容
3. screenshot()                  -- 确认滚动后的状态
4. dump_screen()                 -- 需要点击时获取精确坐标
```

## 注意事项

1. **无障碍服务**：所有自动化操作依赖无障碍服务，若未开启则全部工具返回失败。
2. **坐标系统**：坐标基于屏幕物理像素，调用 `current_app_info` 或 `screenshot` 可获取当前分辨率。
3. **时序问题**：界面切换需要时间，操作后等待片刻再进行下一步。如果点击无反应，可能是 UI 尚未加载完成。
4. **dump_screen 限制**：`dump_screen` 返回的是简化文本树（最多 `max_nodes` 个节点），可能不包含所有 UI 元素。如有遗漏，增大 `max_nodes` 参数。
5. **安全应用**：某些系统设置页面和银行类应用会阻止无障碍服务操作，这些场景下工具可能失效。
6. **输入限制**：`type_text` 通过无障碍服务输入，部分输入法可能不兼容。

## 相关技能

- 如需了解工具配置和管理的详细方法，请使用 `use_skill(skill_name="dynamic_tools")`。
- 当自动化操作失败或异常时，请使用 `use_skill(skill_name="troubleshooting")`。
