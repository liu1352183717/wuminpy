# 结构迁移 Spec 轴审查报告

- **审查范围**：`16bf7f7fa3476b928148ea8dfc15097cb3c39df7`（BASE）.. `d1bbfb0b1dcb7602eae15582961d01a1bfa326a0`（HEAD），21 个提交、449 个文件。不审 `legacy/`（移出版本控制的清理）与 `prefix/`（vendored Python 运行时）。
- **依据**：`wuminpy/docs/project-restructure-plan.md`（下称 plan，683 行）；对照 `wuminpy/docs/module-map.md`、`wuminpy/modules/README.md`、`wuminpy/settings.gradle.kts`、`wuminpy/build.gradle.kts`、各模块 `build.gradle.kts` 与实际源码树。
- **方法与口径**：行数一律为「文件总行数（含空行、不含末尾换行）」，用 `Get-Content <file> | Measure-Object` 逐文件累加；该口径已用 BASE 的 `app/.../wuminpy/agent`（13 文件 4880 行）与 `app/.../wuminpy/trigger`（9 文件 1528 行）与 plan 的包级数字对齐验证。文件位置一律指 HEAD 工作树；行号指 plan/文件自身行号。
- **结论一句话**：**阶段 0/1/3/4 与 §7 的硬约束性声明全部成立，C1–C4 未发现违反；偏差集中在「文档数字不实 / 文档未同步 / 残留空目录」，共 11 项（中 6、低 5），无阻塞级问题，不影响收尾。**

---

## 一、声明 vs 实际

### 阶段 0：零风险清理（plan:304-326）

| # | 声明原文 / 位置 | 实际（证据） | 判定 | 影响 |
|---|---|---|---|---|
| 0.1 | 「`legacy/` 移出版本控制」「`git ls-files legacy` 为 0」(plan:312,319) | `git ls-files -- legacy` 输出 0 行；HEAD 跟踪 `legacy/` 文件数 = 0 | 符合 | 无 |
| 0.2 | `.gitignore` 加 `legacy/`、`*.so.bak_*` (plan:315) | `wuminpy/.gitignore:20` = `legacy/`；`:23` = `*.so.bak_*` | 符合 | 无 |
| 0.3 | 保留 `backup/`，被门禁依赖 (plan:306-307,316) | `wuminpy/backup/` 存在；引用点：`tests/bridge/check_diag_switch.py:37`（`backup/libwuminpy_nodiag.so`）、`tests/bridge/bench_baseline.json:5-10`（6 个 `backup/bench_*.json`）、`tools/quality_gate.py:350,352`（`backup/diag_switch_binary_check.json`） | 符合 | 无 |
| 0.4 | 仓库跟踪 30.03 MB → 27.71 MB (plan:321) | `git ls-tree -r -l` 求和：BASE 31,539,405 B = 30.08 MiB；HEAD 29,190,673 B = 27.84 MiB（差 0.05 / 0.13 MiB，<0.5%） | 符合（口径 MiB，差 0.4%） | 无 |

### 阶段 1：磁盘分组（plan:328-369）

