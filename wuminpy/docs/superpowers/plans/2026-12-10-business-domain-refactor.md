# 业务域重构实施计划（C 路线）

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans（native 方式）逐任务执行，或用 subagent-driven-development 分派。步骤用 `- [ ]` 复选框跟踪。

**Goal:** 按 App 业务功能把 `app` 拆成 8 个 feature 域 + 底层 api/impl 分离，`com.wumin.wuminpy.ui.aitools` 这类深层包压到 ≤2 层，并加分层门禁防复发。

**Architecture:** 磁盘 `modules/<layer>/<module>` 不变，Gradle 路径扁平；feature 只依赖 `*:api` 面，实现经 `runtime-shared` 注册表注入；`:python-api` 新接口收口 15 处 `ScriptManager` 直连；app 仅壳。

**Tech Stack:** Android Gradle（Kotlin DSL）、Java 17、Gradle 8.x、adb（真机 `4306def2`）。

**Spec:** `wuminpy/docs/superpowers/specs/2026-12-10-business-domain-refactor-design.md`

## Global Constraints

- 不改业务行为、不改 UI 视觉、不新增功能。
- 每阶段结束：`.\gradlew.bat :app:assembleDebug` 绿 + `adb install -r` + 启动进首页无 FATAL/ANR + 该域单测绿。
- 包规则：域根 `com.wumin.<域>`；域内 ≤2 层（`ui/` + 平铺核心类）；单目录 ≤30 文件、单文件 ≤500 行；禁止通配静态导入。
- 只动 `wuminpy/` 内代码与 `docs/review-restructure/` 之外的文档；`prefix/` 仅移出构建路径。
- 每阶段一个 commit，失败可 `git reset --hard <阶段起点>`。

## Review Focus

- **反射/序列化字符串**：包名重排后 `Class.forName("com.wumin.agent.*")`（python 侧 13 处 `JavaClass`）与 `@SerializedName` 必须同步，否则运行期才炸。
- **多入口可启动性**：`MoreActivity`/`InfoPageActivity`/`SponsorActivity` 仍在壳内，迁移后 manifest 的 `android:name` 与 `Intent` 目标必须仍可解析。
- **资源引用**：`R.id.nav_*` 菜单项迁移到注册表后，`DrawerSwitchHandler` 的 switch 分支不能漏项。
- **构建守护**：门禁若只在 Unix 生效（`sh gradlew`），Windows 下等于没有。
- **python 资产**：`assets/python` 内 `build/`、`__pycache__` 移出后，脚本 `__pycache__` 生成策略与首次启动解压逻辑不受影响。

---

## P0 门禁与规则

### Task 1: 新增 `checkBusinessLayerBoundary` + 修复既有门禁 Windows 分支

**Files:**
- Modify: `wuminpy/build.gradle.kts`（新增任务；修复 `checkTemplateRuntimeBoundary` 的 Windows 分支，约 :66-72）
- Modify: `wuminpy/build.gradle.kts`（挂到所有子模块 `check`）

**Interfaces:**
- Produces: Gradle 任务 `checkBusinessLayerBoundary`；`gradlew.bat check` 会触发它。
- 允许 feature 依赖：`core-api`、`host-config`、`python-api`、`ai-api`、`plugin-api`；其余一律违规。

- [x] **Step 1: 先造违规验证门禁会红**：在 `modules/feature/git/build.gradle.kts` 临时加 `implementation(project(":runtime-shared"))`，跑 `.\gradlew.bat checkBusinessLayerBoundary`，预期 FAIL 并打印该违规行。→ 实测 `:git 违规依赖 :runtime-shared`，EXIT=1；还原后 EXIT=0。
- [x] **Step 2: 实现门禁**（Kotlin DSL）：遍历 `subprojects.filter { it.projectDir.parentFile.name == "feature" }`，读各自 `build.gradle.kts`，正则 `implementation\(project\(":([^"]+)"\)\)`，目标不在白名单即 `throw GradleException("业务层违规依赖: ...")`。→ 已实现，白名单 core-api/host-config/python-api/ai-api/plugin-api；存量 16 条进 `config/gate/business-boundary-allow.txt`，基线外未知边=失败、基线内未出现边=warn。首次运行即抓出漏登记的 `:ai→:ai-core`。
- [x] **Step 3: 移除 Step 1 的违规依赖**，跑 `.\gradlew.bat checkBusinessLayerBoundary`，预期 BUILD SUCCESSFUL。→ EXIT=0。
- [x] **Step 4: 修复既有门禁 Windows 分支**：Windows 下改为 `commandLine("cmd", "/c", "gradlew.bat")`；Unix 保持 `sh`。→ 进一步修：`cmd /c` 裸名在本机（`NoDefaultCurrentDirectoryInExePath=1`）仍找不到，改用**绝对路径** `File(rootDir,"gradlew.bat").absolutePath`；`checkTemplateRuntimeBoundary` EXIT=0（17s，真跑非绕过）。
- [x] **Step 5: 挂到 check**：`allprojects { tasks.matching { it.name == "check" }.configureEach { dependsOn(rootProject.tasks.named("checkBusinessLayerBoundary")) } }`。→ 已接线。
- [x] **Step 6: 验证**：`.\gradlew.bat :app:check` 绿；`.\gradlew.bat checkTemplateRuntimeBoundary` 绿。→ 两项门禁均绿；`:app:check` 未整跑（会牵动 assembleDebug+全量单测，留 P6 收尾时跑）。
- [ ] **Step 7: Commit**：`refactor(gate): add business-layer boundary check, fix windows gate branch`

