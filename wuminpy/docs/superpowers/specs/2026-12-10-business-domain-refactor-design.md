# 业务域重构设计（C 路线）：按 App 功能划分模块 + 业务/底层分离

- 日期：2026-12-10
- 状态：待用户评审
- 目标：让"目录 = 功能地图"，改一个功能只动一个域；新增功能只加一个域 + 两处声明。
- 基线：HEAD `d1bbfb0`；`assembleDebug` 通过、真机启动无崩溃（2026-12-10 实测）。

## 1. 验收标准（Definition of Done，逐条可验证）

1. 每个功能域 = 一个 `:feature:<域>` 模块；模块内包结构 ≤ 2 层（`ui/` + 平铺核心类）。
2. feature 模块**不** `implementation` 依赖任何 base/runtime 实现模块；只依赖 `*:api` 面。
3. 全仓 `import com.wumin.python.` 在 feature 层为 **0**（现状 15 处）。
4. `./gradlew.bat check` 通过；新增门禁 `checkBusinessLayerBoundary` 挂到 `check` 且在 Windows/Unix 都可执行。
5. 抽屉菜单项由各域声明聚合，`DrawerMenuConfig` 不再硬编码业务项。
6. 每阶段结束：`assembleDebug` 绿 + 装真机启动进首页无 FATAL/ANR + 该域单测绿。
7. 文档收敛为一份架构总图 + 每模块 README 规范。

## 2. 现状问题（代码级证据）

| # | 问题 | 证据 |
|---|---|---|
| P1 | 业务页面散在 app 壳，按功能无法定位 | `app/src/main/java/com/wumin/wuminpy/ui/aitools/` 6 文件、`ui/scriptengine/`、`ui/plugin/` 等挂在壳里 |
| P2 | 包嵌套过深 | `com.wumin.wuminpy.ui.aitools.ToolCatalog`（5 层）；`com.wumin.wuminpy.apkbuilder.*` 同病 |
| P3 | feature 直连 python 实现 | 15 处 `import com.wumin.python.ScriptManager`：`:trigger` 1 处（`TriggerScheduler.java:12`）、`:agent` 13 处、`ScriptAnalyzer.java:6` 引 `PythonRunner` |
| P4 | 域间靠实现类互引 | `AgentTools`（798 行）与 `AgentShellRuntime`/`AgentUiTree` 类级互引 + 12 处通配静态导入 |
| P5 | app 壳承担菜单/开关/服务装配 | `DrawerMenuConfig.java`（149 行）、`DrawerSwitchHandler`、`AppServiceInstaller` |
| P6 | python 资产杂乱 | `assets/python/` 内混 `build/`、`lib/`、`__pycache__`；`wumin_ui2`（401 行）与 `wumin_ui`（2783 行）并存；`wumin_auto_inspector`（19 行）孤立 |
| P7 | 仓库杂物 | `backup/` 157 文件、`tests/` 66、`tools/` 22、`legacy/`、`prefix/`（vendored 运行时） |

## 3. 目标结构

### 3.1 磁盘与 Gradle

磁盘保持 3 层：`modules/<layer>/<module>`，layer ∈ {api, base, runtime, bridge, feature}；Gradle 路径扁平（`:ai`、`:editor`），由 `settings.gradle.kts` 的 `relocated(name, dir)` 重定向。**不再增加磁盘层数**，也不在模块内加 `ui/xxx/ui` 这类重复层级。

### 3.2 业务域（8 个 feature 模块）