| # | 声明原文 / 位置 | 实际（证据） | 判定 | 影响 |
|---|---|---|---|---|
| 1.1 | `relocated()` 辅助 + 16 个模块 `projectDir` 重定向 (plan:333-351) | `settings.gradle.kts:77-80` 定义 `relocated()`；`:83-109` 共 19 个 `relocated()` 调用（原 16 个 + 后续新增 `ai-core`/`trigger`/`agent`），目录逐一存在：`modules/api/{core-api,ai-api,plugin-api}`、`modules/base/{runtime-shared,host-config}`、`modules/runtime/{plugin-runtime,auto,auto-inspector,ai-core}`、`modules/bridge/{python-bridge,plugin-sdk}`、`modules/feature/{ai,codeeditor,merminal,apk-builder-core,git,debug,agent,trigger}`；根 `include` + plugins `include` 见 `:112-121` | 符合 | 无 |
| 1.2 | 根目录模块 **23 → 5**（`app` `modules` `plugins` `python` `standalone-template`）(plan:362,591,658) | HEAD 顶层**恰好 5 个**目录：`wuminpy/app`、`wuminpy/modules`、`wuminpy/plugins`、`wuminpy/python`、`wuminpy/standalone-template`（其中带 `build.gradle.kts` 的只有 app/python/standalone-template 3 个）。**BASE 实测 19 个**含 `build.gradle.kts` 的模块目录（+5 个 plugins 子模块 = 24 个 Gradle project），**「23」无法复现** | 「5」符合；「23」无法核实（口径不明） | 指标不可复现，不影响结果 |
| 1.3 | 阶段 0.2「删除空目录」（plan:313 只列 1 处） | 仍残留 5 个空目录：`app/src/main/java/com/wumin/wuminpy/trigger`、`app/src/test/java/com/wumin/wuminpy/agent`、`modules/feature/codeeditor/src/main/res/xml`、`modules/feature/merminal/src/main/assets/bin/{armeabi-v7a,x86,x86_64}`（git 不跟踪空目录，故不在 diff 中） | 偏差（低） | 仅本地目录观感 |
| 1.4 | C2：磁盘移动不改 `project(":xxx")`（plan:330-331,591） | `git diff BASE..HEAD -- '*.gradle.kts'`：删除 `project()` 行 15 行（14 行为三模块改名替换、1 行为阶段 4 的 `:ai`→`:ai-core`），新增行均为改名替换/新模块；**无任何因磁盘移动而改的既有引用** | 符合 | 无 |

### 阶段 2：拆 app 能力包（plan:371-434）

| # | 声明原文 / 位置 | 实际（证据） | 判定 | 影响 |
|---|---|---|---|---|
| 2.1 | 拆出 `:trigger`「9 文件 1528 行」(plan:398,429,592) | BASE `app/src/main/java/com/wumin/wuminpy/trigger`：9 文件 1528 行（精确一致）；HEAD `modules/feature/trigger/src/main` 9 文件 1515 行（拆分后小改） | 符合（BASE 口径） | 无 |
| 2.2 | 拆出 `:agent`「12 文件 4880 行」；`McpKeepAliveService` 99 行留 app (plan:403-405) | BASE `app/.../wuminpy/agent`：**13 文件** 4880 行（含 `McpKeepAliveService`，计划口径 4880=4781+99 自洽）；`McpKeepAliveService.java` HEAD 实测 **87 行** | 偏差（低）：文件数 12 vs 13、Mcp 行数 99 vs 87 | 文档数字小误差 |
| 2.3 | app **19062 → 11505 行（-40%）**(plan:428)；§8 又写 **11610 行（-39%）**(plan:592,657) | BASE `app/src` 下 java+kt：97 文件 **19072 行**（与 19062 差 +10，0.05%，口径 = app/src 全部 java+kt 含 test/androidTest）；HEAD 70 文件 **11745 行**（main 63 文件 11441 + test 6 文件 278 + androidTest 1 文件 26）。11505 差 -240（-2.0%），11610 差 -135（-1.2%）；且 11505 与 11610 互斥 | **偏差（中）**：实测值既不等于 11505 也不等于 11610，plan 内部两处自相矛盾 | 结论「app 显著瘦身」成立（-38.4%），但引用具体行数会踩空；需统一口径并重测 |
| 2.4 | 4 个跨包公共类上移且**保持原包名**（plan:390-396） | `modules/base/runtime-shared/src/main/java/com/wumin/wuminpy/components/{ComponentManager,ArchiveGuard}.java` 均 `package com.wumin.wuminpy.components`；`modules/runtime/auto/src/main/java/com/wumin/wuminpy/events/{NotificationWatcher,EventNotifier}.java` 均 `package com.wumin.wuminpy.events`；Manifest 引用未断：`app/src/main/AndroidManifest.xml:425`（NotificationWatcher）、`:407/:411/:435/:440/:445/:449`（trigger 组件）、`:458`（McpKeepAliveService） | 符合 | 无 |
| 2.5 | 未做的包仍留 app：`apkbuilder/` 1606、`components/` 193、`ui/` 3624、`drawer/` 623 (plan:408-415) | HEAD `app/.../wuminpy/` 下：`ui/` 22 文件、`drawer/` 4、`components/` 1（`ComponentsActivity`）、`apkbuilder/` 7；另有 `events/` 1（`EventReceivers`）、`agent/` 1（`McpKeepAliveService`）、`trigger/` 空 | 符合 | 无 |
| 2.6 | 技术债「`:agent → :merminal` 横向依赖」当时存在（plan:417-423） | 阶段 2 时点声明，后续阶段已消除（见 4.4）；`modules/feature/agent/build.gradle.kts:45-47` 保留注释说明 | 符合（历史声明） | 无 |