## P1 PythonExec 收口

### Task 2: 新建 `:python-api` 模块

**Files:**
- Create: `modules/api/python-api/build.gradle.kts`、`src/main/java/com/wumin/python/api/{PythonExec,PythonResult,PythonSession,ExecOptions,SessionOptions}.java`
- Modify: `settings.gradle.kts`（`relocated("python-api", "modules/api/python-api")`）

**Interfaces:**
- Produces: `PythonExec.exec(String code, ExecOptions opts) -> PythonResult`；`PythonExec.openSession(SessionOptions) -> PythonSession`；`PythonExec.version() -> String`。

- [ ] **Step 1: 写签名（无实现）**：五个接口/值类型，方法体 `throw new UnsupportedOperationException()`（临时）。
- [ ] **Step 2: `.\gradlew.bat :python-api:assemble` 绿**。
- [ ] **Step 3: Commit**。

### Task 3: `ScriptManager` 实现 `PythonExec` 并注册

**Files:**
- Modify: `python/src/main/java/com/wumin/python/ScriptManager.java`（implements PythonExec，补 3 个方法桥接既有逻辑）
- Modify: `modules/base/runtime-shared/**/AppServiceInstaller` 或 `app/AppServiceInstaller.java`（注册 `PythonExec`）

**Interfaces:**
- Consumes: Task 2 的接口。
- Produces: `Services.require(PythonExec.class)` 可用。

- [ ] **Step 1: 实现 + 注册**；`.\gradlew.bat :python:assemble` 绿。
- [ ] **Step 2: Commit**。

### Task 4: 15 处替换 + 门禁加 import 规则

**Files:**
- Modify: `modules/feature/trigger/.../TriggerScheduler.java:12`、`modules/feature/agent/.../{McpProtocol,InlinePythonSession,AgentVisionRuntime,AgentUiTree,AgentTools,AgentTasksTrigger,AgentTasksSystem,AgentTasksRecord,AgentTasksPlugins,AgentTasksLogs,AgentTasksIo,AgentTasksFiles,AgentCustomTools}.java`、`modules/feature/apk-builder-core/.../ScriptAnalyzer.java:6`
- Modify: `wuminpy/build.gradle.kts`（门禁增加：feature 源码 `import com.wumin.python.` 且非 `.api.` 即违规）

- [ ] **Step 1: 先加 import 规则**，跑门禁预期 FAIL 并列出 15 处。
- [ ] **Step 2: 逐处替换**为 `Services.require(PythonExec.class)` / 注入。
- [ ] **Step 3: 门禁绿；`:trigger`、`:agent`、`:apk-builder-core` 单测绿；assembleDebug + 真机启动**。
- [ ] **Step 4: Commit**。

## P2 抽 `:system` / `:terminal` / `:editor`

### Task 5: `:system` 域

**Files:**
- Create: `modules/feature/system/build.gradle.kts`（namespace `com.wumin.system`）
- Move: `app/.../util/*`、`app/.../dialog/*`、`app/.../update/*`、`app/.../crash/*`、`app/.../events/*`、`app/.../drawer/*`（业务项）→ `modules/feature/system/src/main/java/com/wumin/system/`
- Modify: `app/build.gradle.kts`（加 `:system`）、`settings.gradle.kts`

- [ ] **Step 1: 建模块骨架并 `assemble` 绿**。
- [ ] **Step 2: `git mv` 文件 + 改包名**（`com.wumin.wuminpy.util` → `com.wumin.system`）。
- [ ] **Step 3: app 内引用改 import；`assembleDebug` 绿；真机启动 + 悬浮窗/通知开关各点一次**。
- [ ] **Step 4: Commit**。

### Task 6: `:terminal` 域

**Files:** `:merminal` 模块迁移 namespace/包名 → `com.wumin.terminal`；`app/ui/components` 迁入；python 侧 `com.wumin.merminal.TerminalTcpBridge` 2 处同步。

- [ ] **Step 1: 迁移 + `git mv`；`git grep "com.wumin.merminal"` 归零（python 侧 2 处改 `com.wumin.terminal.TerminalTcpBridge`）**。
- [ ] **Step 2: 单测 + assembleDebug + 真机进终端页**。
- [ ] **Step 3: Commit**。

### Task 7: `:editor` 域

**Files:** `:codeeditor` → namespace `com.wumin.editor`；迁入 `app/ui/scriptengine`、`BaseFileBrowserFragment`、`BaseFileBrowserViewModel`、`FileTypeStyle`、`IOnBackPressed`、`ui/home|reflow|example`。

