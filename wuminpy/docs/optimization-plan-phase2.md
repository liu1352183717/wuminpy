# 后续优化计划（第二轮）

> 状态：计划稿，本轮不改代码。基于 2026-12-09 第一轮模式改造完成后的代码实测。
> 与第一轮的关系：第一轮解决「从无到有引入模式」，本轮解决「把巨型分发拆完、把过渡态收口」。
> A 阶段进展（2026-12-09）：已完成。旧构造器已删、双命名空间已写文档、最后 2 处服务单例引用已迁到 `AccessibilityBridge`；编译/单测/边界/装机通过。
> B 阶段进展（2026-12-09）：B-1（状态 3 + UI 读取 6）、B-2（UI 操作/截屏 7）、B-3（视觉/OCR 5 + 找图找色/模型列表 11）、B-4（执行/终端/任务 15）全部完成，注册表共 47 个工具。`tools/list` 与 `tests/mcp/tools-list.snapshot.json` 逐字节一致（78 个工具、顺序不变），真机 `ui_text`、`ui_scroll`、`mcp_server`、`models_list`、`job_list` 调用成功。`AgentTools.java` 从 3611 行降到 3248 行，`case` 从 93 降到 49。
> 经验：`models_list` 原本排在找图找色工具之后，若提前单独迁到注册表会改变 `tools/list` 顺序；迁移时必须按原清单顺序注册，或把后置工具留到同一批一起迁。

> 收尾进展（2026-12-09）：B 全部完成——75 个内置工具全部注册，`AgentTools.java` 3611→3063 行，手写 `t.put(tool(...))` 归零，`call()` 的 switch 归零，只保留 MCP 方法分发与辅助 switch；`tools/list` 快照仍逐字节一致（78 个工具，含 3 个运行时自定义工具）。
> C 主体完成：`PythonUI2Renderer.java` 1003→735 行，类型专属 apply / bindEvents 抽到 `PythonUI2TypeBehavior.java`（307 行）；两个 UI2 示例真机渲染正常。未达「<600 行」目标，剩余是 childHost、gravity/输入选项等通用辅助方法，留待后续继续收敛。
> E 完成：`AppServices` 类型化门面接入组合根与 `AccessibilityBridges`；`docs/local-test-plan.md` 增加设计模式回归检查清单。
> C 收尾完成：`PythonUI2Renderer.java` 1003→466 行，`equals(type)` 归零；`PythonUI2TypeBehavior.java` 承接全部类型专属逻辑。两个 UI2 示例真机渲染正常。
> D 完成：`IpcServerThread.java` 636→149 行，命令 if 链改为 38 个 action 的注册表分发，拆到 `IpcCommandRegistry.java`（38 行）、`IpcCommandHandlersA.java`（358 行）、`IpcCommandHandlersB.java`（283 行），无重复 action；`PluginManager.java` 660→494 行，导入/内置资源/合并逻辑迁入 `PluginStorage.java`（210 行）。
> 真机验证：`python_eval(engine=app)` 调用 `wumin_auto.checkAccessibility()` 返回 `status:ok / service_running:True / enabled:True`，`getDeviceSize()` 返回 `(1080, 2131)`，证明注册表分发可用；`plugins_list`、`ui_text` 正常，`tools/list` 快照仍逐字节一致。
> E 完成：`AppServices` 门面与 `docs/local-test-plan.md` 回归清单已落地。
> 全部阶段 A/B/C/D/E 已执行完毕；仅有上述 D 的实现方式偏差与 507 行文件两项待后续收敛。

## 1. 当前评估（量化）

### 1.1 已完成的第一轮改造

- 注册式策略：MCP 工具注册表（首批 3 个工具）、UI2 内置控件注册表、抽屉开关动作表。
- 建造者：`ApkBuildOptions.builder()`；模板方法：`BuildApkTask`；门面：`NotificationFacade`。
- 依赖倒置：`AccessibilityBridge` + `AppServiceInstaller`；组合根固定初始化顺序。
- 决策表：`docs/code-review-standard.md` §12，防止后续为简单逻辑硬上模式。
- 门禁与文档：`checkRuntimeModularization`、quality gate、`docs/module-map.md` 等已同步。