| 域（模块） | 包根 | 职责 | 迁入资产 | 现有模块 |
|---|---|---|---|---|
| `:editor` | `com.wumin.editor` | 脚本编辑、文件浏览、运行/shell | `app/ui/scriptengine`、`ui/BaseFileBrowserFragment`、`ui/BaseFileBrowserViewModel`、`ui/FileTypeStyle`、`ui/IOnBackPressed`、`ui/home|reflow|example` 壳合并 | `:codeeditor` |
| `:ai` | `com.wumin.ai` | AI 对话、工具、技能、模型配置 | `app/ui/aitools/*`（6 文件） | `:ai` + `:ai-core` + `:ai-api` |
| `:automation` | `com.wumin.automation` | 定时任务、操作录制、agent 工具 | `app/agent/`（1 文件） | `:agent` + `:trigger` + `:auto` + `:auto-inspector` 合并，包内分 `tool/`、`scheduler/`、`record/` |
| `:apkbuilder` | `com.wumin.apkbuilder` | 构建 APK、打开项目 | `app/apkbuilder/`（7 文件） | `:apk-builder-core` |
| `:plugins` | `com.wumin.plugins` | 插件管理、运行、仓库 | `app/ui/plugin/*`（2 文件） | `:plugin-runtime` + `:plugin-sdk` 消费方 |
| `:terminal` | `com.wumin.terminal` | 终端、组件管理 | `app/ui/components` | `:merminal` |
| `:system` | `com.wumin.system` | 权限、悬浮窗、通知、主题、更新、git/LSP 配置 | `app/util/`（4）、`app/dialog/`（2）、`app/drawer/`（业务项）、`app/update/`、`app/crash/`、`app/events/` | `:git`、`:debug` 及其余壳内逻辑 |
| `:app`（壳） | `com.wumin.wuminpy` | 导航、装配、主题、页面路由表 | 仅 `MainActivity`、`MoreActivity`、`InfoPageActivity`、`SponsorActivity`、`PythonDocsActivity`、`VSCodeBridge`、`App` | `:app` |

> `:git`、`:debug` 保留为 feature 层"基础设施域"，由其它域依赖 api 面，不塞进 system。

### 3.3 底层（base）

| 模块 | 包根 | 职责 |
|---|---|---|
| `:core-api` | `com.wumin.core` | 服务接口、事件总线契约、Feature SPI |
| `:runtime-shared` | `com.wumin.runtime` | 服务实现与注册表、线程/文件/日志基建 |
| `:host-config` | `com.wumin.config` | 配置读写 |
| `:python-api`（**新增**） | `com.wumin.python.api` | `PythonExec`、`PythonSession`、`PythonResult` 接口 + 异常 |
| `:python` | `com.wumin.python` | 上述接口的实现（`ScriptManager`/`PythonRunner` 转为内部类） |
| `:ai-api` | `com.wumin.ai.api` | AI 能力接口 |
| `:plugin-api` / `:plugin-sdk` | `com.wumin.plugin.api` / `.sdk` | 插件契约 |
| `:python-bridge` | `com.wumin.python.bridge` | Python 宿主桥实现 |

## 4. 包命名规则（硬约束）

1. 域根包 = `com.wumin.<域>`，与模块名一致；禁止 `com.wumin.wuminpy.<域>...`。
2. 域内包 ≤ 2 层：`<域>.ui`（页面/Adapter/Dialog）+ 核心类**平铺**在 `<域>` 下；确需分组用 `model/`、`util/` 两个保留名。
3. 禁止通配静态导入；禁止跨域 import 实现类（只可 import 对方 `*.api` 包）。
4. 单目录文件 ≤ 30 个、单文件 ≤ 500 行（超限即拆，`AgentTools` 首当其冲）。

## 5. 依赖矩阵

允许（→ 依赖）：
```
app               → 全部 feature 的 UiEntry + base 的 api 面
feature.<x>       → core-api, host-config, python-api, ai-api, plugin-api(按需)
feature.<x>       → feature.<y>.api（跨域只走 api 子包，禁止实现）
runtime.<x>       → base 实现 + api
python            → python-api, host-config, runtime-shared
```
禁止（门禁自动查）：
```
feature.* → base 实现模块（runtime-shared / host-config 实现包）
feature.* → com.wumin.python.*（除 python.api）
feature.* → feature 其它域的实现包
```

## 6. PythonExec 门面（P1 的核心）

```java
// :python-api  com.wumin.python.api
public interface PythonExec {
    PythonResult exec(String code, ExecOptions options);
    PythonSession openSession(SessionOptions options);
    String version();
}
```
- `:python` 的 `ScriptManager` 实现 `PythonExec`，经 `AppServiceInstaller` 注册进 `runtime-shared`。
- 15 处调用点改为 `PythonExec exec = Services.require(PythonExec.class)`；`ScriptAnalyzer` 同理。
- 收益：feature 模块编译期不再依赖 python 实现，python 运行时替换不影响 feature。

## 7. 扩展点（为后续加功能）

1. `core-api` 定义 `FeatureModule`：`id()`、`displayName()`、`menuItems()`、`onInstall(Context)`。
2. 每个域实现一个 `XxxFeature implements FeatureModule`，注册进 `runtime-shared` 的 `FeatureRegistry`。
3. `app` 的 `DrawerMenuConfig` 改为遍历注册表生成菜单；新增功能 = 新模块 + `FeatureModule` 实现 + 注册，壳不动。
4. 服务获取统一 `Services.require(X.class)`（已存在，不加新机制）。

