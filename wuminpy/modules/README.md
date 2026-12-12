# 模块地图（modules/）

> 代码量口径：`src/main` 下 java+kt，`Get-Content` 行数（含空行），2026-12-10 实测。
>
> 这份文件回答三个问题：**这个模块是干什么的**、**哪些包在哪个模块**、
> **新增模块要改哪些地方**。改动结构前先读它，能少走很多弯路。

模块路径与磁盘位置是**解耦**的：`settings.gradle.kts` 用 `relocated(name, dir)`
把模块名（如 `:core-api`）指向 `modules/<层>/<目录>`，所以
`project(":xxx")` 引用不随目录调整而变。

## L0 契约层（零实现，被所有层依赖）

| 模块 | 代码量 | 职责 | 依赖 |
|------|-------:|------|------|
| `:ai-api` | 127 行 / 4 文件 | AI 契约：AINavigation / AITaskPusher / AIAgentRuntime / ChatEvent | `:core-api` |
| `:core-api` | 83 行 / 5 文件 | 导航/运行时接口：CoderNavigation / PythonNavigation / ScriptRuntime / ScriptInfo | — |
| `:plugin-api` | 75 行 / 3 文件 | 插件契约：IPluginManager / IHostServiceProvider / PluginDescriptor | — |

## L1 基础层（共享工具与配置）

| 模块 | 代码量 | 职责 | 依赖 |
|------|-------:|------|------|
| `:host-config` | 517 行 / 3 文件 | 宿主配置：AppConfig（路径、包名、脚本目录等，Kotlin object） | — |
| `:runtime-shared` | 1,810 行 / 14 文件 | 共享底座：AppContext / LogManager / ServiceRegistry / 通知门面 / 组件管理 | — |

## L2 能力层（可独立复用的子系统）

| 模块 | 代码量 | 职责 | 依赖 |
|------|-------:|------|------|
| `:ai-core` | 1,466 行 / 4 文件 | AI 运行期：AIAgentBridge（任务队列）/ AIMemoryStore / VectorStore | `:ai-api`, `:host-config`, `:runtime-shared` |
| `:automation` | 11,016 行 / 57 文件 | 无障碍平台 + 自动化运行时：服务、桥接、事件中心、手势、截屏、录制、IPC、节点检查器；并承载 agent 工具（`tool/`）、触发器（`scheduler/`）、内嵌 Python 会话（`record/`、`inspector/`） | `:ai-api`, `:core-api`, `:plugin-api`, `:python`, `:python-api`, `:runtime-shared`, `:terminal` |
| `:plugin-runtime` | 1,625 行 / 8 文件 | 插件运行时：加载、发现、签名校验、信任、存储 | `:plugin-api`, `:plugin-sdk`, `:runtime-shared` |

## L2 桥接与 SDK

| 模块 | 代码量 | 职责 | 依赖 |
|------|-------:|------|------|
| `:plugin-sdk` | 353 行 / 4 文件 | 插件开发 SDK：对外 API、常量、基类 | — |
| `:python-bridge` | 4,081 行 / 24 文件 | Java↔Python 桥接：PythonRunner / MethodMatcher / ArgumentConverter / DexLoader / UI 宿主 | `:host-config`, `:runtime-shared` |

## L3 功能层（只依赖 L0-L2 与同层少量横向）