### 阶段 3：契约模块改名 -api（plan:436-468）

| # | 声明原文 / 位置 | 实际（证据） | 判定 | 影响 |
|---|---|---|---|---|
| 3.1 | 3 个目录改名 (plan:450) | `modules/api/core-api`、`modules/api/ai-api`、`modules/api/plugin-api` 存在 | 符合 | 无 |
| 3.2 | settings include 3 处 (plan:451) | `settings.gradle.kts:83-85` | 符合 | 无 |
| 3.3 | 依赖声明全局替换 **14 处** (plan:452) | `git diff` 中改名相关 `project()` 删除行恰 **14 行**（host-core 7 / ai-contract 2 / plugin-contract 5），新增 14 行新名（另有 1 行 `:ai`→`:ai-core` 属阶段 4） | 符合 | 无 |
| 3.4 | 门禁 forbidden 字符串 **2 处** (plan:453,456-459) | `wuminpy/build.gradle.kts:51-58` forbidden 列表含 `"project :ai-api"`、`"project :core-api"`（BASE 为 `:ai-contract`/`:host-core`，已同步）；`:60` allowed `project :auto`；任务注册 `:98`、`check` 依赖 `:106` | 符合（静态可见；实际跑门禁由构建任务验证） | 无 |
| 3.5 | 同步 **10 个** `docs/*.md` (plan:454) | `git diff --name-only BASE HEAD -- wuminpy/docs` 恰 10 个 `.md`（apk-builder / code-review-standard / design-patterns-plan / module-map / project-overview / project-restructure-plan / refactor-roadmap / runtime_modularization_plan / standalone-runtime-architecture / 架构演进） | 符合 | 无 |
| 3.6 | namespace 保持原值未改 (plan:464-468) | `modules/api/core-api/build.gradle.kts` namespace `com.wumin.host.core`；ai-api `com.wumin.ai.contract`；plugin-api `com.wumin.plugin.contract` | 符合 | 无 |
| 3.7 | 旧名不再作为现行模块名 | 全仓 `git grep -E 'host-core|ai-contract|plugin-contract'`（排除 legacy/prefix）：docs 仅历史说明（plan 多处、`modules/README.md:102`）——可接受；**但 `wuminpy/app/src/main/assets/bridge_packages.json:82` 仍有 `"ai-contract"`、`:148` 仍有 `"plugin-contract"`**（`wumin_ai`/`wumin_plugin` 包的 `java_modules` 数组）。该文件在本次 21 提交中**未被修改**；grep 证实当前无 Java/Kotlin 消费 `java_modules`（`BridgePackagePolicy` 只读 `scope`/`template_feature`/`packaging_error`），`docs/runtime_modularization_plan.md` 称其为「策略唯一来源」 | **偏差（中）** | 当前无功能影响；但作为策略源文件残留已不存在的模块名，后续若有人按它取模块会直接失败，且与「改名已同步」的收尾叙述冲突 |

### 阶段 4：AI 域整合（plan:470-516）