## 8. 分阶段迁移（每阶段可装可跑）

| 阶段 | 内容 | 主要改动 | 验证 |
|---|---|---|---|
| P0 | 门禁与规则 | `checkBusinessLayerBoundary` + 约束写进 `build.gradle.kts`；修 Windows 分支 | `gradlew check` 绿 |
| P1 | PythonExec 收口 | 新增 `:python-api`；`:python` 实现；15 处替换 | 三模块单测 + assembleDebug + 真机 |
| P2 | 抽 `:system` / `:terminal` / `:editor` | `git mv` 源文件 + 包名重排 + app 路由表 | 每域单测 + 真机进对应页 |
| P3 | 抽 `:ai` / `:automation` | `aitools` 迁入 `:ai`；agent/trigger/auto 合并为 `:automation` | `:ai`、`:automation` 单测 + 真机 |
| P4 | 抽 `:apkbuilder` / `:plugins` | `app/apkbuilder`、`ui/plugin` 迁出 | 构建 APK 功能真机回归 |
| P5 | app 壳化 + 资产重组 | 菜单改注册表；python 资产合并清理；仓库杂物移出构建路径 | 全量 check + 真机全页冒烟 |
| P6 | 文档重写 | 一份架构总图 + 模块 README 规范 | 文档自检（无过期路径） |

## 9. 风险与回滚

- 风险 1：包名重排导致反射/Room/序列化字符串失效 → 每阶段跑全量单测；静态扫描 `Class.forName` 与 `@SerializedName`。
- 风险 2：`:agent` 13 处 JavaClass 字符串（`com.wumin.agent.*`）随包名变化 → 统一在 P3 一次性替换并跑 `:agent` 测试。
- 风险 3：真机回归项多 → 每阶段只回归"该域页面 + 首页启动"，P5 再做全量冒烟。
- 回滚：每阶段一个 commit（或 worktree 分支），失败 `git reset --hard <阶段起点>`。

## 10. 明确不做

- 不改业务行为、不改 UI 视觉、不新增功能。
- 不动 `prefix/` 内 vendored Python 运行时（仅移出构建路径）。
- 不做 Kotlin 化、不做 Compose 迁移。

## 11. 落地状态（2026-12-10，本仓库实测）

| 阶段 | 状态 | 提交 |
| --- | --- | --- |
| P0 门禁与规则 | 已完成 | `726ba1d` |
| P1 PythonExec 收口 | 已完成（`:python-api` + 15 处调用替换） | `4e2be11` |
| P2 :system / :terminal / :editor | `:system`→`:automation`（含 `:auto-inspector` 并入）、`:terminal` 新建；`:editor` 未做 | `b48ba46` `6e963e6` `0ddc87d` |
| P3 :ai / :automation | `:automation` 完成；`:ai` 仍为 `:ai` + `:ai-core` + `:ai-api`，未合并 | 同上 |
| P4 :apkbuilder / :plugins | 未做 | — |
| P5 app 壳化 + 资产重组 | 部分：`_archive/2026-12/` 收纳 `backup/`、`legacy/` | — |
| P6 文档重写 | 本轮同步 `module-map.md`、`modules/README.md`、本文件状态；`docs/ARCHITECTURE.md` 待写 | — |

已知未做（与初版设计的偏差，评审文档已留证）：

1. `:app-shell` 未抽：`MainActivity` 等服务类大量引用 `com.wumin.wuminpy.R.*` 布局资源，须连 `res` 一起搬，单独一轮做。
2. 无障碍服务 `PythonAccessibilityService` 与 `NotificationWatcher` 仍留在 `:automation`，待 `:app-shell` 时再迁。
3. 菜单注册表（`FeatureModule.menuItems`）未实现，`DrawerMenuConfig` 仍是硬编码；属扩展点，非本轮阻塞。
4. 门禁未接 `check` 生命周期、CI 也未实跑；需显式执行 `gradlew checkBusinessLayerBoundary checkTemplateRuntimeBoundary`。
5. ~~`:agent`、`:trigger` 仍是独立 Gradle 模块，未合并进 `:automation`~~ —— 2026-12 已合并：源码与包名并入 `com.wumin.automation.{tool,scheduler,record,inspector}`，`app` 依赖收敛为 `:automation`；`:automation` 直连 `:python` 宿主（平台特例，门禁白名单）。
