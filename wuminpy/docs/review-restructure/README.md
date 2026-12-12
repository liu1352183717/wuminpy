# 全项目结构迁移审查总报告

| 项 | 内容 |
| --- | --- |
| 审查范围 | `git 16bf7f7fa3476b928148ea8dfc15097cb3c39df7`（BASE）.. `d1bbfb0b1dcb7602eae15582961d01a1bfa326a0`（HEAD），**21 个提交、449 个文件** |
| 审查日期 | 2026-12-10 |
| 被审工作 | 阶段 0–5 全项目模块迁移（16 个模块移入 `modules/`，三个契约模块改名 `-api`，拆出 `:trigger`/`:agent`/`:ai-core`）+ `AgentTools` 按工具族拆分（3064→798 行）+ `TerminalTcpBridge` 收进 `:runtime-shared` + 补单元测试 |
| 明确不审 | `legacy/`（移出版本控制，58597 行删除）、`prefix/`（vendored Python 运行时） |
| 依据 | `docs/code-review-standard.md` §3–§5 L1/L2 清单、§6.1 分级、§6.2 合并矩阵、§6.3 时限；`docs/project-restructure-plan.md`（下称 plan）、`docs/module-map.md` |
| 分报告 | `docs/review-restructure/standards.md`（Standards 轴，17 条）、`spec.md`（Spec 轴，11 项偏差）、`verify.md`（构建/门禁/测试，3 条观察） |
| 方法 | 全量 + 逐提交 diff；BASE/HEAD 方法体逐字节比对（自写脚本，按方法名 + 归一化空白）；全仓字符串 grep；Gradle 配置对读；测试用例逐个读断言；`assembleDebug` + `checkTemplateRuntimeBoundary` + 9 模块单元测试实跑 |

---

## 一、结论

> **修复后收尾。** 迁移本身是干净的：**S0 = 0**，行为保持与构建两条主证据全绿（`AgentTools` 138 个方法中 132 个方法体逐字节一致、0 个漏搬；`:app:assembleDebug` BUILD SUCCESSFUL，9 模块 104 个单元测试 0 失败；C1 的包名/全限定名/`setClassName`/Python `JavaClass` 引用全部未断，C2–C4 未违反）。
>
> 收尾前必须先修 **2 条 S1**（都在 `:trigger`/`:agent` 的注释与测试里，不动业务逻辑）：daily 触发修复**没有一条能失败的回归断言**、`AgentToolRegistry` 头部注释自相矛盾。另有 **3 条 S2** 已登记 follow-up（拆分未建立单向依赖、门禁在 Windows 本机不可用、策略 JSON 残留旧模块名），**19 条 S3 / 4 条 S4** 建议顺手清理。

按 §6.2 的字面判定：

| 条件 | 本次 | 决策 |
| --- | --- | --- |
| 存在任一 S0 | 0 | — |
| **存在 S1 且未修复** | **2** | **禁止合并**；仅主维护者可书面豁免（理由 + 责任人 + ≤5 工作日） |
| S2 ≤ 3 且登记 follow-up | 3 | 修完 S1 后可合并 |
| 仅 S3/S4 | 23 | 可合并（S3 建议本次顺手改） |

即：**先把 S1-01、S1-02 修掉，本次迁移就可以收尾**；S2 三条按 follow-up 登记即可，不必留在本 PR 内（详见 §七）。

---

## 二、计数与口径

### 2.1 严重度汇总（合并去重后）

| 严重度 | 数量 | 条目 |
| --- | ---: | --- |
| S0 阻断 | 0 | — |
| S1 严重 | 2 | R01 daily 修复无可失败回归测试；R02 registry 注释自相矛盾 |
| S2 一般 | 3 | R03 拆分未建立单向依赖（环 + 内核混装 + 通配导入，三条同源合并）；R04 门禁在 Windows 本机恒红；R05 策略 JSON 残留旧模块名 |
| S3 轻微 | 19 | R06–R24 |
| S4 建议 | 4 | R25–R28 |
| **合计** | **28** | 原始 31 条（Standards 17 + Spec 11 + Verify 3）去掉 3 条重复：Standards 三条同源并为 R03（−2）、Spec D5 与 D11 并为 R19（−1） |

### 2.2 三轴口径不同，已统一到 §6.1

三个审查任务各自用了不同的尺度，本报告统一折算，折算规则如下（**读者若不同意折算，可按括号内原级别阅读**）：

| 来源 | 原尺度 | 折算 | 说明 |
| --- | --- | --- | --- |
| Standards | S0–S4（原生） | 原样保留 | — |
| Spec | 「中 / 低」 | 中 → **S3**，低 → **S3** | 11 项全部是「文档数字不实 / 文档未同步 / 残留空目录」，不改运行行为；§6.1 最贴近的是 S3「注释过期」。唯一例外见下 |
| Spec D2 | 中 | **S2** | `bridge_packages.json` 是策略源文件（`docs/runtime_modularization_plan.md:255` 称其为唯一来源），残留的模块名一旦被消费就是运行期失败，属「静默失败」风险，故升一级 |
| Verify | L2 / medium | **S2** | 门禁在本机不可用会让人误判「边界已被破坏」，且与标准文档自述不符 |
| Verify | 两条 low 观察 | **S3** | 门禁未挂 `check` 生命周期；`code-review-standard.md:205` 文档漂移 |

### 2.3 三处数字冲突的裁决（以代码/命令输出为准）