| # | 声明原文 / 位置 | 实际（证据） | 判定 | 影响 |
|---|---|---|---|---|
| 4.1 | `:ai-core` **1497 行**，4 类：AIAgentBridge 685 / AIMemoryStore 526 / VectorStore 276 / AIAgentTaskPusher 10 (plan:479-486) | 实测 4 文件 **1466 行**：`AIAgentBridge.java` 672、`AIMemoryStore.java` 508、`VectorStore.java` 276（一致）、`AIAgentTaskPusher.java` 10（一致） | 偏差（低，-2%） | 文档数字小误差 |
| 4.2 | 包名保持 `com.wumin.ai`（Python 按全限定名引用）(plan:488) | 4 个类 `package com.wumin.ai`；Python assets 中 `com.wumin.ai.AIAgentBridge`、`com.wumin.ai.AIMemoryStore` 均可解析到 `modules/runtime/ai-core` | 符合 | 无 |
| 4.3 | `:python` 脱离 `:ai`，改依赖 `:ai-core`；`:ai` 用 `api(:ai-core)` (plan:491-503) | `python/build.gradle.kts:150-159`：`:python-bridge`/`:runtime-shared`/`:core-api`/`:host-config`/`:ai-api`/`:plugin-api`/`:plugin-sdk`/`:ai-core`，**无 `:ai`**；`modules/feature/ai/build.gradle.kts:34-36` `api(:ai-api)` + `api(:ai-core)`。classpath 实跑由构建任务验证 | 符合（静态） | 无 |
| 4.4 | `:ai` 6947 行、UI 4701 行 (plan:478) | BASE `wuminpy/ai` 16 文件 **7008 行**；HEAD `feature/ai` 5408 + `ai-core` 1466 = 6874 行 | 偏差（低） | 文档数字小误差 |

### 阶段 5 / §7：明确不做（plan:518-579）

| # | 声明原文 / 位置 | 实际（证据） | 判定 | 影响 |
|---|---|---|---|---|
| 5.1 | 不拆 `:python`（plan:518-564,594,666） | `wuminpy/python` 仍在根目录，`src/main` 15 文件 2370 行；`python/build.gradle.kts` 无拆分后的新模块 | 符合 | 无 |
| 5.2 | §7 其余各项未做 (plan:568-579) | 三个契约模块仍独立；`ui/` 仍在 app；`apkbuilder` 与 `apk-builder-core` 未合并（app 7 文件 + core 15 文件）；Java 包名未改（仅 plan 明确记载的 `TerminalTcpBridge` 改包）；`:codeeditor` 未再拆；`:runtime-shared` namespace 未改 | 符合 | 无 |

### 计划外追加（plan:596-649）

| # | 声明原文 / 位置 | 实际（证据） | 判定 | 影响 |
|---|---|---|---|---|
| 6.1 | `AgentTools` **3064 → 798 行（-74%）** (plan:600,656) | `modules/feature/agent/src/main/java/com/wumin/wuminpy/agent/AgentTools.java` 实测 **790 行**（-8，-1%）；拆分出新类 11 个（AgentShellRuntime 490 / AgentVisionRuntime 687 / AgentUiTree 555 / McpProtocol 220 / AgentCustomTools 193 / ExecutionTools 145 / ImageColorTools 150 / RemainingTools 208 / UiActionTools 137 / UiReadTools 112 / VisionTools 101）+ 原 `AgentTasks*` 族 | 偏差（低）：798 vs 790；plan 称「14 个类」，实际新增拆分文件 11 个 | 结论「上帝类已拆」成立 |
| 6.2 | 补 **91 个**单元测试，明细 agent 28 / merminal 26 / trigger 9 / ai-core 8 (plan:618-627,659) | 实测 `@Test`：`:agent` **28** ✓、`:merminal` **24**（声明 26；含 androidTest 的 `ExampleInstrumentedTest` 为 25）、`:trigger` **9** ✓、`:ai-core` **8** ✓ → 新模块合计 **69**；全仓 `@Test` 合计 **124**；plan 自身明细合计 = 71 ≠ 91；「原有 61」亦无法复现（非新模块合计 55） | **偏差（中）**：91 与其明细表、实测三方不一致 | 测试确有大幅补强，但「91」这个数字不可对账 |
| 6.3 | 消除 `:agent → :merminal` 横向依赖：`TerminalByteSink` 接口 + `TerminalTcpBridge` 移入 `:runtime-shared`（包名 `com.wumin.terminal`）+ `TerminalSession` 实现接口 (plan:636-649) | `modules/feature/agent/build.gradle.kts:33-47` 无 `:merminal`（注释 45-47 说明）；`modules/base/runtime-shared/build.gradle.kts` 零 project 依赖；`TerminalByteSink.java`（interface, `modules/base/runtime-shared/.../com/wumin/terminal/`）；`TerminalTcpBridge.kt` 同包、字段类型 `TerminalByteSink?`；`modules/feature/merminal/.../TerminalSession.java:22` `implements com.wumin.terminal.TerminalByteSink`；`:agent` 内 `com.wumin.merminal` 引用 **0 处**（`git grep`）；`modules/feature/merminal/build.gradle.kts:94-95` 仅 `:core-api`/`:runtime-shared` | 符合 | 无（引用点 VSCodeBridge.java:15/89/107、AgentServer.java:418/420、TerminalService.kt:3/106/132/136 已同步） |

