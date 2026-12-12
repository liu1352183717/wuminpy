# WuminPy 引入设计模式的实施计划

> 状态：已完成（2026-12-09）。P0、P1.1、P1.2、P1.3、P2、P3、P4 全部实施并验证；APK 已安装到真机。P3 的真实服务连接链路也已验证：启用无障碍服务后 `app_status` 返回 `accessibility:true`，`ui_text` 经 `AccessibilityBridge` 读到 49 行界面文字；文档与 PR 模板已同步。
> 基线：当前工作区有未提交改动（README、build.gradle.kts、settings.gradle.kts、docs/code-review-standard.md 等），实施时以当前工作树为准，不覆盖这些改动。

## 1. 目标

不为「用模式」而重构，只解决三类已经影响后期开发的问题：

1. **加一个功能要改巨型 switch / if 链**——散落分支、schema 与实现双写。
2. **加一个功能要复制样板代码**——线程 + 回调 + 日志、通知版本判断、参数构造器重载。
3. **模块边界靠约定、单测难写**——auto 直接抓服务单例、组合根靠手工顺序注册。

验收口径沿用 docs/code-review-standard.md：改动的逻辑必须有测试；单个 PR 有效 diff ≤ 400 行；新增 public API 与跨模块契约必须有注释；不吞异常；不重建 :core。

## 2. 现状盘点

### 2.1 已有的模式（复用，不要另起炉灶）

| 模式 | 现有实现 | 位置 |
|---|---|---|
| 服务定位器 + 枚举单例 | ServiceRegistry，集中注册在 FeatureBootstrap.init() | runtime-shared/src/main/java/com/wumin/core/ServiceRegistry.java、app/src/main/java/com/wumin/wuminpy/FeatureBootstrap.java |
| 注册式策略 | PythonUI2ControlRegistry + PythonUI2Control 接口 | python-bridge/src/main/java/com/wumin/ui2/ |
| 门面 | TriggerFacade（字符串入参给 Python 用） | app/src/main/java/com/wumin/wuminpy/trigger/TriggerFacade.java |
| 动态代理 | PythonSubclassFactory 的 InvocationHandler | python-bridge/ |
| 观察者 | EventCenter 的 listener 映射 | auto/ |
| 双重检查单例 | LogManager、ScriptManager、PluginManager、PythonRunner | 各模块 |
| 不可变对象（还不是 Builder） | ApkBuildOptions：6 个重载构造器 | apk-builder-core/src/main/java/com/wumin/wuminpy/apkbuilder/ApkBuildOptions.java |

### 2.2 要解决的痛点（已验证的证据）

| 痛点 | 证据 |
|---|---|
| 巨型分发 | app/.../agent/AgentTools.java 共 3621 行，callTool 是几十个 case "xxx"；MCP 方法另有一组 switch。tools/list 的 schema 与 callTool 实现双写，加工具要改两处 |
| 控件分支重复 | python-bridge/.../ui2/PythonUI2Renderer.java 1038 行、113 处 case/equals(type)；python/UiBatchBuilder.java 的 View 类型 switch 与它高度重叠；PythonUI2ControlRegistry 已提供注册入口却没被用足 |
| 开关 if 链 | app/.../DrawerSwitchHandler.java 的 onSwitchChanged、saveSwitchState、loadSwitchConfig、checkPermissionState 各写一遍 id 分发，且多处强转 MainActivity |
| 样板重复 | app/.../apkbuilder/BuildApkActivity.java 有两处 new Thread + new ApkBuilder + mainHandler.post 回调；ApkBuildOptions 的 6 个构造器是参数爆炸 |
| 版本判断散落 | Build.VERSION.SDK_INT >= O 的通知渠道/构造判断同时出现在 EventNotifier、ComponentManager、AccessibilityHealth、PythonAccessibilityService |
| 直接依赖具体类 | auto 模块中 PythonAccessibilityService.getInstance() 有 12 处调用点（AutoRuntime、GestureManager、WaitTaskManager、ScreenCapture、IpcServerThread、AccessibilityHealth），无接口、无法用 fake 单测 |

## 3. 红线（来自现有架构约束）