| 模块 | 代码量 | 职责 | 依赖 |
|------|-------:|------|------|
| `:ai` | 5,408 行 / 12 文件 | AI 对话 UI：ChatContentView / AIConfigActivity / 浮窗 / 工具调用视图 | `:ai-api`, `:ai-core`, `:core-api`, `:host-config`, `:merminal`, `:runtime-shared` |
| `:apk-builder-core` | 2,677 行 / 15 文件 | APK 打包核心：签名、依赖解析、清单编辑、模板填充 | `:plugin-api`, `:python-bridge`, `:runtime-shared` |
| `:codeeditor` | 6,033 行 / 25 文件 | 代码编辑器：编辑、高亮、文件浏览 | `:core-api`, `:git`, `:host-config`, `:runtime-shared` |
| `:debug` | 1,028 行 / 5 文件 | 调试器桥：debugpy 接入 | `:runtime-shared` |
| `:git` | 628 行 / 2 文件 | Git 集成：命令封装与状态 | — |
| `:merminal` | 8,848 行 / 31 文件 | 终端模拟器：VT 解析、视图、TCP 桥、Setup 助手 | `:core-api`, `:runtime-shared`, `:terminal` |
| `:terminal` | 298 行 / 3 文件 | 终端公共实现：远程协议、TCP 桥接口、ABI 判定（供 :merminal 与 :automation 复用） | `:runtime-shared` |

## 根目录模块

| 模块 | 代码量 | 职责 | 依赖 |
|------|-------:|------|------|
| `:app` | 11,443 行 / 63 文件 | 主应用：Activity / 导航 / 服务装配 / 剩余 UI（drawer、update、dialog） | `:ai`, `:ai-api`, `:apk-builder-core`, `:automation`, `:codeeditor`, `:core-api`, `:debug`, `:git`, `:host-config`, `:merminal`, `:plugin-api`, `:plugin-runtime`, `:plugin-sdk`, `:python`, `:python-api`, `:python-bridge`, `:runtime-shared`, `:terminal` |
| `:python` | 2,370 行 / 15 文件 | CPython 运行时：C++ 桥接 / Cython / 标准库 assets / .so / 脚本服务层 | `:ai-api`, `:ai-core`, `:core-api`, `:host-config`, `:plugin-api`, `:plugin-sdk`, `:python-bridge`, `:runtime-shared` |
| `:standalone-template` | 780 行 / 8 文件 | 独立打包模板：把脚本打成可独立安装的 APK | `:automation`, `:plugin-api`, `:plugin-runtime`, `:python-bridge`, `:runtime-shared`, `:terminal` |

## 包 → 模块对照表

**看到 `import com.wumin.Xxx` 时用来定位它在哪个模块。**

有 **10 个包跨多个模块**（同包分裂）。这是刻意的权衡，不是疏漏：
拆分模块时**坚持不改 Java 包名**，因为 Python 脚本按全限定名取类
（`JavaClass("com.wumin.python.DexLoader")`），改包名会在运行期才炸。

| 包 | 所在模块 |
|----|---------|
| `com.wumin.ai` | `ai` + `ai-core` |
| `com.wumin.auto` | `automation`（原 `:auto` / `:auto-inspector` 已并入） |
| `com.wumin.core` | `ai-api` + `core-api` + `host-config` + `python-bridge` + `runtime-shared` |
| `com.wumin.core.ai` | `ai` + `ai-api` |
| `com.wumin.core.util` | `host-config` + `runtime-shared` |
| `com.wumin.python` | `python` + `python-bridge` + `standalone-template` |
| `com.wumin.automation.tool` | `automation`（工具实现）+ `app`（经 ToolDispatcher 调用） |
| `com.wumin.wuminpy.apkbuilder` | `apk-builder-core` + `app` |
| `com.wumin.wuminpy.components` | `app` + `runtime-shared` |
| `com.wumin.wuminpy.events` | `app`（历史包名；实现已迁 `com.wumin.automation.events`） |

其余包是单一模块独占，按包名前缀即可推断（如 `com.wumin.merminal.*` → `:merminal`）。

## 新增一个模块要改的地方

1. `settings.gradle.kts` — `relocated("新模块", "modules/<层>/<目录>")`
2. 模块目录建 `build.gradle.kts` + `src/main/AndroidManifest.xml`
3. 该模块的 `namespace` 与 Java 包**不要求一致**；但包名一旦定下就别改（见上）
4. 依赖方在各自 `build.gradle.kts` 加 `implementation(project(":新模块"))`
5. 若新模块是**纯 Java/C++ 参与编译的**（如 `python`），还要同步：
   - `python/src/main/c/CMakeLists.txt` 的 `add_library`
   - `tools/build_native_so.ps1` 的 `$cppFiles` / `$Includes`