### §8 最终指标与文档一致性（plan:651-671）

| # | 声明原文 / 位置 | 实际（证据） | 判定 | 影响 |
|---|---|---|---|---|
| 7.1 | C++ 最大单文件 2502 → **871 行** (plan:655) | `wuminpy/**/*.cpp`（排除 legacy/prefix）最大 = `python/src/main/c/invoke/fast_invoke.cpp` **836 行**；2502 未复核（基线侧） | 无法核实（口径不明：836 vs 871） | 不影响结论方向 |
| 7.2 | 仓库跟踪 30.03 → 27.73 MB (plan:660) | 30.08 → 27.84 MiB（见 0.4） | 符合（<0.5%） | 无 |
| 7.3 | `module-map.md` 反映当前模块 | 已在区间内更新（10 docs 之一），但**只做了改名替换**：模块表 `module-map.md:97-111` **未收录 `:agent`、`:trigger`、`:ai-core`**；`:102` `:ai` 仍描述为「AI UI, agent bridge, and runtime」（bridge/memory 已迁 `:ai-core`）；`:35` 仍写 `:core`（BASE 即存在的幻影模块名，非本次引入） | **偏差（中）** | module-map 作为「模块地图」缺 3 个本次新建模块，误导读者 |
| 7.4 | `modules/README.md` 与代码一致 | `:45` `:agent` 依赖列**仍含 `:merminal`**，与同文件 `:99`「已消除」自相矛盾；行数表 stale：`:ai-api` 131/实测 127、`:ai-core` 1,501/1466、`:agent` 5,785/5641、`:ai` 5,523/5408、`:trigger` 1,538/1515、`:app` 11,673/11745、`:python` 2,322/2370；`:100` AgentTools 798/实测 790；`:101` 91 测试见 6.2 | **偏差（中）** | 技术债/模块说明页数字与代码脱节，且有一处自相矛盾 |
| 7.5 | §3.2「实际模块树（阶段 1 后）」 | 树中 `java-bridge`、`python-sdk`、`ai-chat`、`ai-agent`、`editor`、`terminal`、`apkbuilder`、`components`、`debugger` 均**不存在**（实际为 python-bridge、无 python-sdk、ai、agent、codeeditor、merminal、apk-builder-core、无 components 模块、debug）；且混入阶段 5 未做的 `python-runtime`/`python-service` | 偏差（低，标题称「实际」） | 文档可读性 |
| 7.6 | §6 阶段 5 表格 | `plan:558` 出现无表头的 `------|------|------|` 残行（表格损坏） | 偏差（低） | 文档格式 |
| 7.7 | 根 `README.md` 模块描述 | 根 README 仅链接 `wuminpy/docs/module-map.md`，无模块数量/行数声明 | 符合 | 无 |

---

## 二、硬约束 C1–C4 逐条判定

