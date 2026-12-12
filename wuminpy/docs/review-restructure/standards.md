# 结构迁移 Standards 轴审查报告

| 项 | 内容 |
| --- | --- |
| 审查范围 | `git 16bf7f7fa3476b928148ea8dfc15097cb3c39df7..d1bbfb0b1dcb7602eae15582961d01a1bfa326a0`（21 个提交，2026-12-10） |
| 审查对象 | 阶段 0–5 全项目模块迁移 + `AgentTools` 按工具族拆分（3064→798 行）+ `TerminalTcpBridge` 收进 `:runtime-shared` + 补单元测试 |
| 明确不审 | `legacy/`（移出版本控制，58597 行删除）、`prefix/`（vendored Python 运行时） |
| 审查依据 | `docs/code-review-standard.md` §3（范围）、§4（强度）、§5 L1/L2 清单、§6.1 严重度分级；`docs/module-map.md` |
| 方法 | 全量 diff + 逐提交 diff；BASE/HEAD 方法体逐字节比对（自写 Python 脚本，按方法名 + 归一化空白）；引用与包名字符串全仓 grep；Gradle 配置对读；测试用例逐个读断言 |
| 审查者 | standards-reviewer（Standards 轴） |

**结论一句话**：这次迁移的"搬家"部分质量很高——`AgentTools` 138 个方法中 132 个方法体逐字节一致、0 个漏搬，C1 的包名/全限定名/`setClassName` 字符串/Python 引用全部未断，构建脚本里没有残留旧模块名；但有 2 项 S1 必须先修才能合并：daily 触发修复**没有一条能失败的回归断言**，`AgentToolRegistry` 头部注释自相矛盾；另有 3 项 S2 指向同一根因：拆分只减小了文件体积，没有建立单向依赖（`AgentTools ⇄ AgentShellRuntime/AgentUiTree` 类级互引仍在）。

---

## 一、严重度汇总

按 §6.1 分级，共 16 条：

| 严重度 | 数量 | 条目 |
| --- | --- | --- |
| S0 阻断 | 0 | — |
| S1 严重 | 2 | S-01 daily 修复无可失败回归测试；S-02 registry 注释自相矛盾 |
| S2 一般 | 3 | S-03 类级双向依赖；S-04 拆分不彻底（AgentTools 仍混装工具+内核）；S-05 通配静态导入掩盖跨类依赖 |
| S3 轻微 | 7 | S-06…S-12 |
| S4 建议 | 4 | S-13…S-16 |

按 §6.2 合并矩阵：**存在未修复 S1 → 禁止合并**，除非主维护者书面豁免（写明理由、责任人、≤5 工作日修复期限）。S2 为 3 条（不超 3），修完 S1 后登记 follow-up 即可合并。

---

## 二、问题清单

### S1-01 daily 触发时间的修复没有被测试钉死

- **位置**：`modules/feature/trigger/src/test/java/com/wumin/trigger/TriggerSchedulerTest.java:60-73`；被修代码 `modules/feature/trigger/src/main/java/com/wumin/trigger/TriggerScheduler.java:82-92`
- **问题**：修复提交 39ee441 给 `nextDaily` 加了「从 now 出发、若今天该时刻已过则顺延一天」的语义（`candidate.setTimeInMillis(now)`），这是本次唯一的逻辑修复。但两个 daily 用例都只断言区间，没有任何用例断言精确结果，也没有一条能在"退回旧行为"时失败（§5.5「可回归：修的每个 bug 都应附带一个能复现它的测试」）。
- **证据**：
  ```java
  // TriggerSchedulerTest.java:61-66
  long next = TriggerScheduler.next("daily", "09:30", NOW);
  assertTrue(next > NOW);
  assertTrue(next <= NOW + 24 * 3600_000L);
  // :69-73 dailyPicksEarliestOfMultipleTimes —— 名字说"取最早"，断言却同上
  long next = TriggerScheduler.next("daily", "23:59,00:01", NOW);
  assertTrue(next > NOW);
  assertTrue(next <= NOW + 24 * 3600_000L);
  ```
  而且拦截能力依赖默认时区：`NOW = 1_700_000_000_000L`（:18，= 2023-11-14T22:13:20Z）。在 `Asia/Shanghai` 下本地是 06:13 < 09:30，若误实现成"总是明天"，返回 now+27h17m 会超出上界 → 失败；在 `UTC` 下本地 22:13 > 09:30，"总是明天"与正确值恰好相同 → 测试仍然通过。同一份代码在不同机器上对同一个 bug 一个拦一个放。