## 已解决（本轮结构重构）

| 曾经的问题 | 处理方式 |
|-----------|---------|
| ~~`:agent` → `:merminal` 横向依赖~~ | **已消除**。`TerminalTcpBridge` 移入 `:runtime-shared`，靠 `TerminalByteSink` 接口解耦。原 `:agent` 已并入 `:automation`，`com.wumin.merminal` 引用为 0 |
| `AgentTools` 3064 行上帝类 | **已拆到 798 行（-74%）**，14 个类：`McpProtocol`(协议) / `AgentShellRuntime`(状态机) / `AgentUiTree`(UI树) / `AgentVisionRuntime`(视觉) / 7 个工具族 / `AgentCustomTools` |
| 新模块零测试 | **9 个模块 104 个用例全绿**（2026-12-10 本机 `gradlew :…:testDebugUnitTest` 实测；旧文档写的「91 个」对不上明细，已废弃） |
| `host-core` 名不副实（83 行接口叫 core） | 改名 `core-api`，与 `ai-api` / `plugin-api` 统一为 `-api` 族 |
| 根目录 23 个模块平铺 | 收进 `modules/{api,base,runtime,bridge,feature}/` 五层，模块路径不变（`relocated()` 重定向） |
| `TriggerScheduler.computeNext` 的 `now` 参数失效 | 已修：daily 分支改用 `setTimeInMillis(now)`，不再取墙钟 |

## 剩余事项

| 事项 | 影响 | 建议 |
|------|------|------|
| `:python` 路径依赖目录深度 | `build.gradle.kts` 第 14、84 行用 `"../.."`，移动模块会静默改变 `inSourceTree` 判定 | 真要移动该模块前必须先改成 `rootProject` 形式 |
| `com.wumin.core` 跨 5 个模块 | 看到 `import com.wumin.core.Xxx` 无法判断类在哪个模块 | 只能靠上面的「包 → 模块对照表」缓解。改包名会破坏 Python 按全限定名取类，不能动 |
| `AIAgentBridge`(685 行) 未测 | 任务队列的 push/pop/取消标记依赖文件 IO，无测试保护 | 需要临时目录 + 可注入的路径才能测 |
| `:codeeditor`(6033 行) 零测试 | 全是 UI 操作（`setupUI`/`showCommitDialog`）与网络协议（DAP/LSP） | 无「纯函数 + 算错就坏」的目标，接受不测 |
| `:python` 模块仍 7 合 1 | 运行时 / C++ / Cython / 服务层 / SDK / 示例 / 技能文档混在一起 | 已评估：assets 必须进包、服务层拆分收益低于风险，决定不做 |
| ~~`:agent` → `:trigger` 同层依赖~~ | 原 `:agent`、`:trigger` 已并入 `:automation`（2026-12），同层依赖消失，工具与触发器同模块协作 | — |

## 本轮重构的关键经验

1. **包名是硬约束**：模块可以随便移、随便改名，但 `com.wumin.*` 一个字不能动——
   Python 脚本按全限定名取类，改包名是**运行期才炸**的静默故障。
2. **磁盘位置与模块路径解耦**：`relocated(name, dir)` 让 `project(":xxx")` 引用
   不随目录调整而变，这是能安全重排的前提。
3. **全限定名调用是最隐蔽的耦合**：`com.wumin.merminal.TerminalTcpBridge.INSTANCE`
   这类藏在代码里、不在 import 列表的引用，grep import 扫不到，只有编译才报。
4. **拆分前先看状态耦合**：`AgentTools` 里 40 个工具实现与 `JOBS`/`TERMS`/`EXEC`
   深度耦合，先搬状态机再搬工具族，顺序错了会写出一边清理一边新增的竞态。