| 约束 | 要求 | 本次核查 | 判定 |
|---|---|---|---|
| **C1**（plan:230-242） | Java 包名 `com.wumin.*` 绝对不能改（Python 按全限定名取类） | Python assets 中 `JavaClass("…")` 引用的 `com.wumin.*` 共 19 个类，全部能在 HEAD 同包解析：`com.wumin.ai.{AIAgentBridge,AIMemoryStore}`→`modules/runtime/ai-core`；`com.wumin.ai.AITerminalBridge`→`feature/ai`；`com.wumin.core.{AppContext,UiUtils}`→`base/runtime-shared`、`{PermissionUtils}`→`bridge/python-bridge`；`com.wumin.python.*`（DexLoader/FloatyWindow/NativeLibLoader/UiBatchBuilder）→`bridge/python-bridge`；`com.wumin.ui.*`、`com.wumin.ui2.*`→`bridge/python-bridge`；`com.wumin.auto.{EventCenter,Recorder}`→`runtime/auto`；`com.wumin.git.GitBridge`→`feature/git`；`com.wumin.automation.scheduler.TriggerFacade`→`feature/trigger`。本次唯一的包名变更是 `TerminalTcpBridge` `com.wumin.merminal`→`com.wumin.terminal`（plan:643 明确记载），Python 中 `com.wumin.terminal|merminal|agent|trigger` 引用数 = **0**；拆分类沿用 `com.wumin.automation.tool`。附注：Python 脚本引用的 `com.wumin.python.PermissionInterceptor` 在 BASE 与 HEAD 均不存在（仅 `legacy/obsolete-tests/` 有 `.bak`），属**迁移前既有悬空引用**，与本次无关 | **未违反** |
| **C2**（plan:244-255） | `project(":xxx")` 只在改模块名时动；磁盘移动靠 `projectDir` 重定向 | 16 个模块磁盘移动后，`git diff` 中既有 `project(":…")` 引用**零改动**；全部改动 = 3 模块改名替换 14 处 + 阶段 4 的 `:ai`→`:ai-core` 1 处 + 新增模块引用；`settings.gradle.kts` 统一用 `relocated()` | **未违反** |
| **C3**（plan:257-265） | 移动 assets 要同步 `assets.excludes` / `generateTask.from` / `MergeSourceSetFolders.delete` 三处 | 本次**未移动 assets**：`python/build.gradle.kts` 区间内仅 4 行依赖改动（`152-158`），`sourceSets` assets.excludes（`:114-115`）、`MergeSourceSetFolders` 的 `delete(...)`（`:171-181`）、`generateTask` 的 `from(...)`（`:202-224`）均未变；assets 目录仍在 `python/src/main/assets` | **不适用/未违反** |
| **C4**（plan:267-281） | 依赖目录深度的相对路径（`python/build.gradle.kts:14` `file("../..")`、`:84` `file("../../android-env.sh")`）；移动 `python` 会断 | `python` 未移动，仍在 `wuminpy/python`；上述两行在区间内**未被修改**（`git diff` 无这两行） | **不适用/未违反** |

---

## 三、偏差汇总