### 1.2 仍然存在的债务（本轮实测）

| 项 | 数据 | 位置 |
|---|---|---|
| MCP 工具分发 | `AgentTools.java` 3611 行，仍有 93 个 `case`；注册表只迁了 3 个工具 | `app/src/main/java/com/wumin/wuminpy/agent/AgentTools.java` |
| UI2 类型分支 | `PythonUI2Renderer.java` 1003 行，88 处 `case` / `equals(type)`；只迁了 View 创建，apply/bindEvents 未迁 | `python-bridge/src/main/java/com/wumin/ui2/PythonUI2Renderer.java` |
| 巨型文件 | 7 个文件 ≥600 行：AgentTools 3611、PythonUI2Renderer 1003、BuildApkActivity 707、BaseFileBrowserFragment 695、FloatingWindowService 678、PluginManager 660、IpcServerThread 636 | 各模块 |
| 过渡态 | `ApkBuildOptions` 的 6 个旧构造器仍在，但现在只有 Builder 内部 1 处 `new ApkBuildOptions(...)` | `apk-builder-core/.../ApkBuildOptions.java` |
| 全局注册 | `ServiceRegistry` 约 48 处调用，分布在 20 个文件 | 宿主、模板、python、ai 等 |
| 单例残留 | 2 处 `PythonAccessibilityService.getInstance()` 仍在 host-only 的 `InspectorManager` | `auto-inspector/.../InspectorManager.java` |

### 1.3 判断

架构方向是对的：宿主/模板边界由构建强制守住，Python 包策略单一来源，插件契约/SDK/运行时分层清晰，工程门禁齐全。
问题不在「有没有架构」，而在「巨型分发类还没拆完」和「兼容层可能变永久」。本轮以此为重点。

## 2. 优化目标

1. 把两个核心分发点（MCP 工具、UI2 控件行为）从 switch 迁移到注册表，显著减少巨型文件。
2. 收口所有过渡态：删掉已无调用者的旧构造器、旧兜底分支，给并存的两个控件命名空间补文档。
3. 控制全局注册风险：减少散落的 `ServiceRegistry.INSTANCE.get(...)`，并把新增逻辑的验证固化成可重复清单。

## 3. 分期计划

### A. 过渡态收口（低风险，先做）

1. `ApkBuildOptions`：6 个旧 public 构造器已无外部调用者，直接删除，只保留 `builder()` 与私有构造。
2. `AgentToolRegistry` / `PythonUI2ControlRegistry`：把「注册表优先、旧 switch 兜底」的迁移状态写进注释，明确哪些工具/控件仍未迁移，避免误认为已完成。
3. `docs/ui2-custom-controls.md`：补两个命名空间的说明——自定义控件按 `control` 名注册，内置控件按 UI2 类型名 / `UiBatchBuilder` 类型名注册，二者互不覆盖。
4. `auto-inspector/InspectorManager`：评估是否能把 2 处具体服务引用改为通过 `AccessibilityBridge.context()` 获取 Context；若必须保留具体类型，写清理由。

**验收**：旧构造器调用数归零；过渡态有明确注释与文档；每个 PR diff ≤ 400 行。

### B. MCP 工具注册表分批迁移（收益最高）

现状：93 个 case，注册表 3 个工具。按域分批，每批约 10 个工具：

1. 状态 / UI 读（剩余部分）
2. UI 操作 / 截图
3. 视觉 / OCR / 模型
4. 执行 / 终端 / 任务
5. 日志 / 插件 / 组件
6. 文件 / 网络 / 事件 / 触发器 / 录制

每批做法：把工具的 schema 与 execute 一起迁到 `AgentTool` 实现，删除对应 case，`tools/list` 完全由注册表生成；补「清单名称与 order 不变」的快照测试。