- standalone-template 只能依赖 python-bridge、runtime-shared、plugin-api、plugin-sdk、plugin-runtime、auto；host-only 代码不得下沉。
- 不为解耦新造一个「大 common 模块」；共享能力放进最小公共模块。
- 每次涉及模板或边界的改动后跑 ./gradlew.bat checkRuntimeModularization。
- AgentTools、BuildApkActivity 留在 app（host-only）；UI2 控件改动在 template-safe 的 python-bridge，必须过边界检查。
- 所有重构保持外部行为/JSON 协议/Python 接口不变；按小步 PR 灰度，旧分支保留为 fallback 直到迁移完成。

## 4. 分期实施

### P0 基线与护栏（不改行为）

1. 记录当前基线：checkRuntimeModularization、:app:assembleDebug、:apk-builder-core:test、:python-bridge:compileDebugJavaWithJavac 的结果。
2. 在 docs/code-review-standard.md 增一张「模式选用决策表」：什么场景用注册表/策略、什么场景用 Builder、什么场景禁止引入模式（一次性逻辑、两个分支以内）。
3. 每个后续 PR 在描述里填：改动文件、是否触及 template-safe 模块、验证命令。

**验收**：基线命令可复现；决策表落地。

### P1 注册式策略替代巨型分发（收益最高）

> 共同做法：定义窄接口 + 注册表；schema/元数据与实现放在一起；tools/list 或菜单由注册表生成。每次只迁一批，未命中走原 switch，最后一批迁完再删旧分支。

1. **MCP 工具注册表**（app/.../agent/）
   - 新增 AgentTool 接口：name()、schema()、execute(JSONObject args)；AgentToolRegistry 负责 register/get/listSchemas。
   - AgentTools.callTool 改为「注册表优先、旧 switch 兜底」；tools/list 改从注册表生成 schema，消除双写。
   - 按域分批迁移：状态/UI → 文件/网络 → 任务/终端 → 视觉/组件；每批一个 PR、每批补 tools/list 与 callTool 的对应单测。
   - 注意 docs/agent-api.md 声明的工具数量与参数必须保持一致，协议不变更。

2. **UI2 控件注册化**（python-bridge/.../ui2/，template-safe）
   - 把 PythonUI2Renderer 的 create/update/bindEvents 分支迁到 PythonUI2Control 实现，用 PythonUI2ControlRegistry 统一注册内置控件。
   - UiBatchBuilder 复用同一注册表，删除重复的 View 类型 switch。
   - 以 PythonUI2Control 已有接口为准，不改 Python 侧控件名与 props 协议；跑 checkRuntimeModularization。

3. **抽屉开关动作表**（app/.../）
   - 新增 DrawerSwitchAction 接口（处理切换/状态读取），用 Map<Integer, DrawerSwitchAction> 替代 DrawerSwitchHandler 的四组 id 分发。
   - 强转 MainActivity 改为窄能力接口（如 KeepScreenOnHost）由 MainActivity 实现，消除直接依赖。
   - 开关行为、权限申请顺序、持久化字段逐一保持不变，补手工验证记录。

**验收**：新增一个工具/控件/开关只需「一个实现类 + 一行注册」；旧入口行为一致；tools/list 输出不回归。

### P2 建造者 + 模板方法消除样板

1. ApkBuildOptions：新增 ApkBuildOptions.builder()，保留全部旧构造器为 @Deprecated 委托实现；BuildApkActivity 与 ApkBuilder 的调用点分批切到 Builder；全量迁移后再删旧构造器。补一份参数默认值/非法包名的单测。
2. BuildApkActivity：把两处「后台线程 + 日志回调 + 成功/失败回主线程」抽成 BuildApkTask（命令/模板方法），Activity 只负责收集参数与渲染 UI；保留 BuildReport.Logger 作为进度回调。
3. 通知：在 runtime-shared 抽 NotificationFacade（门面 + 按 API 版本选择实现的策略），收拢 4 处渠道创建与 Builder 构造；调用方不变。