| 编号 | 严重度 | 位置 | 偏差 | 证据 |
|---|---|---|---|---|
| D1 | 中 | plan:428 vs plan:592,657 | app 行数三处不一致：11505 / 11610 / 实测 11745（BASE 19072 vs 声明 19062） | 见 2.3 |
| D2 | 中 | `app/src/main/assets/bridge_packages.json:82,148` | 旧模块名 `ai-contract` / `plugin-contract` 未随改名同步；无代码消费 `java_modules`，当前无功能影响 | 见 3.7 |
| D3 | 中 | `docs/module-map.md:97-111`、`:102` | 模块地图缺 `:agent`/`:trigger`/`:ai-core`；`:ai` 描述已过期（bridge/memory 已迁走） | 见 7.3 |
| D4 | 中 | `modules/README.md:45` vs `:99` | `:agent` 依赖列仍列 `:merminal`，与「已消除」矛盾 | 见 7.4 |
| D5 | 中 | `modules/README.md:14,29,45,46,52,58,59` + plan:600,656 | 模块行数与代码不符（ai-api 131/127、ai-core 1501/1466、agent 5785/5641、ai 5523/5408、trigger 1538/1515、app 11673/11745、python 2322/2370、AgentTools 798/790） | 见 7.4、6.1 |
| D6 | 中 | plan:618-627,659 | 单元测试「91」不可对账：明细表合计 71，实测新模块 69（merminal 24 非 26），全仓 @Test 124，「原有 61」不可复现 | 见 6.2 |
| D7 | 低 | plan:362,591,658 | 「23 → 5」的 23 无法复现：BASE 仅 19 个含 build.gradle.kts 的模块目录（含 5 个 plugins 子模块 = 24 个 Gradle project）；「5」可核实 | 见 1.2 |
| D8 | 低 | `app/src/main/java/.../trigger/`、`app/src/test/java/.../agent/`、`modules/feature/codeeditor/src/main/res/xml/`、`modules/feature/merminal/src/main/assets/bin/{armeabi-v7a,x86,x86_64}/` | 移动后仍残留 5 个空目录（git 不跟踪，plan 阶段 0 只清了 1 处） | 见 1.3 |
| D9 | 低 | plan:187-222 | §3.2 标题为「实际模块树」，但用的是未实现的理想名（ai-chat/ai-agent/editor/terminal/apkbuilder/components/java-bridge/python-sdk/debugger），并混入阶段 5 未做项 | 见 7.5 |
| D10 | 低 | plan:558 | 阶段 5 表格损坏（无表头、孤立分隔行） | 见 7.6 |
| D11 | 低 | plan:403-404,655 | `:agent` 文件数 12 vs BASE 13；`McpKeepAliveService` 99 vs 87 行；C++ 最大文件 871 vs 实测 836（口径不明） | 见 2.2、7.1 |

**分级说明**：11 项中「中」6 项全部是**文档数字/文档同步**类，没有任何一项会改变运行期行为或使硬约束失效；「低」5 项为口径/格式/残留目录。未发现 C1–C4 的实质违反。

---

## 四、是否影响收尾

**不影响收尾（无阻塞项）。** 理由：

1. 硬约束 C1–C4 全部未被违反；阶段 0/1/3/4、§7「明确不做」、计划外三项（TerminalTcpBridge 解耦、AgentTools 瘦身、补测试）在代码层面均真实落地，方向与 plan 一致。
2. 三类偏差均可低成本修复且不涉业务代码：
   - 建议收尾前统一重测并回填 plan 的 app / ai / ai-core / AgentTools / 测试数（D1、D5、D6、D11），消除 11505 与 11610 的自相矛盾；
   - 建议同步 `bridge_packages.json` 的 `java_modules` 旧名（D2），并在 `module-map.md`/`modules/README.md` 补 `:agent`/`:trigger`/`:ai-core`、删 `:agent` 依赖列里的 `:merminal`（D3、D4）；
   - 可选：清理 5 个空目录（D8）、修 plan §3.2 与 §6 阶段 5 的表格（D9、D10）。
3. 未核实项仅两处：plan「23」的来源口径、C++ 871 的统计口径；二者不影响任何结论。真机回归按任务约定不在本次范围（迁移期已 7 项 PASS）。

---

### 附：关键取证命令

```
git ls-files -- legacy                      # 0 行
git ls-tree -r -l 16bf7f7 | 求和字节        # BASE 30.08 MiB
git ls-tree -r -l d1bbfb0 | 求和字节        # HEAD 27.84 MiB
git diff -U0 16bf7f7 d1bbfb0 -- 'wuminpy/**/*.gradle.kts' | 统计 project() 增删行
git grep -n 'host-core|ai-contract|plugin-contract' d1bbfb0 -- 'wuminpy/**'   # 仅 docs 历史 + bridge_packages.json
git grep -n 'TerminalByteSink|TerminalTcpBridge' d1bbfb0 -- 'wuminpy/modules/**'
Get-ChildItem <dir> -Recurse -Include *.java,*.kt | Get-Content | Measure-Object   # 行数口径
Select-String -Path **/*.java,**/*.kt -Pattern '@Test' | Measure-Object            # 测试数
```