| 冲突点 | Standards | Spec | Verify | 裁决 |
| --- | --- | --- | --- | --- |
| 迁移相关测试数 | 68（8 个新/迁移测试类） | 69（新模块 `@Test` 计数） | 104（9 模块实跑用例） | **不矛盾，是三个口径**：68 = `AgentShellRuntimeTest` 7 + `AgentToolRegistryTest` 9 + `McpProtocolTest` 8 + `PathPolicyTest` 4 + `TriggerSchedulerTest` 9 + `AIMemoryStoreTest` 8 + `KeyHandlerTest` 12 + `WcWidthTest` 11；69 = 68 + `merminal/ExampleUnitTest` 1（原有）；104 = 9 模块全部实跑（含 `python-bridge` 15、`apk-builder-core` 12、`auto` 4、`plugin-runtime` 3、`codeeditor` 1 等既有用例）。**plan 的「91」不等于其中任何一个**，见 R22 |
| `app` 行数 | 未测 | 实测 **11925** | 未测 | 本报告复测：`app/src` java+kt 70 文件 **11925 行** → 采纳 Spec。plan 的 11505 与 11610 都不成立（R18） |
| `checkTemplateRuntimeBoundary` 与 `check` 的接线 | 3.3 称「接线完整」 | 未涉及 | 实测**未挂 `check`** | 采纳 Verify：`build.gradle.kts:98` 只注册任务、`:103-107` 只挂到聚合任务 `checkRuntimeModularization`，全文件无 `tasks.named("check")`。本报告不给 `standards.md` 该句背书（R23） |

---

## 三、问题清单

编号规则：`Rnn`。括号内是分报告原编号，便于回溯。

### S1 严重（2 条）

#### R01 daily 触发时间的修复没有被测试钉死（`standards.md` S1-01）

- **位置**：`modules/feature/trigger/src/test/java/com/wumin/trigger/TriggerSchedulerTest.java:60-73`；被修代码 `modules/feature/trigger/src/main/java/com/wumin/trigger/TriggerScheduler.java:82-92`
- **问题**：修复提交 `39ee441` 给 `nextDaily` 加了「从 `now` 出发，今天该时刻已过则顺延一天」的语义（`candidate.setTimeInMillis(now)`，`:85`），这是本次**唯一的逻辑改动**。但两个 daily 用例都只断言区间，没有任何断言精确结果，也没有一条能在「退回旧行为（取墙钟 / 总是明天）」时失败。§5.5 要求「修的每个 bug 都应附带一个能复现它的测试」。
- **证据**：
  ```java
  // TriggerSchedulerTest.java:61-66
  long next = TriggerScheduler.computeNext(t, NOW);
  assertTrue(next > NOW);
  assertTrue(next <= NOW + 24 * 3600_000L);
  // :69-73 dailyPicksEarliestOfMultipleTimes —— 名字说「取最早」，断言却与上例相同
  ```
  且拦截能力依赖 JVM 默认时区：`NOW = 1_700_000_000_000L`（`:18` = 2023-11-14T22:13:20Z）。`Asia/Shanghai` 下本地 06:13 < 09:30，「总是明天」会越界 → 测试失败；`UTC` 下本地 22:13 > 09:30，「总是明天」与正确值相同 → 测试通过。同一份代码在 CI 与开发机上对一个 bug 一个拦一个放。
- **修复方向**：固定时区（见 R15），断言改为精确毫秒值；补一条 `dailyRollsToTomorrowWhenTimePassed`（构造本地时间已过 09:30 的 `NOW`，断言 +1 天）——这条才是能复现原 bug 的回归。
- **来源**：Standards

#### R02 `AgentToolRegistry` 头部注释自相矛盾，且指称已迁走的旧分支（`standards.md` S1-02）

- **位置**：`modules/feature/agent/src/main/java/com/wumin/wuminpy/agent/AgentToolRegistry.java:12-15`
- **问题**：同一段注释里同时写着「未迁移的工具仍走 `AgentTools.call()` 的旧分支」「75 个内置工具全部迁入注册表」「不要在这里残留『已全量迁移』的误解」三种互斥说法；而 `call()` 本次已整体搬到 `McpProtocol`，`AgentTools` 里根本没有旧分支可走。§5.4 规定「注释与代码矛盾按 S1 处理」。
- **证据**：`AgentToolRegistry.java:12-15`
  ```java
  * 未迁移的工具仍走 AgentTools.call() 的旧分支，迁移完成后再删除旧分支。
  * 当前状态：75 个内置工具全部迁入注册表；list() 只负责合并运行时自定义工具。docs/optimization-plan-phase2.md 的 B 阶段已结束。
  * docs/optimization-plan-phase2.md 的 B 阶段分批迁移。不要在这里残留「已全量迁移」的误解。
  ```
  交叉验证：`grep "AgentTools.call"` **2 处，均为注释**（`AgentTool.java:10`、`AgentToolRegistry.java:13`），代码零调用；`:14` 与 `:15` 的「B 阶段已结束 / 分批迁移中」直接冲突。
- **修复方向**：整段重写为现状描述（清单由注册表生成；`McpProtocol.call` 先查注册表再查运行时自定义工具；75 个内置工具全部在 `static {}` 注册），phase2 历史留在 `docs/`。
- **来源**：Standards

### S2 一般（3 条）

#### R03 `AgentTools` 拆分完成了「体积目标」，没完成「依赖目标」（`standards.md` S2-01 + S2-02 + S2-03 合并）

- **位置**：`AgentTools.java:24-25,64-66,590,595`、`AgentShellRuntime.java:21`、`AgentUiTree.java:24-25,64`、`AgentVisionRuntime.java:24-25`、`AgentCustomTools.java:60-61`、`McpProtocol.java:60`；`AgentToolRegistry.java:57-92`
- **问题（三个同源面，修复动作是同一次重构，故合并为一条）**：
  1. **类级双向依赖（环）**：`AgentTools` → `AgentShellRuntime.runProcess`、`AgentUiTree.globalAction`；`AgentShellRuntime` → `AgentTools.{cleanBanner,requireString,shellQuote}`；`AgentUiTree` → `AgentTools.{ok,safeForeground}`。文件从 3064 行降到 798 行，依赖方向没变。
  2. **拆分不彻底**：798 行里仍有 7 个工具实现（`app_status`、`debug_info`、`app_launch`、`key`、`mcp_server`、`http_fetch`、`events_recent/wait/emit`）与共享内核混装；注册表里的 `AppStatusTool`/`DebugInfoTool`/`AppLaunchTool` 是薄壳，`execute()` 直接回调 `AgentTools`。于是「新增工具只需实现 `AgentTool`」的契约对这三个工具不成立。
  3. **通配静态导入掩盖依赖**：BASE 的 `AgentTools` **一条 `import static` 都没有**，拆分后新增 **12 处 `import static ...*`**，`ok()`/`requireString()`/`runProcess()` 在调用点看不出归属，上面的环因此不可见。