**验收**：BuildApkActivity 中的 new Thread 归零；通知渠道 ID 与行为不变；ApkBuildOptions 旧 API 在过渡期仍可用。P2 会碰到宿主 UI 与打包链路，验证需含 :app:assembleDebug 与一次真实打包冒烟。

### P3 依赖倒置与组合根（可测性）

1. auto 模块：定义 AccessibilityBridge 接口，覆盖 GestureManager/AutoRuntime/WaitTaskManager 实际用到的方法；PythonAccessibilityService 实现它，通过 ServiceRegistry 注册；12 处直接 getInstance() 改为从注册表取接口。补 fake 实现的行为单测（等待/手势）。
2. FeatureBootstrap：拆成显式 AppServiceInstaller 分组安装（navigation 组、runtime 组、plugin 组），固定 init 顺序；保留 FeatureBootstrap.init 作为唯一入口，不改变注册结果。
3. 迁移期间 ServiceRegistry 的 key 从具体类改为接口，先双注册、后删旧 key。

**验收**：auto 核心逻辑可在无真实 Service 的 JVM 单测中跑通；FeatureBootstrap 的注册清单与迁移前逐项一致；checkRuntimeModularization 通过。

### P4 固化约定

- 更新 docs/module-map.md / docs/standalone-runtime-architecture.md 中新增的注册表与接口位置，防止文档漂移（现有文档已出现过指向已删除 :core 的漂移）。
- PR 模板加勾选项：是否新增分发分支？是否注册化？是否触及 template-safe 模块？验证命令是否贴出？
- 月度回看：统计新增 case 数量是否下降；若某处仍在长分支，优先按 P1 的模式拆。

## 5. PR 拆分建议（按依赖顺序）

| PR | 内容 | 主要文件 | 预估 diff |
|---|---|---|---|
| 0 | 基线验证 + 决策表 | docs/code-review-standard.md | < 100 行 |
| 1 | AgentTool 接口与注册表骨架，迁第一组工具 | app/.../agent/AgentTools.java + 新文件 | ≤ 400 行 |
| 2-4 | 其余工具分批迁移 + 单测 | 同上 | 每批 ≤ 400 行 |
| 5 | UI2 控件迁移 + UiBatchBuilder 去重 | python-bridge/.../ui2/ | ≤ 400 行 |
| 6 | 抽屉动作表 + KeepScreenOnHost | app/.../DrawerSwitchHandler.java | ≤ 400 行 |
| 7 | ApkBuildOptions.builder() + 调用点切换 | apk-builder-core/.../ApkBuildOptions.java、BuildApkActivity.java | ≤ 400 行 |
| 8 | BuildApkTask 抽取 | app/.../apkbuilder/BuildApkActivity.java | ≤ 400 行 |
| 9 | NotificationFacade 收拢版本判断 | runtime-shared/ + 4 个调用点 | ≤ 400 行 |
| 10 | AccessibilityBridge 接口与 12 处替换 | auto/ | ≤ 400 行 |
| 11 | AppServiceInstaller 组合根 | app/.../FeatureBootstrap.java | ≤ 400 行 |
| 12 | 文档同步与 PR 模板 | docs/、.github/pull_request_template.md | < 200 行 |

## 6. 每 PR 的验证清单

```bash
cd d:/Android_Project/pydroid/wuminpy
./gradlew.bat checkRuntimeModularization
./gradlew.bat :python-bridge:compileDebugJavaWithJavac
./gradlew.bat :apk-builder-core:test
./gradlew.bat :app:assembleDebug
```

涉及 UI/开关/打包 UI 的 PR 另附真机或手工验证记录；涉及 Python 包的改动按 docs/development-guide.md 检查 bridge_packages.json 与 assets 合并结果。

## 7. 待确认

1. 是否同意「先迁 MCP 工具、UI2 控件、抽屉开关」这三个 P1 试点，其他阶段随后排期？
2. 是否允许在 runtime-shared 新增 NotificationFacade 这类共享接口（按审查标准需 Owner 参与）？
3. 是否希望每个 PR 都跑完整 :app:assembleDebug（耗时长），还是仅在 P2/P3 的 PR 跑？
4. 当前工作区有未提交改动；实施前是否需要先提交或暂存，避免 diff 混在一起？