- **修复方向**：给 `next()` 的 daily 分支固定时区（见 S-12），并把断言改成精确值，例如 `assertEquals(NOW + 11h16m40s, next)`；另补一条 `dailyRollsToTomorrowWhenTimePassed`（构造本地时间已过 09:30 的 NOW，断言 +1 天）——这条才是能复现原 bug 的回归。

### S1-02 AgentToolRegistry 头部注释自相矛盾，且指称已迁走的旧分支

- **位置**：`modules/feature/agent/src/main/java/com/wumin/wuminpy/agent/AgentToolRegistry.java:12-15`
- **问题**：同一段注释里同时写着"未迁移的工具仍走 `AgentTools.call()` 的旧分支"、"75 个内置工具全部迁入注册表"、"不要在这里残留「已全量迁移」的误解"三种互斥说法；而 `call()` 本次已整体搬到 `McpProtocol`，`AgentTools` 里根本没有旧分支可走。§5.4 明确「发现注释与代码矛盾按 S1 处理」。
- **证据**：`AgentToolRegistry.java:12-15`
  ```java
  * MCP 工具注册表。清单由注册表生成，调用优先查注册表；
  * 未迁移的工具仍走 AgentTools.call() 的旧分支，迁移完成后再删除旧分支。
  * 当前状态：75 个内置工具全部迁入注册表；list() 只负责合并运行时自定义工具。docs/optimization-plan-phase2.md 的 B 阶段已结束。
  * docs/optimization-plan-phase2.md 的 B 阶段分批迁移。不要在这里残留「已全量迁移」的误解。
  ```
  交叉验证：`grep "AgentTools.call"` 全仓 0 命中（`McpProtocol.java:60` 之后 `call` 只在 `McpProtocol` 内）；`:14` 与 `:15` 的"B 阶段已结束/分批迁移中"直接冲突。
- **修复方向**：整段重写为现状描述（"清单由注册表生成；`McpProtocol.call` 先查注册表、再查运行时自定义工具；75 个内置工具全部在 `static {}` 注册"），把 phase2 的历史留在 `docs/`。

### S2-01 拆分没有打断类级双向依赖

- **位置**：`AgentTools.java:24-25`、`AgentShellRuntime.java:21`、`AgentUiTree.java:24-25,64`
- **问题**：拆分后 `AgentTools` 与两个新类互相引用，形成环。文件从 3064 行降到 798 行，但依赖方向没变——这违背拆分的目的（L2「架构与模块归属」；§6.1 S2「职责混乱」）。
- **证据**（脚本按方法名扫描互引，全部实命中）：
  - `AgentTools` → `AgentShellRuntime.runProcess`、`AgentUiTree.globalAction`
  - `AgentShellRuntime` → `AgentTools.cleanBanner / requireString / shellQuote`
  - `AgentUiTree` → `AgentTools.ok / safeForeground`

  编译期靠 `import static ...*`（见 S-05）让环"看不出来"，可见性也从 `private` 放宽到包级（`shellQuote`/`cleanBanner` 由 `private static` 变 `static`）。
- **修复方向**：抽一个明确的底层 `AgentKernel`（`P`/`ParamException`/`requireString`/`ok`/`safeForeground`/`shellQuote`/`cleanBanner`，全部 `static`、不反向依赖任何工具类），让 `AgentTools`、`AgentShellRuntime`、`AgentUiTree` 单向依赖它；`shellQuote`/`cleanBanner`/`runProcess` 按语义归 `AgentShellRuntime`（测试随之迁移，见 S-09），`globalAction` 归 `AgentUiTree` 并在 `AgentTools` 侧只保留调用。