- **证据**：`git show 16bf7f7:.../AgentTools.java | grep '^import static'` 为空；HEAD 12 处通配静态导入按上面行号逐个命中；`AgentToolRegistry.java` static 块 = `register(AppStatusTool/DebugInfoTool/AppLaunchTool)` + 6 个 `install(...)`。
- **修复方向**：抽一个底层 `AgentKernel`（`P`/`ParamException`/`requireString`/`ok`/`safeForeground`/`shellQuote`/`cleanBanner`，全部 `static`、不反向依赖任何工具类），让三个类单向依赖它；把 7 个工具搬进对应 `AgentTool` 实现或族类；通配静态导入改显式，并加 `UnusedImports` 兜底。
- **来源**：Standards
- **计数说明**：若坚持三条不合并计数，S2 = 5 > 3，§6.2 将要求「退回重构，不做逐条修补」。本报告按「同一根因、同一次修复」合并计 1 条，是否接受这个合并口径由主维护者裁决；无论合并与否，**它都不阻断收尾**（S2 可登记 follow-up）。

#### R04 `checkTemplateRuntimeBoundary` 在 Windows 本机恒红（`verify.md` 命令 2）

- **位置**：`wuminpy/build.gradle.kts:70-72`（Windows 分支）
- **问题**：`commandLine("gradlew.bat", ":standalone-template:dependencies", …)` —— `gradlew.bat` 是批处理，`CreateProcess` 不能直接执行 `.bat`，必须经 `cmd /c`。任务在子进程启动阶段就失败，**根本没做边界校验**；`:62` 注释「Gradle 会自行经 cmd 执行批处理」不成立。
- **证据**：`.\gradlew.bat checkTemplateRuntimeBoundary` → exit 1，`Caused by: java.io.IOException: Cannot run program "gradlew.bat" … CreateProcess error=2`（3.1 s）；手工按语义复核 `cmd.exe /c ".\gradlew.bat :standalone-template:dependencies --configuration debugCompileClasspath"` → exit 0，forbidden 7 项零命中、allowed `project :auto` 命中（`verify.md` 命令 2b）；`python tools/check_packaging_policy.py` → `PACKAGING_POLICY_CHECK_OK`（2c）。
- **归属**：**既有缺陷，非本次引入**。`git diff 16bf7f7..HEAD -- wuminpy/build.gradle.kts` 只改了 forbidden 两条文本（`:ai-contract`→`:ai-api`、`:host-core`→`:core-api`，commit `18f9d25`），启动器代码未动。CI 不受影响：`.github/workflows/quality.yml` 跑 `ubuntu-latest`，走 `sh gradlew` 分支。
- **修复方向**：Windows 分支改 `commandLine("cmd", "/c", "gradlew.bat", …)` 或改用 `javaexec` 执行子构建；单独立项修复，不要压进本次迁移 PR。
- **来源**：Verify（建议定级 medium，本报告折算 S2）

#### R05 策略 JSON 残留已不存在的模块名（`spec.md` D2）

- **位置**：`wuminpy/app/src/main/assets/bridge_packages.json:82`（`"ai-contract"`）、`:148`（`"plugin-contract"`）
- **问题**：三个契约模块改名 `-api` 未同步到该文件的 `java_modules` 数组。该文件在本次 21 提交中未被修改；当前**无 Java/Kotlin 消费** `java_modules`（`BridgePackagePolicy` 只读 `scope`/`template_feature`/`packaging_error`，全仓 grep `java_modules` 仅命中 JSON 声明与文档），故无功能影响；但它是 `docs/runtime_modularization_plan.md:255` 所称的「策略唯一来源」，一旦有人按它取模块会直接失败。
- **证据**：`grep -n "contract|host-core" wuminpy/app/src/main/assets/bridge_packages.json` → 仅 82、148 两行；`grep -rn java_modules` 全仓无代码消费点。
- **修复方向**：改为 `ai-api` / `plugin-api`（或删掉 `java_modules` 字段，若确无消费方）。
- **来源**：Spec（原「中」，本报告升为 S2）

### S3 轻微（19 条）