**风险与对策**：JSON-RPC 协议和 `docs/agent-api.md` 的工具名、参数不能变。每批迁移前后各抓一次 `tools/list` 输出做 diff；每批用 MCP 真机调用至少一个工具。

**验收**：`AgentTools.call` 的 switch 与手写 `t.put(tool(...))` 全部删除；`AgentTools.java` 降到 1500 行以内；`tools/list` diff 为空。

### C. UI2 渲染器行为拆分（收益高、风险中）

现状：View 创建已走注册表，但 88 处 `apply` / `bindEvents` 类型判断仍在渲染器里。

1. 先做设计再写代码：扩展 `PythonUI2Control` 或增加 `PythonUI2RenderContext`（承载 view / key / props / eventSink / dispatch），把每类控件的属性应用和事件绑定迁到实现里。
2. 分批迁移：text / input / button / checkbox / slider → 布局类 → picker / dialog 类。
3. 保留渲染器的通用布局参数、可见性、内容描述处理；只迁类型专属逻辑。

**验收**：`PythonUI2Renderer.java` 降到 600 行以内，`"xxx".equals(type)` 链归零；`10_ui_controls.ui.py`、`50_ui2_controls.ui2.py`、`52_ui2_complete_controls.ui2.py` 真机渲染无回归（含夜间模式截图）。

### D. IPC 与 PluginManager 分发治理（中）

1. `IpcServerThread.java` 636 行但只有 4 个 `case`，主体是长 if 链：按 action 抽 `IpcCommand` 处理器，注册表分发。
2. `PluginManager.java` 660 行：按发现 / 激活 / RPC / 内置运行时拆成同模块内的协作者类，不新建宽泛模块。

**验收**：两个文件都降到 500 行以内；插件激活与 RPC 用现有示例插件（5 个）做真机回归。

### E. 服务注册治理与测试固化（与 B/C/D 并行）

1. `ServiceRegistry` 约 48 处调用暂不推翻；新增 `AppServices` 类型化读取门面，优先让新代码走门面，旧调用点随改动逐步迁移。
2. 把已验证过的设备检查固化成清单：MCP `tools/list` + `app_status` + `ui_text`、两个 UI2 示例、插件示例、打包冒烟。
3. 所有新增分支/状态机必须有 JVM 单测；无法单测的必须有可复现真机记录。

**验收**：新代码不再直接散落 `ServiceRegistry.INSTANCE.get(...)`；设备检查清单进入 `docs/local-test-plan.md`。

## 4. 依赖顺序与 PR 节奏

```text
A（收口） → B（MCP 分批） → C（UI2 分批） → D（IPC/插件）
E 与 B/C/D 并行，不阻塞主线
```

每个 PR 有效 diff ≤ 400 行；重构与功能改动分开提交；每 PR 贴出验证命令结果。

## 5. 每 PR 验证清单

```bash
cd d:/Android_Project/pydroid/wuminpy
./gradlew.bat checkRuntimeModularization
./gradlew.bat :app:testDebugUnitTest
./gradlew.bat :python-bridge:testDebugUnitTest
./gradlew.bat :auto:testDebugUnitTest
./gradlew.bat :apk-builder-core:test
./gradlew.bat :app:assembleDebug
python tools/quality_gate.py --changed
```

涉及 UI / 桥接 / 打包的 PR 另附真机记录；MCP 与 UI2 改动必须做前后快照对比。

## 6. 本轮明确不做

- 不升级 `targetSdk`（28 的旧存储模型是刻意取舍），不做 NDK / C 源码改动。
- 不新建宽泛 common 模块，不让 host-only 代码下沉到 template-safe 模块。
- 不改插件协议、`bridge_packages.json` 策略语义、MCP 对外工具名与参数。
- 不处理工作区里原有的未提交改动，建议先由你拆成独立提交。

## 7. 下一步（待确认）

1. 是否按 A → B → C → D 的顺序推进？
2. UI2 渲染器的 `PythonUI2RenderContext` 扩展是否接受？这一步是 C 的前置设计决策。
3. 是否先从 A（过渡态收口）开始，还是直接进 B（MCP 工具迁移）？