### S2-02 拆分不彻底：AgentTools 仍是"半个工具实现 + 共享内核"

- **位置**：`AgentTools.java:64-66,590,595` 及 `app_status/debug_info/app_launch/key/mcp_server/http_fetch/events_*` 等方法；`AgentToolRegistry.java:57-92`
- **问题**：798 行里仍有 7 个工具实现（`app_status`、`debug_info`、`app_launch`、`key`、`mcp_server`、`http_fetch`、`events_recent/events_wait/events_emit`）与共享内核混装；注册表里的 `AppStatusTool`/`DebugInfoTool`/`AppLaunchTool` 只是薄壳，`execute()` 直接回调 `AgentTools.appStatus/debugInfo/launch`。于是"新增工具只需实现 AgentTool"的契约对这三个工具不成立，新人无法从类名判断代码归属（§5.3 命名表达意图）。
- **证据**：`AgentToolRegistry.java` static 块 = `register(AppStatusTool/DebugInfoTool/AppLaunchTool)` + 6 个 `install(...)`；`AgentTools` 剩余方法清单中上述 7 个工具与 `P`/`ParamException`/`requireString`/`schema`/`tool`/`waitArgs` 等内核方法并列。
- **修复方向**：把 7 个工具搬进对应 `AgentTool` 实现（或 `AgentTasks*`/`AgentNetRuntime` 之类的族类），`AgentTools` 只留内核（甚至可改名为 `AgentKernel`，与 S-01 合并处理）。这与 S2-01 是同一根因的两个面，建议一次做完。

### S2-03 通配静态导入掩盖了跨类依赖

- **位置**：`AgentTools.java:24-25`、`AgentShellRuntime.java:21`、`AgentUiTree.java:24-25,64`、`AgentVisionRuntime.java:24-25,64`、`AgentCustomTools.java:60-61`、`McpProtocol.java:60`
- **问题**：BASE 的 `AgentTools` **一条 `import static` 都没有**（`git show 16bf7f7:.../AgentTools.java | grep '^import static'` 为空），拆分后新增 12 处通配静态导入。后果是 `ok()`、`requireString()`、`runProcess()` 之类符号在调用点看不出属于哪个类，S2-01 的环因此不可见，也让后续无法用"删掉没用的 import"来发现死依赖。
- **证据**：见上列行号；另 `AgentVisionRuntime.java:25` 的 `import static ...AgentUiTree.*` 在本文件中**零引用**（实测该文件只用到 `AgentShellRuntime.baseEnv` 一个外来符号），是纯噪音。
- **修复方向**：改成显式静态导入（IDE 一键可做），至少把 `AgentUiTree.*` 从 `AgentVisionRuntime`/`AgentTools` 里删到只剩真正用到的方法；同时给项目加 `UnusedImports`（L0 手段），否则这类问题下次还会回来。

### S3-01 merminal 的 proguard keep 规则指向已被搬走的类

- **位置**：`app/proguard-rules.pro:39`
- **问题**：`-keep class com.wumin.merminal.TerminalTcpBridge { *; }` 已失效——`TerminalTcpBridge` 本次搬进 `:runtime-shared`，包名改为 `com.wumin.terminal`（`modules/base/runtime-shared/src/main/java/com/wumin/terminal/TerminalTcpBridge.kt:10`）。全仓既无对该类的反射引用，也无 `JavaClass("com.wumin.merminal.TerminalTcpBridge")` 字符串，所以它当前只是无效配置；但若有人照抄这条规则给新类，会以为 keep 已生效。
- **证据**：同文件 `:37-38` 的 `com.wumin.merminal.TerminalNavigationImpl`、`TerminalService` 仍有效（这两个类还在 `:merminal`）；只有 `:39` 失效。引用方是静态调用（`VSCodeBridge.java:15,89,107`、`AgentServer.java:418,420`、`TerminalService.kt:3`），不需要 keep。
- **修复方向**：删除该行；若 `:runtime-shared` 的 `TerminalTcpBridge` 确实需要 keep（反射/JS 桥），改写成 `com.wumin.terminal.TerminalTcpBridge` 并在注释里说明原因。