| 编号 | 位置 | 问题 | 修复方向 | 来源 |
| --- | --- | --- | --- | --- |
| R06 | `app/proguard-rules.pro:39` | `-keep class com.wumin.merminal.TerminalTcpBridge` 已失效——类迁到 `com.wumin.terminal`（`modules/base/runtime-shared/src/main/java/com/wumin/terminal/TerminalTcpBridge.kt:10`）。同文件 `:37-38` 的 `TerminalNavigationImpl`/`TerminalService` 仍有效 | 删该行；若新包名确需 keep 则改写并注明原因 | Standards S3-01 |
| R07 | `AgentCustomTools.java:51-61` | 拆分时把 `AgentTools` 的类注释留在文件顶部，中间夹了两条 `import static`（`:60-61`），之后才是本类注释（`:63-68`）。`:51-58` 成了悬空 javadoc（javadoc 工具会告警），其中 `{@link #call}` 在本类不存在 | 删 `:51-58`，import 归位 | Standards S3-02 |
| R08 | `AgentTool.java:9-10` | 注释「不再同时改 `AgentTools.list()` 与 `AgentTools.call()`」，两者都已搬到 `McpProtocol` | 改为「新增工具只需实现本接口并在 `AgentToolRegistry` 注册」 | Standards S3-03 |
| R09 | `AgentShellRuntimeTest.java:21-39,46-62` | 7 个用例全部测 `AgentTools.shellQuote`/`cleanBanner`（仍在 `AgentTools.java:590,595`），类名与被测对象不符 | 随 R03 把两个方法移入 `AgentShellRuntime`；否则改名 `AgentShellHelpersTest` | Standards S3-04 |
| R10 | `AgentUiTree.java:25` | `import static com.wumin.automation.tool.AgentUiTree.*;` —— 静态导入自己，恒为空操作 | 删除 | Standards S3-05 |
| R11 | 提交 `39ee441` | 标题「68 个」、正文「32 个」、又写「合计 68（含原有 13）」、末尾「45 个断言点」四个数字互斥；实际 68 = 39ee441 的 45 + 后续 `e990935` 的 23（`git show --stat 39ee441` 不含 merminal 测试） | 历史提交不改写，在 `docs/` 或本报告统一口径：「本次共新增 68 例，分两个提交 45 + 23」 | Standards S3-06 |
| R12 | `AgentCustomTools.java:88,94,142` | `toolsDir()` 恒返回非 null（`:81-83`），三处 null 判断不可达（BASE 即存在） | 删死分支；若要支持 null 则显式 `requireNonNull` | Standards S3-07 |
| R13 | `TriggerSchedulerTest.java:18,61-73` | daily 用例未固定时区，结论随 JVM 默认时区变化（R01 的放大器） | `next()` 加 `TimeZone` 参数，或在测试里 `TimeZone.setDefault` + `@After` 复原 | Standards S3-08 |
| R14 | `wuminpy/build.gradle.kts:98,103-107` | ✅ 已修复：三条门禁现挂在 `allprojects` 的 `check` 上（`build.gradle.kts:166-173`），`gradlew check` 自动跑 business/template/packaging 三条；CI `quality.yml:71` 仍显式跑聚合任务 `checkRuntimeModularization`，两条路径等价 | — | Verify 观察 |
| R15 | `docs/code-review-standard.md:205` | 文档仍写「现有 `checkTemplateRuntimeBoundary` 用 `cmd /c gradlew.bat`」，与当前代码（直接 `gradlew.bat` / `sh gradlew`）不一致；同文档变更记录还声称修好了 Windows-only 依赖 | 与 R04 一起修，先改代码再改文档 | Verify 观察 |
| R16 | `plan:428` vs `plan:592,657` | `app` 行数三处不一致：11505 / 11610 / 实测 **11925**（本报告复测：`app/src` java+kt 70 文件 11925 行）；BASE 实测 19072，plan 写 19062 | 统一口径重测后回填，删掉 11505 与 11610 之一 | Spec D1 |
| R17 | `docs/module-map.md:97-111`、`:102` | 模块表**未收录 `:agent`、`:trigger`、`:ai-core`** 三个本次新建模块；`:102` 仍把 `:ai` 描述为「AI UI, agent bridge, and runtime」（bridge/memory 已迁 `:ai-core`） | 补三行、改 `:ai` 描述 | Spec D3 |
| R18 | `modules/README.md:45` vs `:99` | `:agent` 依赖列仍含 `:merminal`，与同文件 `:99`「**已消除**」自相矛盾（`modules/feature/agent/build.gradle.kts:33-44` 实测已无 `:merminal`） | 删依赖列里的 `:merminal` | Spec D4 |
| R19 | `modules/README.md:14,29,45,46,52,58,59,100` | 模块行数与代码不符（`ai-api` 131/127、`ai-core` 1501/1466、`agent` 5785/5641、`ai` 5523/5408、`trigger` 1538/1515、`app` 11673/**11925**、`python` 2322/2370）；`:100` 还把新拆出的类记作「14 个类」，实际新增拆分文件 11 个 | 统一重测回填 | Spec D5 + D11 |
| R20 | `plan:618-627,659` | 单元测试「91」不可对账：plan 自身明细合计 71、实测新模块 **69**（merminal 24 非 26）、全仓 `@Test` 124、「原有 61」不可复现 | 改为可复现口径（如「新模块 69 例，全仓 124 例」） | Spec D6 |
| R21 | `plan:362,591,658` | 「根目录模块 23 → 5」的 **23 无法复现**：BASE 仅 19 个含 `build.gradle.kts` 的模块目录（含 5 个 plugins 子模块 = 24 个 Gradle project）；「5」可核实（`app`/`modules`/`plugins`/`python`/`standalone-template`） | 给出「23」的统计口径，或改为 19/24 | Spec D7 |
| R22 | `app/src/main/java/com/wumin/wuminpy/trigger/` 等 5 处 | 搬迁后仍残留空目录：`app/src/main/java/.../trigger`、`app/src/test/java/.../agent`、`modules/feature/codeeditor/src/main/res/xml`、`modules/feature/merminal/src/main/assets/bin/{armeabi-v7a,x86,x86_64}` | `rmdir`（git 不跟踪空目录，不影响提交） | Spec D8 |
| R23 | `plan:187-222` | §3.2 标题「实际模块树」，内容却是未实现的理想名（`ai-chat`/`ai-agent`/`editor`/`terminal`/`apkbuilder`/`components`/`java-bridge`/`python-sdk`/`debugger`），并混入阶段 5 未做项 | 改为真实名或把标题改成「目标模块树」 | Spec D9 |
| R24 | `plan:558` | 阶段 5 表格损坏（无表头的 `------\|------\|------\|` 残行） | 补表头 | Spec D10 |

### S4 建议（4 条，可选）

| 编号 | 位置 | 问题 | 修复方向 | 来源 |
| --- | --- | --- | --- | --- |
| R25 | `McpProtocol.java:74-76` → `AgentCustomTools.java:81-83` | 无参 `list()` 传 `null`，而 `toolsDir()` 的 `if (context == null) return null;` 被删（方法体比对 6 处差异中**唯一**语义改动）。当前不可达（唯一调用方 `AgentServer.java:344` 传 `context`） | 删无参重载，或 `requireNonNull(context, "context")` | Standards S4-01 |
| R26 | `AgentVisionRuntime.java:25` | `import static ...AgentUiTree.*` 在本文件零引用（只用 `AgentShellRuntime.baseEnv`）；通配导入不会被「未使用导入」检查发现 | 删除；L0 加 `-Xlint`/ktlint 未使用导入规则 | Standards S4-02 |
| R27 | `AgentCustomTools.java:110` | `Log.w("AgentTools", …)` 日志 tag 沿用旧类名，按 tag 过滤会漏 | 改 `"AgentCustomTools"` | Standards S4-03 |
| R28 | `AgentTools.java`（`javaCall` 附近 `:176-190`）；`AgentServer.java:436` | 拆分残留空行/孤立空段；`AgentServer` 的 `private safeForeground()` 与 `AgentTools.safeForeground` 重复实现 | 格式化；收编为一处 | Standards S4-04 |

---

## 四、「声明 vs 实际」偏差表（汇总 Spec 轴）

基准：plan 683 行。逐阶段核实，**阶段 0/1/3/4 与 §7「明确不做」的硬约束性声明全部成立**，偏差集中在文档数字与文档未同步。

| # | 声明 / 位置 | 实际 | 判定 | 报告编号 |
| --- | --- | --- | --- | --- |
| 0.1–0.4 | `legacy/` 移出版本控制；`.gitignore` 加 `legacy/`、`*.so.bak_*`；保留 `backup/`；仓库 30.03→27.71 MB | `git ls-files -- legacy` 0 行；`wuminpy/.gitignore:20,23` 两条均在；`backup/` 被 `tests/bridge/check_diag_switch.py:37` 等引用；`git ls-tree -r -l` 求和 30.08→27.84 MiB（差 <0.5%） | 符合 | — |
| 1.1 | `relocated()` + 16 模块 `projectDir` 重定向 | `settings.gradle.kts:77-80` 定义、`:83-109` 共 19 个 `relocated()` 调用，目录逐一存在 | 符合 | — |
| 1.2 | 根目录模块 23→5 | HEAD 顶层恰 5 个；**23 无法复现** | 偏差（低） | R21 |
| 1.3 | 阶段 0.2 清理空目录 | 仍残留 5 个空目录 | 偏差（低） | R22 |
| 1.4 | C2：磁盘移动不改 `project(":xxx")` | `git diff` 删 `project()` 15 行（14 行改名替换 + 1 行 `:ai`→`:ai-core`），无任何因移动而改的既有引用 | 符合 | — |
| 2.1 | `:trigger` 9 文件 1528 行 | BASE 精确一致（9/1528） | 符合 | — |
| 2.2 | `:agent` 12 文件 4880 行；`McpKeepAliveService` 99 行留 app | BASE **13** 文件 4880 行；该文件 HEAD **87** 行 | 偏差（低） | R19 |
| 2.3 | app 19062→11505（-40%）；§8 又写 11610 | 实测 BASE 19072、HEAD **11925**（70 文件） | **偏差（中）** | R16 |
| 2.4 | 4 个跨包公共类上移且保持原包名 | `ComponentManager`/`ArchiveGuard` 仍 `com.wumin.wuminpy.components`；`NotificationWatcher`/`EventNotifier` 仍 `com.wumin.wuminpy.events`；Manifest `:425`、`:407`–`:449` 引用未断 | 符合 | — |
| 2.5 | 未做的包仍留 app（`apkbuilder`/`components`/`ui`/`drawer`） | 均在 app，另剩 `events/EventReceivers`、`agent/McpKeepAliveService` | 符合 | — |
| 2.6 | 技术债 `:agent → :merminal` 当时存在 | 后续阶段已消除（见 6.3） | 符合（历史声明） | — |
| 3.1–3.2 | 3 个目录改名、settings 3 处 | `modules/api/{core-api,ai-api,plugin-api}` 存在；`settings.gradle.kts:83-85` | 符合 | — |
| 3.3 | 依赖声明全局替换 14 处 | 改名相关 `project()` 删除行恰 **14**（host-core 7 / ai-contract 2 / plugin-contract 5） | 符合 | — |
| 3.4 | 门禁 forbidden 2 处 | `wuminpy/build.gradle.kts:51-58` 含 `project :ai-api`、`project :core-api`；`:60` allowed `:auto`；`:98` 注册、`:106` 聚合 | 符合（静态） | 另见 R14/R15 |
| 3.5 | 同步 10 个 `docs/*.md` | `git diff --name-only` 恰 10 个 `.md` | 符合 | — |
| 3.6 | namespace 保持原值 | `core-api`=`com.wumin.host.core`、`ai-api`=`com.wumin.ai.contract`、`plugin-api`=`com.wumin.plugin.contract` | 符合 | — |
| 3.7 | 旧名不再作为现行模块名 | docs 仅历史说明（可接受）；**`bridge_packages.json:82,148` 残留旧名** | 偏差（中） | R05 |
| 4.1 | `:ai-core` 1497 行（685/526/276/10） | 实测 4 文件 **1466**（672/508/276/10） | 偏差（低，-2%） | R19 |
| 4.2 | 包名保持 `com.wumin.ai` | 4 类均 `package com.wumin.ai`，Python 全限定名可解析 | 符合 | — |
| 4.3 | `:python` 改依赖 `:ai-core`；`:ai` 用 `api(:ai-core)` | `python/build.gradle.kts:150-159` 无 `:ai`；`feature/ai/build.gradle.kts:34-36` `api(:ai-api)` + `api(:ai-core)` | 符合（静态） | — |
| 4.4 | `:ai` 6947 行、UI 4701 | BASE 7008；HEAD `feature/ai` 5408 + `ai-core` 1466 | 偏差（低） | R19 |
| 5.1–5.2 | 不拆 `:python`；§7 其余不做 | `python/` 仍在根目录；三契约模块仍独立；`ui/` 仍在 app；`apkbuilder` 未合并；Java 包名仅 `TerminalTcpBridge` 变更 | 符合 | — |
| 6.1 | `AgentTools` 3064→798 行 | 实测 798（与 plan 一致）；新增拆分文件 11 个（690+… 见 `standards.md` 3.1） | 符合 | R19 |
| 6.2 | 补 91 个测试（28/26/9/8） | 实测 28 ✓、**24**（非 26）、9 ✓、8 ✓ → 新模块 **69**；全仓 124 | **偏差（中）** | R20 |
| 6.3 | 消除 `:agent → :merminal`：`TerminalByteSink` + `TerminalTcpBridge` 移入 `:runtime-shared` + `TerminalSession` 实现接口 | `feature/agent/build.gradle.kts:33-44` 无 `:merminal`；`runtime-shared` 零 project 依赖；`TerminalSession.java:22` `implements com.wumin.terminal.TerminalByteSink`；`:agent` 内 `com.wumin.merminal` 引用 0 处 | 符合 | — |
| 7.1 | C++ 最大单文件 2502→871 | 实测最大 `python/src/main/c/invoke/fast_invoke.cpp` **836**；2502 未复核（基线侧，口径不明） | 无法核实 | — |
| 7.2 | 仓库 30.03→27.73 MB | 30.08→27.84 MiB | 符合（<0.5%） | — |
| 7.3 | `module-map.md` 反映当前模块 | 只做了改名替换：缺 `:agent`/`:trigger`/`:ai-core`，`:ai` 描述过期 | **偏差（中）** | R17 |
| 7.4 | `modules/README.md` 与代码一致 | `:45` 仍列 `:merminal`（与 `:99` 矛盾）；行数表 stale；`:101` 91 测试 | **偏差（中）** | R18/R19/R20 |
| 7.5 | §3.2「实际模块树」 | 用未实现的理想名并混入未做项 | 偏差（低） | R23 |
| 7.6 | §6 阶段 5 表格 | `plan:558` 表格损坏 | 偏差（低） | R24 |
| 7.7 | 根 `README.md` 模块描述 | 仅链接 `module-map.md`，无数字声明 | 符合 | — |

**C1–C4 硬约束逐条**：

| 约束 | 判定 | 关键证据 |
| --- | --- | --- |
| **C1** Java 包名 `com.wumin.*` 不能改 | **未违反** | Python `JavaClass("…")` 引用的 `com.wumin.*` 共 19 类全部可在 HEAD 同包解析；唯一包名变更是 `TerminalTcpBridge` `com.wumin.merminal`→`com.wumin.terminal`（plan:643 明确记载），Python 中 `com.wumin.terminal|merminal|agent|trigger` 引用数 = **0**；拆分类沿用 `com.wumin.automation.tool`。附注：Python 引用的 `com.wumin.python.PermissionInterceptor` 在 BASE 与 HEAD 均不存在，属**迁移前既有悬空引用** |
| **C2** `project(":xxx")` 只在改名时动 | **未违反** | 16 个模块移动后既有 `project()` 引用零改动；改动 = 14 处改名 + 1 处 `:ai`→`:ai-core` + 新增模块 |
| **C3** 移动 assets 要同步三处 | **不适用** | 本次未移动 assets：`python/build.gradle.kts` 区间内仅 4 行依赖改动，`sourceSets`（`:114-115`）、`MergeSourceSetFolders`（`:171-181`）、`generateTask.from`（`:202-224`）均未变 |
| **C4** 依赖目录深度的相对路径 | **不适用** | `python` 未移动；`python/build.gradle.kts:14` 的 `file("../..")`、`:84` 的 `../../android-env.sh` 未被修改 |

---

## 五、构建 / 门禁 / 测试结果（汇总 Verify 轴）

环境：Windows 11 10.0、JDK 21.0.5（`D:\JDK_21`）、Gradle 8.14.3 wrapper、Kotlin 2.0.21、Android SDK `D:\Android_SDK`、HEAD `d1bbfb0`。

| # | 命令 | 耗时 | exit | 结论 |
| --- | --- | ---: | ---: | --- |
| 1 | `.\gradlew.bat :app:assembleDebug --console=plain --stacktrace` | 254.6 s（Gradle 自报 4m 14s） | 0 | **PASS** — `BUILD SUCCESSFUL`；679 任务（643 executed / 36 up-to-date）；产物 `app/build/outputs/apk/debug/app-debug.apk` 60,806,279 字节 |
| 2 | `.\gradlew.bat checkTemplateRuntimeBoundary --console=plain` | 3.1 s | **1** | **FAIL** — `Cannot run program "gradlew.bat" … CreateProcess error=2`（R04；既有缺陷） |
| 2b | `cmd.exe /c ".\gradlew.bat :standalone-template:dependencies --configuration debugCompileClasspath"` | 34 s | 0 | **PASS** — 语义复核：forbidden 7 项零命中、allowed `:auto` 命中 |
| 2c | `python tools/check_packaging_policy.py` | 0.1 s | 0 | **PASS** — `PACKAGING_POLICY_CHECK_OK` |
| 3 | 9 模块 `testDebugUnitTest --continue` | 22.3 s | 0 | **PASS** — `BUILD SUCCESSFUL in 21s`；21 个测试类全部执行，0 失败 |

单元测试明细（`build/test-results/testDebugUnitTest/TEST-*.xml`）：

| 模块 | 类 | 用例 | 失败 | 错误 | 跳过 |
| --- | ---: | ---: | ---: | ---: | ---: |
| `feature/agent` | 4 | 28 | 0 | 0 | 0 |
| `feature/merminal` | 3 | 24 | 0 | 0 | 0 |
| `bridge/python-bridge` | 4 | 15 | 0 | 0 | 0 |
| `feature/apk-builder-core` | 3 | 12 | 0 | 0 | 0 |
| `feature/trigger` | 1 | 9 | 0 | 0 | 0 |
| `runtime/ai-core` | 1 | 8 | 0 | 0 | 0 |
| `runtime/auto` | 2 | 4 | 0 | 0 | 0 |
| `runtime/plugin-runtime` | 1 | 3 | 0 | 0 | 0 |
| `feature/codeeditor` | 1 | 1 | 0 | 0 | 0 |
| **合计** | **21** | **104** | **0** | **0** | **0** |

测试质量（Standards 轴逐用例读过断言）：`McpProtocolTest`（8，断言具体字段：`rpcError` 的 code/message、`rpcFailure` 省略 null id、`toContent` 图片拆分）、`KeyHandlerTest`（12，逐个断言 `ESC[A`/SS3 `OA`/`\r`/`\u007F`/Ctrl-Space `\0`/numpad 5 的精确序列，并显式覆盖「返回 null = 交给普通输入」契约）质量最好；`AIMemoryStoreTest`（8）、`AgentToolRegistryTest`（9）、`PathPolicyTest`（4）、`WcWidthTest`（11）有效；**无空断言、无恒真断言（`assertTrue(true)` 0 命中）、无只测 getter**。`AgentShellRuntimeTest`（7）断言本身有效，仅归属错（R09）；`TriggerSchedulerTest`（9）的 daily 两项是 R01。

构建期无 error 级输出，警告三类（均为既有配置）：JDK 21 编译 source/target 8 弃用；`targetSdk` DSL 弃用；`:app` 清单 `android:extractNativeLibs`（`AndroidManifest.xml:357`）。

---

## 六、通过项（报告的正面证据，供复核）

1. **行为保持**（本次是不是纯重构）：BASE `AgentTools` 138 个静态方法 → HEAD 分布在 8 个类；按方法名 + 归一化空白比对，**132 个方法体逐字节一致，0 个缺失**。6 处差异 5 处是纯改调用目标（`customTools`→`AgentCustomTools.customTools`、`call`→`McpProtocol.call`、`readJsonFile`→`AgentCustomTools.readJsonFile` 等），第 6 处 `toolsDir` 删 null 守卫（R25，唯一语义改动，当前不可达）。24 条 `private → package-private` 的放宽全部有跨类调用支撑。
2. **C1 引用一致性**：`com.wumin.automation.tool.*`、`com.wumin.merminal.*` 包名未变；`trigger/RecordFloatyService.java:238`、`trigger/TriggerService.java:136` 的 `setClassName("com.wumin.wuminpy.MainActivity")` 有效；Manifest 中 `MainActivity`/`TriggerService`/`TerminalActivity` 的 `android:name` 未改；`python/src/main/assets/python/wumin/android.py:25` 等仍为全限定名。
3. **构建与门禁配置**（C2/C3）：`settings.gradle.kts:88/95/98/104/108/109` 六个 `relocated()` + `:113 include(":python")`，16 个模块全部走 `relocated() + projectDir`，无遗留 `projectDir = file("../…")`；根 `build.gradle.kts:51-59` forbidden 已同步、`:60` allowed `:auto`；全仓无 `":host-core"`/`":ai-contract"`/`":plugin-contract"` 旧名；assets 三处（`modules/feature/merminal/build.gradle.kts:52-66`、`:70+`、`python-bridge` 同类逻辑）全用**模块相对路径**，模块搬迁后自动跟随。
4. **横向依赖**：`:agent` 无 `:merminal`（`feature/agent/build.gradle.kts:33-44`）；`:python-bridge` 仅 `api(:runtime-shared)` + `implementation(:host-config)`（`:24-25`）；`:runtime-shared` 零 `project(` 依赖（叶子）；`:trigger` 不反向依赖 `:agent`（`feature/trigger/build.gradle.kts:35-42`）；`TerminalTcpBridge` 只被上层（`VSCodeBridge`/`AgentServer`/`TerminalService`）引用，方向正确。
5. **提交粒度**：21 个提交按阶段切分（模块搬迁 / `-api` 改名 / `AgentTools` 拆分 / 测试 / 修复），单个搬迁提交可 `git revert`；拆分单独成提交，未与搬迁混在一起。唯一瑕疵是 R11 的计数口径。

---

## 七、后续动作

### 必须修（阻塞收尾，§6.2「S1 未修复禁止合并」）

| 编号 | 动作 | 预估 |
| --- | --- | --- |
| R01 | `TriggerSchedulerTest` 两个 daily 用例改精确断言 + 补「今天已过则顺延」用例；顺带 R13 固定时区 | 0.5 天 |
| R02 | 重写 `AgentToolRegistry.java:12-15` 注释 | 10 分钟 |

修完这两条即满足 §6.2 的合并条件（S2 = 3 ≤ 3，登记 follow-up 后可合并）。若主维护者选择书面豁免，需写明理由、责任人、≤5 工作日修复期限（§6.2）。

### 建议修（登记 follow-up，不阻塞本次）

| 编号 | 动作 |
| --- | --- |
| R03 | 抽 `AgentKernel` + 把 7 个工具搬出 `AgentTools` + 显式静态导入（一次重构做完） |
| R04 | `build.gradle.kts:70-72` 改 `cmd /c` 或 `javaexec`，并把门禁挂到 `check`（R14）、同步 `code-review-standard.md:205`（R15） |
| R05 | `bridge_packages.json:82,148` 改 `ai-api`/`plugin-api` |

### 可留（S3/S4，建议本次顺手改，成本都极低）

R06–R28。其中「改文档数字」一组（R16–R21、R23、R24）建议合并为一次 docs 提交：**先统一重测口径再回填**，否则改完又会漂。R22 的空目录一条命令即可清。

---

## 八、未覆盖项与残余风险

1. **真机回归未做**（团队约定：迁移过程中已做过 7 项 PASS）。本报告的「行为保持」结论基于静态逐字节比对与构建/单测，**不等于运行时等价**；`AgentTools` 拆分后的运行时路径（MCP 调用、终端会话、截图）仍建议在下次发版前做一轮真机冒烟。
2. **Kotlin 侧未做逐行等价 diff**：`:merminal` 的 24 个用例只审了「测什么、断言是否有效」，未对 `TerminalActivity`/`TerminalController`/`TerminalService` 的 `git mv` 前后做逐行比对（Java 侧做了方法级逐字节比对）。
3. **`legacy/`、`prefix/` 未审**（按范围排除）；`legacy/` 移出版本控制后，其历史仅存于 git 历史，本地误删不可恢复——若尚未归档，建议单独备份一次。
4. **`checkTemplateRuntimeBoundary` 的 CI 行为未在 CI 上实跑**：本次只证明「本机 Windows 分支坏、语义正确、CI 走 `sh gradlew` 分支」，未验证 ubuntu 上该任务的实际输出。（2026-12-10 修复：Windows 分支改绝对路径 `cmd /c <root>/gradlew.bat`，任务已挂 `check`，本机实测 EXIT=0。）
5. **plan 两处统计口径未核实**：「23 → 5」的 23 来源（R21）、C++ 最大文件 871 的统计口径（本次实测 836）。二者不影响任何结论。
6. **行数与测试数均按「总行数（含空行）」口径**：`git show HEAD:<path>` 逐文件按 `wc -l` 统计（`AgentTools.java` = 798 行 = 163 空行 + 635 非空），已用 BASE 的 `agent` 4880 / `trigger` 1528 与 plan 对齐验证。本报告复测 `app/src` = **11925 行**（70 个文件：java 11820 + kt 105；拆分 main 11618 / test 281 / androidTest 26），即 `git show HEAD:<path>` 逐文件行数之和 = 11820(java) + 105(kt)。注意 PowerShell `Measure-Object -Line` 只数非空行（java 得 10397），与 total 混用正是本报告早先「`AgentTools` 少算 8 行」「`app` 少算 180 行」的共同来源。`spec.md` 记的 `app` 行数比本口径少 180，用同一口径无法复现；本报告以实测为准，结论「11505/11610 均不成立」不受影响。
7. **`standards.md` 自身有一处编号缺陷**：其「严重度汇总」表把 S3 记为 7 条（`S-06…S-12`），实际正文有 8 条 S3（`S3-01…S3-08`），总数为 17 而非 16。本报告以正文为准（S1=2、S2=3、S3=8、S4=4），并按 `Rnn` 重新编号；`standards.md` 未改动（本任务只写本文件）。

---

## 九、修复状态（工作树，未提交）

> 本节记录审查结束后在主维护者工作树中落地的修复，**被审快照仍是 `d1bbfb0`**。本报告 R01–R28 的结论均按该快照成立，S1 计数仍为 **2**，§6.2 的合并门禁口径不变——不要拿本节去覆盖上面各章的判定。

| 编号 | 状态 | 位置（工作树） | 落地内容 | 证据 |
|---|---|---|---|---|
| **R01** | 已修复 | `modules/feature/trigger/src/test/java/com/wumin/wuminpy/trigger/TriggerSchedulerTest.java` | 重写为 10 个用例；daily 三条改精确毫秒断言：`09:30` → `NOW+11_800_000`、`"23:59,00:01"` → `NOW+63_940_000`、新增 `"06:00"` → `NOW+85_600_000`；`@Before`/`@After` 固定 `TEST_TIMEZONE`（默认 `Asia/Shanghai`，可用 `-Dtest.timezone` 覆盖） | TDD：`-Dtest.timezone=UTC` 时 3 条按预期失败（actual `1700040600000` / `1700028000000` / `1700006340000`），默认时区 10/10 绿，`:trigger:testDebugUnitTest` BUILD SUCCESSFUL |
| **R02** | 已修复 | `AgentToolRegistry.java:12-15`、`AgentTool.java:9-10` | 注释整段重写为现状描述（清单由注册表生成；`McpProtocol.call` 先查注册表再查运行时自定义工具；75 个内置工具全部在 `static` 块注册）；同类残留 `AgentTools.call` 一并清除 | 全仓源码 `grep 'AgentTools\.call'` = **0**；仅 `docs/` 历史计划与本报告缺陷描述保留 |
| **errata** | 已落地 | 本文 §2.3 / R16 / R19 / R01 / R02 / §八.6 / 附 | `AgentTools` 行数由误算值订正为 `798`（差 8 行）；R02 证据改「2 处注释命中」；R01 证据调用名改 `computeNext`；`app/src` 行数统一为 `11925` 并补口径注 | `Select-String` 自检：两处早先误算值均 0 命中 |

**给主维护者的一句话**：若按「修复后工作树」复查，R01/R02 已闭环，S1 = 0，§6.2 无阻塞项，可进入合并；但被审提交未变，故本报告不把 S1 改成 0——「快照口径」与「工作树口径」不要混用。

---

## 附：复现命令

```bash
# 范围与体量
git rev-list --count 16bf7f7..d1bbfb0                     # 21
git diff --name-only 16bf7f7 d1bbfb0 | wc -l              # 449
git ls-files -- legacy                                    # 0 行

# 行为保持（Standards 轴脚本思路）
git show 16bf7f7:wuminpy/app/src/main/java/com/wumin/wuminpy/agent/AgentTools.java > /tmp/base.java
# 归一化空白后按方法名抽取方法体，逐字节比对 138 个方法

# 引用一致性
git grep -n 'host-core\|ai-contract\|plugin-contract' d1bbfb0 -- 'wuminpy/**'   # 仅 docs 历史 + bridge_packages.json
git grep -n 'TerminalByteSink\|TerminalTcpBridge' d1bbfb0 -- 'wuminpy/modules/**'

# 行数口径（本报告复测；git show + wc -l，含空行，勿用 Measure-Object -Line）
git ls-tree -r --name-only HEAD -- wuminpy/app/src | grep -E '\.(java|kt)$' \
  | while read f; do git show "HEAD:$f" | wc -l; done | awk '{s+=$1} END{print s}'   # 11925

# 构建 / 门禁 / 测试
cd wuminpy
./gradlew.bat :app:assembleDebug --console=plain
./gradlew.bat checkTemplateRuntimeBoundary --console=plain          # 期望：本机 Windows 失败（R04）
cmd.exe /c ".\gradlew.bat :standalone-template:dependencies --configuration debugCompileClasspath"
python tools/check_packaging_policy.py
./gradlew.bat :agent:testDebugUnitTest :trigger:testDebugUnitTest :ai-core:testDebugUnitTest \
              :merminal:testDebugUnitTest :auto:testDebugUnitTest :python-bridge:testDebugUnitTest \
              :plugin-runtime:testDebugUnitTest :codeeditor:testDebugUnitTest \
              :apk-builder-core:testDebugUnitTest --continue --console=plain
```