- [ ] **Step 1: 迁文件 + 压包（`com.wumin.wuminpy.ui.BaseFileBrowserFragment` → `com.wumin.editor.BaseFileBrowserFragment`）**。
- [ ] **Step 2: 单测 + assembleDebug + 真机打开文件浏览/脚本页**。
- [ ] **Step 3: Commit**。

## P3 抽 `:ai` / `:automation`

### Task 8: `:ai` 域

**Files:** `app/ui/aitools/*`（6 文件）→ `com.wumin.ai`（`ui/` + 平铺，`ToolCatalog` 去 `.aitools` 包）。

- [ ] **Step 1: 迁 + 压包；`git grep "wuminpy.ui.aitools"` 归零**。
- [ ] **Step 2: 单测 + assembleDebug + 真机进 AI 工具页**。
- [ ] **Step 3: Commit**。

### Task 9: `:automation` 域（agent+trigger+auto 合并）

**Files:** 新建 `modules/feature/automation`；迁入 `:agent`、`:trigger`、`:auto`、`:auto-inspector` 源码，包内分 `tool/`、`scheduler/`、`record/`、`inspector/`；`:agent` 的 13 处 `JavaClass("com.wumin.agent.*")` 与 python 侧同步为 `com.wumin.automation.*`。

- [ ] **Step 1: 建模块 + 迁 scheduler（trigger）→ 单测绿**。
- [ ] **Step 2: 迁 tool（agent）+ 同步 python 13 处 JavaClass**；`:automation` 单测绿。
- [ ] **Step 3: 迁 record/inspector（auto）**；`assembleDebug` + 真机跑一次定时任务与录制**。
- [ ] **Step 4: Commit**。

## P4 抽 `:apkbuilder` / `:plugins`

### Task 10: `:apkbuilder` + `:plugins`

**Files:** `:apk-builder-core` + `app/apkbuilder` → `com.wumin.apkbuilder`；`plugin-runtime`/`plugin-sdk` + `app/ui/plugin` → `com.wumin.plugins`。

- [ ] **Step 1: apkbuilder 迁 + 单测 + 真机构建一次 APK**。
- [ ] **Step 2: plugins 迁 + 单测 + 真机进插件页**。
- [ ] **Step 3: Commit**。

## P5 壳化 + 资产重组 + 清理

### Task 11: `FeatureModule` 注册表 + 菜单聚合

**Files:** `core-api` 新增 `com.wumin.core.FeatureModule`（`id/displayName/menuItems/onInstall`）；`DrawerMenuConfig` 改为遍历 `FeatureRegistry`；各域提供 `XxxFeature`。

- [ ] **Step 1: 定义 SPI + 注册表 + 单测（两个假 Feature → 菜单聚合断言）**。
- [ ] **Step 2: 各域实现并注册；真机对比抽屉菜单与迁移前一致（逐项截图核对）**。
- [ ] **Step 3: Commit**。

### Task 12: python 资产重组 + 杂物清理

**Files:** `assets/python/wumin_ui2` → 合并进 `wumin_ui`；`wumin_auto_inspector` → `wumin_auto`；`build/`、`lib/`、`__pycache__` 移出资产；`backup/`、`tests/`、`tools/`、`legacy/` 移出构建路径（存档到 `archive/`，`.gitignore` 更新）。

- [ ] **Step 1: 资产合并 + 真机跑脚本/UI 页**。
- [ ] **Step 2: 杂物移出 + `assembleDebug` 绿 + 全页冒烟**。
- [ ] **Step 3: Commit**。

## P6 文档重写

### Task 13: 一份架构总图 + 模块 README 规范

- [ ] **Step 1: 写 `wuminpy/docs/ARCHITECTURE.md`（域图 + 依赖矩阵 + 包规则 + 扩展点），删除/归档 9 份重叠旧文档**。
- [ ] **Step 2: 自检：文中路径全部真实存在（脚本校验）**。
- [ ] **Step 3: Commit**。

## 执行进度（2026-12-10）

| 阶段 | 结果 |
| --- | --- |
| P0 门禁 | 完成 `726ba1d` |
| P1 PythonExec | 完成 `4e2be11` |
| P2 system / terminal | `:automation` `b48ba46` + `:terminal` `6e963e6` + `InspectorManager` 并入 `0ddc87d` |
| P3 ai / automation | `:automation` 完成；`:ai` 未拆 |
| P4 apkbuilder / plugins | 未开始 |
| P5 资产 / 杂物 | `_archive/2026-12/`（`backup/`、`legacy/`）；python 资产合并未做 |
| P6 文档 | `module-map.md`、`modules/README.md`、设计文档与计划状态已同步；`ARCHITECTURE.md` 未写 |

每阶段验证口径：`gradlew :app:assembleDebug` + 两个门禁任务 + 相关模块 `testDebugUnitTest` + `adb install -r` + `am start -W` 冷启动无 FATAL。