### S3-02 AgentCustomTools 顶部残留旧类的 javadoc，且与 import 交错

- **位置**：`AgentCustomTools.java:51-61`
- **问题**：拆分时把 `AgentTools` 的类注释原样留在文件顶部，中间夹了两条 `import static`，之后才是本类真正的注释。Java 里注释与 `import` 之间的位置不构成类文档——这段 javadoc 变成**悬空注释**（javadoc 工具会告警），且其中 `{@link #call}` 在本类已不存在。类注释"App 工具集（MCP）…统一通过 call 分发"描述的是 `AgentTools`，不是自定义工具。
- **证据**：`:51-58` 是旧注释，`:60-61` 是 import，`:63-68` 才是
  ```java
  /** 自定义工具：用户在设备上放置的 JSON 描述 + 脚本，动态注册为 MCP 工具。
   *  从 AgentTools 拆出。… */
  final class AgentCustomTools {
  ```
- **修复方向**：删除 `:51-58`，把 import 移到文件顶部 import 区，保留 `:63-68`。

### S3-03 AgentTool 注释指向已迁走的方法

- **位置**：`AgentTool.java:9-10`
- **问题**：`"不再同时改 AgentTools.list() 与 AgentTools.call()"` —— 两者本次都搬到了 `McpProtocol`，`AgentTools` 里已无这两个方法。属 §5.4「过期注释」。
- **修复方向**：改为"新增工具只需实现本接口并在 `AgentToolRegistry` 注册"。

### S3-04 AgentShellRuntimeTest 的类名与被测对象不符

- **位置**：`modules/feature/agent/src/test/java/com/wumin/wuminpy/agent/AgentShellRuntimeTest.java:21-39,46-62`
- **问题**：7 个用例全部调用 `AgentTools.shellQuote`（`:21-39`）与 `AgentTools.cleanBanner`（`:46-62`），两个被测方法仍留在 `AgentTools.java:590,595`。按类名找测试的人会找不到，改 `AgentShellRuntime` 也不会跑到这些用例。
- **证据**：用例断言本身质量不错（含 `it's` → `'it'\''s'` 这类正确性用例），问题只在归属。
- **修复方向**：随 S2-01 把 `shellQuote`/`cleanBanner` 移入 `AgentShellRuntime` 后，测试即名副其实；若暂不移动，至少改名 `AgentShellHelpersTest`。

### S3-05 AgentUiTree 里静态导入自己

- **位置**：`AgentUiTree.java:25`
- **问题**：`import static com.wumin.automation.tool.AgentUiTree.*;` 写在 `AgentUiTree.java` 内部，自我导入，恒为空操作。是拆分时从别的文件复制 import 头带进来的。
- **修复方向**：删除。

### S3-06 测试提交的信息口径不自洽

- **位置**：提交 `39ee441`
- **问题**：标题写"补单元测试（68 个）"，正文列新增 `7+8+9+8=32`，又写"合计 68 个测试（含原有 13 个）"（32+13=45≠68），末尾还出现"新增测试（45 个断言点）"第三个数字。实际 68 = 39ee441 的 45 + 后续 `e990935` 的 23（merminal 12+11）；而 39ee441 当时这 23 个还不存在。今天这 8 个测试文件恰好合计 68 个用例（28+9+8+12+11），数字对得上纯属把两个提交合并计数。
- **证据**：`git show --stat 39ee441` 的文件清单不含 merminal 测试；`e990935` 才加 `KeyHandlerTest`(12)/`WcWidthTest`(11)。
- **修复方向**：历史提交不便改写，但应在 `docs/` 或总报告里给出正确口径（"本次迁移共新增 68 个用例，分两个提交：45 + 23"），避免后续引用错误数字。

### S3-07 AgentCustomTools 里的死分支

- **位置**：`AgentCustomTools.java:88,94,142`
- **问题**：拆分后 `toolsDir()` 恒返回非 null 的 `File`（`:81-83`），于是 `:88` `dir == null ? null : …`、`:94` `dir != null && …`、`:142` `tools == null ? LEGACY_TOOLS_DIR : …` 三个判断都不可达。BASE 即存在，但本次拆分类时是"顺手清理"的最佳时机，留着会让读者以为 null 是可能的输入。
- **证据**：`:81-83` `static File toolsDir(Context context) { return new File(context.getFilesDir(), TOOLS_SUBDIR); }`。
- **修复方向**：删死分支；若确实要支持 null（见 S-13），改成显式 `requireNonNull` 并在注释写明。

### S3-08 daily 测试没有固定时区

- **位置**：`TriggerSchedulerTest.java:18,61-73`；`TriggerScheduler.java` 内 `Calendar.getInstance()` 走默认时区
- **问题**：`next("daily", …)` 的期望值依赖 JVM 默认时区，同一测试在 CI（常为 UTC）与开发机（Asia/Shanghai）结论不同——这正是 S-01 能被"放行"的原因。§5.5 的"可回归"要求测试在任何环境对同一 bug 都给同一结论。
- **修复方向**：`next()` 增加 `TimeZone` 参数（或在测试里 `TimeZone.setDefault` + `@After` 复原），断言用固定时区的精确毫秒值。

### S4-01 McpProtocol.list() 的 null context 路径

- **位置**：`McpProtocol.java:74-76`（无参 `list()` 传 `null`）→ `AgentCustomTools.toolsDir`（`AgentCustomTools.java:81-83`，无 null 守卫）
- **问题**：BASE 的 `toolsDir()` 有 `if (context == null) return null;`，本次拆分时被删掉（方法体比对 6 处差异中唯一一处非机械改动），于是 `McpProtocol.list()` 的无参重载一旦被调用就是 NPE。当前**不可达**：唯一调用方是 `AgentServer.java:344` 的 `list(appContext)`，无参重载无调用点，所以按 S4 记录而非 S1。
- **修复方向**：删除无参重载（更干净），或恢复 `requireNonNull(context, "context")` 让失败尽早暴露。

### S4-02 AgentVisionRuntime 未使用的静态导入

- **位置**：`AgentVisionRuntime.java:25`
- **问题**：`import static ...AgentUiTree.*` 在本文件零引用（实测本文件只用到 `AgentShellRuntime.baseEnv`）；通配导入不会被任何"未使用导入"检查发现，属 S2-03 的实例。
- **修复方向**：删除；并考虑给 L0 加 `-Xlint` / ktlint 的未使用导入规则。

### S4-03 日志 tag 沿用旧类名

- **位置**：`AgentCustomTools.java:110`
- **问题**：`Log.w("AgentTools", …)` —— 日志里出现的是已经不存在的归属，排查时按 tag 过滤会漏。
- **修复方向**：改 `"AgentCustomTools"`。

### S4-04 拆分残留的空行与重复实现

- **位置**：`AgentTools.java`（`javaCall` 附近 `:176-190` 区间，方法移除后留下连续空行与孤立 `}` 间空段）；`AgentServer.java:436` 的 `private safeForeground()` 与 `AgentTools.safeForeground` 重复
- **问题**：前者是机械拆分留下的格式噪音（L0 格式问题，不阻塞）；后者是 BASE 就有的重复实现，本次拆分本可顺手合并，留着意味着"同一语义两处实现"的隐患继续存在。
- **修复方向**：格式化 `AgentTools`；把 `AgentServer` 的私有实现改为调用 `AgentTools.safeForeground`（或反向收编到一个内核方法）。

---

## 三、逐项核查记录（含通过项）

### 3.1 行为保持：这是重构，不是改行为 —— 通过

- **方法级逐字节比对**：BASE `AgentTools` 静态方法 138 个 → HEAD 分布在 8 个类中，**按方法名+归一化空白后 132 个方法体完全一致，0 个方法在 HEAD 中缺失**。差异 6 处全部有解释：
  | 方法 | HEAD 位置 | 差异性质 |
  | --- | --- | --- |
  | `list(Context)` | `McpProtocol.java` | `customTools(context)` → `AgentCustomTools.customTools(context)`，纯改调用目标 |
  | `call(Context,String,JSONObject)` | `McpProtocol.java` | `findCustomTool/runCustomTool` → `AgentCustomTools.*`，纯改调用目标 |
  | `yoloExport(Context,JSONObject)` | `AgentVisionRuntime.java` | `call(…)` → `McpProtocol.call(…)` |
  | `modelsList(Context,String)` | `AgentVisionRuntime.java` | `readJsonFile(…)` → `AgentCustomTools.readJsonFile(…)` |
  | `javaCall(Context,JSONObject)` | `AgentTools.java` | 只删掉已迁走的 `shellExec`，并把 `shellQuote/cleanBanner` 由 `private` 放宽为包级 |
  | `toolsDir(Context)` | `AgentCustomTools.java` | **唯一语义改动**：删掉 `if (context == null) return null;`（见 S4-01） |
- **无漏搬 / 无重复搬**：`shellExec` 完整出现在 `AgentShellRuntime`（方法体一一对应），`AGENT_TOOLS` 之外的 75 个工具名无重复注册（注册表是 `LinkedHashMap` + `put`，重名会静默覆盖——本次 `name()` 返回值的清单与实际注入的工具一一对应，未发现覆盖）。
- **职责切分**：`AgentShellRuntime`（进程/管道/终端会话/job）、`AgentUiTree`（无障碍树）、`AgentVisionRuntime`（截图/视觉/模型导出）、`AgentCustomTools`（运行时自定义工具）、`McpProtocol`（协议分发）边界清晰，无同一方法落在两处。唯一问题是不彻底（S2-02）与环（S2-01）。
- **可见性**：24 条 `private → package-private` 的放宽全部有跨类调用支撑（`EXEC/JOBS/TERMS/TERM_IDLE_MS/Job/TermSession/baseEnv/drain/newJobId` 等），没有无理由放宽。

### 3.2 C1 引用一致性 —— 通过

| 检查项 | 结论 | 证据 |
| --- | --- | --- |
| Java 包名/类名未变 | 通过 | `com.wumin.automation.tool.*`、`com.wumin.merminal.*` 保持；`AbiDetector.kt:10`、`TerminalActivity.kt:28`、`TerminalNavigationImpl.java:8` 等仍为 `com.wumin.merminal` |
| `setClassName` 字符串类名 | 通过 | `trigger/RecordFloatyService.java:238`、`trigger/TriggerService.java:136` 用 `"com.wumin.wuminpy.MainActivity"`，类未改名 |
| Manifest | 通过 | 迁移未改 `MainActivity`/`TriggerService`/`TerminalActivity` 的 `android:name` |
| Python 侧 `JavaClass("com.wumin.*")` | 通过 | `python/src/main/assets/python/wumin/android.py:25` 等仍为全限定名；`:python` 模块本次未搬（见 3.3 末条） |
| proguard 字符串 | **1 处失效** | `app/proguard-rules.pro:39`（S-06） |

### 3.3 构建与门禁（C2/C3）—— 通过

- `settings.gradle.kts`：`relocated("runtime-shared"→modules/base/runtime-shared, :88)`、`relocated("ai-core"→modules/runtime/ai-core, :95)`、`relocated("python-bridge"→modules/bridge/python-bridge, :98)`、`relocated("merminal"→modules/feature/merminal, :104)`、`relocated("trigger"→:108)`、`relocated("agent"→:109)` —— 16 个模块全部走 `relocated() + projectDir` 重定向，无遗留 `projectDir = file("../…")`。
- `project(":xxx")` 引用：全仓无 `":host-core"`/`":ai-contract"`/`":plugin-contract"` 旧名（grep 0 命中）；`-api` 新名（`:ai-api`/`:core-api`/`:plugin-api`）在 `agent`/`trigger`/`app` 依赖里一致。
- 根 `build.gradle.kts:51-59` 门禁 forbidden 集合已同步为 `:ai, :ai-api, :auto-inspector, :python, :core, :core-api, :host-config`，`allowed = :auto`（`:60`）；`checkTemplateRuntimeBoundary`（`:98`）与 `checkRuntimeModularization`（`:103-107`，`dependsOn` 两个检查）接线完整。旧模块名已不在 forbidden 里（因为已经不存在），不存在"门禁守着一个死名字"的情况。
- assets 三处同步：`modules/feature/merminal/build.gradle.kts:52-66`（`assets.excludes.addAll`）、`:70+`（`MergeSourceSetFolders` 的 `doLast` 用 `layout.buildDirectory` 相对路径）、`modules/bridge/python-bridge` 同类逻辑，全部使用**模块相对路径**，模块整体搬迁后自动跟随，未出现写死 `../app/…` 的旧路径。**通过**。
- 说明（不计入 Standards 问题，留给 Spec 轴）：`:python` 仍留在 `wuminpy/python/`（`settings.gradle.kts:113 include(":python")`，`:69-71` 注释写明"留到阶段 5（拆 python）时一并改成 rootProject 相对路径"），属计划内延期而非遗漏。

### 3.4 横向依赖 —— 通过

| 断言 | 结论 | 证据 |
| --- | --- | --- |
| `:agent` 不再依赖 `:merminal` | 通过 | `modules/feature/agent/build.gradle.kts:33-44` 只有 `:auto, :runtime-shared, :plugin-api, :core-api, :ai-api, :python, :trigger` |
| `:python`(bridge) 依赖收窄 | 通过 | `modules/bridge/python-bridge/build.gradle.kts:24-25` 仅 `api(:runtime-shared)` + `implementation(:host-config)` |
| `:runtime-shared` 收编后无反向依赖 | 通过 | `modules/base/runtime-shared/build.gradle.kts` 中 `project(` 0 命中（叶子模块） |
| `:trigger` 不反向依赖 `:agent` | 通过 | `modules/feature/trigger/build.gradle.kts:35-42` 为 `:auto, :python, :runtime-shared, :core-api, :ai-api` |
| `TerminalTcpBridge` 只被上层引用 | 通过 | 引用方 `VSCodeBridge`/`AgentServer`/`TerminalService` 均为 app 或 `:merminal`，方向正确 |

### 3.5 测试质量

| 测试类 | 用例 | 评价 |
| --- | --- | --- |
| `McpProtocolTest` | 8 | **好**。断言具体字段（`rpcError` 的 code/message、`rpcFailure` 省略 null id、`toContent` 图片拆分与默认 mime），非"不抛异常"式断言 |
| `KeyHandlerTest` | 12 | **好**。对精确转义序列（`ESC[A`、SS3 `OA`、`\r`、`\u007F`、`\u0008`、Ctrl-Space `\0`、numpad `5` vs `ESC Ou`）逐个断言，并显式覆盖"返回 null = 交给普通输入"这一契约 |
| `TriggerSchedulerTest` | 9 | **部分**。cron/interval 精确；daily 两项见 S-01/S-08 |
| `AIMemoryStoreTest` | 8 | 通过（断言读写往返与容量/命中行为） |
| `AgentToolRegistryTest` | 9 | 通过（清单数量、schema 合法性、未知工具抛 `ToolNotFoundException`） |
| `PathPolicyTest` | 4 | 通过（路径逃逸用例） |
| `AgentShellRuntimeTest` | 7 | 断言有效，归属错误（S-09） |
| `WcWidthTest` | 11 | 通过（东亚宽字符/组合字符宽度） |
| 合计 | 68 | 无空断言、无恒真断言（`assertTrue(true)` 0 命中）、无"只测 getter" |

补充：`AgentToolRegistryTest`/`PathPolicyTest` 在 `git show --stat` 里显示为 `0` 行变更，是**纯改名**（`app/src/test` → `:agent`），已核实文件非空（82/38 行）。

### 3.6 代码规范（L1 §5.3/§5.4）

- 命名：新类 `AgentShellRuntime`/`AgentUiTree`/`AgentVisionRuntime`/`AgentCustomTools`/`McpProtocol` 语义清晰；`merminal` 历史拼写沿用（符合 §5.3 注释"历史名保持不动"）。
- 无注释掉的代码块残留；无新增 `catch {}` 空异常；新增代码没有引入 `!!`（Kotlin 侧）或裸 `Runtime.exec(String)`。
- 问题集中在过期注释（S-02/S-03/S-04）与 import 卫生（S-05/S-15）。

### 3.7 提交粒度与可回滚性 —— 通过

21 个提交按阶段切分（模块搬迁 / `-api` 改名 / AgentTools 拆分 / 测试补充 / 修复），每个搬迁提交只动路径与引用，`git revert` 单提交可回滚；`AgentTools` 拆分单独成提交，未与模块搬迁混在一起。唯一瑕疵是 39ee441 与 e990935 的测试计数口径（S-11），不影响可回滚性。

---

## 四、总体评估

**做对的部分（占绝大多数）**：这是一次纪律性很强的机械迁移。138 个方法里 132 个逐字节一致、0 漏搬、0 新增重复实现；包名、Manifest、`setClassName` 字符串、Python `JavaClass` 全限定名、assets 相对路径全部保住；Gradle 侧 `relocated()` 与门禁 forbidden 集合同步更新，没有"改了名但门禁还守着旧名"的经典事故；提交按阶段切分、可单独回滚。按 §5 的 L1 清单，`5.1 正确性/5.2 错误处理/5.6 构建可移植性/5.7 安全` 未发现本次引入的问题。

**需要先修的**（按 §6.2，S1 未修复则禁止合并）：
1. **S-01** daily 修复补一条能失败的回归断言（并顺带 S-08 固定时区）——这是本次唯一的逻辑改动，也是唯一"修了但没被钉住"的地方；
2. **S-02** 重写 `AgentToolRegistry` 头部注释；
3. **S-06/S-09/S-02/S-03** 等 S3 建议本次顺手改（§6.2「S3 建议本次顺手改」），成本都很低。

**架构上值得记一笔**：S-01/S-02（拆分不彻底）与 S-03（环）说明 `AgentTools` 拆分完成了"体积目标"（3064→798），但没完成"依赖目标"。若下一轮还要继续拆，建议先抽内核再拆工具族，否则新类会继续靠通配静态导入与 `AgentTools` 互相调用。

---

## 五、未覆盖项

1. **真机回归**：按团队约定不做（迁移过程中已做过 7 项 PASS），本报告的行为保持结论仅基于代码静态比对，不等于运行时等价。
2. **Kotlin 侧逐行等价**：`:merminal` 的 23 个用例只审了"测什么、断言是否有效"，未对 `TerminalActivity/TerminalController/TerminalService` 的 `git mv` 前后做逐行 diff（Java 侧做了方法级逐字节比对）。
3. **`checkTemplateRuntimeBoundary` 实跑**：只核对了门禁的配置与接线，实际执行结果归"构建与测试验证"任务。
4. **`legacy/`、`prefix/`**：按范围排除。
5. **`:python` 模块内部**：本次未搬迁（`settings.gradle.kts:113`），其 `build.gradle.kts` 第 14/84 行的 rootProject 相对路径属已知延期项，归 Spec 轴。
