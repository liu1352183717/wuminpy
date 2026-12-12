# 全项目结构迁移：计划与执行记录

> **历史执行记录（2026-12-10 更新）**：本文档中的 `:agent` / `:trigger` 两个模块已合并进 `:automation`（tool/ 与 scheduler/ 子包），涉及这两个模块的行文应理解为已迁移；当前模块清单以 `docs/module-map.md` 与 `modules/README.md` 为准。


> 状态：**已执行完毕**（2026-12）。计划内 6 个阶段完成 4 个、1 个部分完成、
> 1 个经评估决定不做；此外追加了 `AgentTools` 拆分、91 个单元测试、
> 横向依赖消除三件计划外的工作。
>
> 本文既是当初的计划，也是执行记录 —— 每条计划的修正都保留在原文里，
> 便于对照「当初怎么想」与「实际什么情况」。
>
> 范围：`wuminpy` 整个 Gradle 多模块工程（23 个模块）
> 前置：桥接层（`python/src/main/c`）已完成子系统分目录，本文不重复

---

## 1. 调研结论（数据）

### 1.1 模块规模

| 模块 | Java/Kotlin | 文件 | 备注 |
|------|------------:|-----:|------|
| `app` | 19062 | 97 | 主应用，含 5 个可独立的能力包 |
| `merminal` | 9255 | 35 | 终端模拟器 |
| `ai` | 7008 | 16 | AI 对话 UI + 记忆 + 向量库 |
| `codeeditor` | 6108 | 27 | 代码编辑器 |
| `python-bridge` | 4477 | 29 | Java 桥接（已按职责拆类） |
| `auto` | 2905 | 23 | 自动化引擎 |
| `apk-builder-core` | 2852 | 18 | APK 打包核心 |
| `python` | 2501 | 18 | CPython 宿主（另有 C++ 3.0MB、assets 11MB、so 19MB） |
| `plugin-runtime` | 1672 | 9 | 插件运行时 |
| `runtime-shared` | 1210 | 12 | 共享工具 |
| `auto-inspector` | 1069 | **1** | 单文件 1069 行 |
| `debug` | 1058 | 5 | 调试器桥 |
| `standalone-template` | 929 | 9 | 独立打包模板 |
| `git` | 653 | 2 | Git 集成 |
| `host-config` | 533 | 3 | 宿主配置 |
| `plugin-sdk` | 356 | 4 | 插件开发 SDK |
| `ai-api` | 127 | 4 | AI 契约 |
| `core-api` | **83** | 5 | 5 个接口（导航/运行时） |
| `plugin-api` | **75** | 3 | 插件契约 |

`python` 模块的 Java 部分只是它的一部分；该模块同时包含
C++ 桥接（已整理）、Cython 胶合层、CPython 标准库 assets、
Python SDK（`assets/python/wumin` 21743 行 / 97 文件）、
**示例代码（`assets/example` 5038 行 / 106 文件）**、技能文档。

### 1.2 依赖关系

```
runtime-shared  ← 被 10 个模块依赖（事实上的基础层）
core-api       ← ai-api, ai, merminal, codeeditor, python, app
host-config     ← python-bridge, ai, codeeditor, python, app
ai-api     ← ai, python, app
plugin-api ← apk-builder-core, plugin-runtime, python, app
plugin-sdk      ← plugin-runtime, python? , app, plugins/*
python-bridge   ← python, apk-builder-core, app, standalone-template
python          ← app
auto            ← auto-inspector, app, standalone-template
ai              ← python, app
app             ← 17 个模块（聚合者）
```

两个反直觉的边：
- **`python` → `ai`**：Python 运行时依赖 AI 实现模块。
- **`python` → `plugin-sdk`**：运行时依赖插件开发 SDK。

---

## 2. 问题清单（按影响排序）

### P1. `app` 过大且混装能力

19062 行 / 97 文件，内部已有子包但每个子包都够独立成模块：

| 包 | 行数 | 是否可独立 |
|----|-----:|-----------|
| `agent/` | 4880 | ✅ 含 MCP 服务 + 工具执行 + 内联 Python 会话 |
| `ui/` | 3624 | ⚠️ 与 app 强耦合（Activity/导航），暂不拆 |
| `apkbuilder/` | 1606 | ✅ 纯 UI + 流程，核心逻辑已在 `:apk-builder-core` |
| `trigger/` | 1528 | ✅ 触发器调度 |
| `components/` | 813 | ✅ 组件管理 |
| `drawer/` | 623 | ⚠️ 导航 UI，留在 app |
| 其余 | ~2000 | 留在 app |

### P2. AI 域分裂在三处，边界不清

| 位置 | 行数 | 实际职责 |
|------|-----:|---------|
| `:ai` | 7008 | 对话 UI（FloatingChatView/ChatAdapter）、配置、记忆、向量库、`AIAgentBridge` |
| `app/agent/` | 4880 | **MCP HTTP 服务**（AgentServer）、工具执行、`InlinePythonSession` |
| `:ai-api` | 127 | 契约 |

同一个「AI Agent」被切成前端（`:ai`）与执行后端（`app/agent`），
而执行后端藏在 app 里、无法被其他模块或测试单独依赖。
`AIAgentBridge`（`:ai`）与 `AgentServer`（`app/agent`）职责相邻却分居两处。

### P3. `python` 模块职责过载（7 合 1）

一个 Gradle 模块同时承担：

1. CPython 运行时宿主（assets 标准库 11MB）
2. C++ 桥接（已整理为 5 子目录）
3. Cython 胶合层
4. Java 脚本服务层（`ScriptManager`/`ScriptProcessPool`/`PythonScriptService`…）
5. Python SDK 分发（`assets/python/wumin` 21743 行）
6. **示例代码**（`assets/example` 5038 行 / 106 文件）
7. 技能文档（`assets/skills`）

其中 6 是明显不该进主包 APK 的内容；5 是可以独立版本化分发的 SDK。

### P4. 契约模块命名三套风格并存（✅ 阶段 3 已解决）

| 模块 | 风格 | 问题 |
|------|------|------|
| 原名 `host-core` | `host-` 前缀 | 名字说是 core，实际只有 5 个接口（83 行） |
| 原名 `ai-contract` | `-contract` 后缀 | ✅ 风格正确 |
| 原名 `plugin-contract` | `-contract` 后缀 | ✅ 风格正确 |
| `plugin-sdk` | `-sdk` | ✅ 合理 |
| `apk-builder-core` | `-core` 后缀 | "core" 不传达信息（核心与非核心的界线无人知道） |

`host-core` 与两个 `-contract` 是同一类东西（接口契约），命名却不同族。
**处理**：已统一为 `core-api` / `ai-api` / `plugin-api`（阶段 3）。

### P5. 仓库体积构成与直觉不符

> ⚠️ **本节数据经过一次修正**。初版计划用 `du -sh backup` 得出「备份占仓库八成、
> 可瘦身 25MB」，那是**目录磁盘大小**，不是 git 跟踪体积，结论完全错误。
> 下面是用 `git ls-files` 逐个 `stat` 累加后的真实数据。

仓库被跟踪总量 **30.03 MB / 1328 文件**，构成：

| 目录 | 体积 | 性质 | 可清理？ |
|------|-----:|------|---------|
| `standalone-template/jniLibs/` | 13.51 MB | 预编译 .so（libpython3.14 5.54MB、libcrypto 3.55MB…） | ❌ 产出物，删了模板无法构建 |
| `python/src/main/jniLibs/` | ~4.0 MB | 同上（libc++_shared 1.36MB、libomp 1.18MB…） | ❌ 同上 |
| `python/src/main/c/wumin/*.c` | ~3.0 MB | **Cython 生成物**（bridge.c 0.92MB、proxy.c 0.64MB…） | ⚠️ 可再生，但移出需让构建流程先跑 cythonize |
| `legacy/` | 2.32 MB | 旧版桥接源码归档（`wumin_old_bridge`） | ✅ 已处理（阶段 0） |
| `backup/` | 0.59 MB | bench 基准 + 基准 .so + 测试输出 | ⚠️ **被 3 处门禁依赖**，只有 `.tar.gz` 快照可清 |
| 其余代码/文档 | ~6.6 MB | 源码与文档 | — |

`backup/*.tar.gz`（18 个，14 MB）**早已被 `.gitignore` 挡住**，只是占本地磁盘。

**真正的结论**：仓库里 17.5 MB 是必需的预编译二进制，这是「.so 入库换构建可复现」
的主动选择，不是污染。可清理空间约 5.3 MB（legacy 2.32 + Cython 产物 3.0），
占比 18%，**不是 78%**。

`backup/` 的依赖点（清理时必须保留）：

| 引用处 | 依赖 |
|--------|------|
| `tests/bridge/check_diag_switch.py:37` | `backup/libwuminpy_nodiag.so` |
| `tests/bridge/bench_baseline.json` | `backup/bench_*.json`（6 个） |
| `tools/quality_gate.py:352` | `backup/diag_switch_binary_check.json` |

### P6. 根目录平铺，模块层级不可见（✅ 阶段 1 已解决）

23 个模块 + `legacy` `backup` `examples` `tests` `scripts` `tools` `config`
`docs` `build` `debug` 全部平铺。打开根目录看不出「哪些是契约、哪些是运行时、
哪些是 feature」。

**处理**：16 个模块已按层移入 `modules/{api,base,runtime,bridge,feature}/`，
根目录模块目录从 23 个降到 5 个（`app` `modules` `plugins` `python`
`standalone-template`）。见阶段 1。

### P7. 小模块与残渣

- `app/src/main/java/com/wumin/wuminpy/plugin/` — **空目录**
- `auto-inspector` 单文件 1069 行 — 单类过大，内部无分层
- `core-api`(83) / `plugin-api`(75) / `ai-api`(127) — 契约模块极小，
  是否合并需权衡（见 §5 决策）

---

## 3. 目标结构

### 3.1 分层原则

```
L0 契约层   纯接口/数据类，零实现，被所有层依赖
L1 基础层   共享工具与运行时底座
L2 能力层   可独立复用的子系统（Python 运行时、插件运行时、自动化、桥接）
L3 Feature 面向功能的模块，只依赖 L0-L2
L4 应用层   装配、导航、Activity
```

**判定规则**：一个模块只能依赖它上层的模块（L3 可依赖 L0/L1/L2，不可依赖其他 L3）。

### 3.2 实际模块树（阶段 1 后）

```
wuminpy/
├── modules/
│   ├── api/                    ← L0 契约层
│   │   ├── core-api/           （原 host-core，阶段 3 已改名）
│   │   ├── ai-api/             （原 ai-contract，阶段 3 已改名）
│   │   └── plugin-api/         （原 plugin-contract，阶段 3 已改名）
│   ├── base/                   ← L1 基础层
│   │   └── runtime-shared/     原 runtime-shared
│   ├── runtime/                ← L2 能力层
│   │   ├── plugin-runtime/     原 plugin-runtime（已移入）
│   │   ├── auto/               原 auto（已移入）
│   │   └── auto-inspector/     原 auto-inspector（已移入）
│   │   （python-runtime / python-service 待阶段 5）
│   ├── bridge/                 ← L2 桥接与 SDK
│   │   ├── java-bridge/        原 python-bridge
│   │   ├── python-sdk/         原 python/assets/python（独立分发）
│   │   └── plugin-sdk/         原 plugin-sdk
│   ├── feature/                ← L3
│   │   ├── ai-chat/            原 :ai 的 UI 部分
│   │   ├── ai-agent/           原 app/agent（MCP + 工具执行）
│   │   ├── editor/             原 codeeditor
│   │   ├── terminal/           原 merminal
│   │   ├── apkbuilder/         原 app/apkbuilder + apk-builder-core 合并
│   │   ├── trigger/            原 app/trigger
│   │   ├── components/         原 app/components
│   │   ├── git/                原 git
│   │   └── debugger/           原 debug
│   └── plugins/                原 plugins/*（不变）
├── app/                        ← L4（瘦身后只剩导航 + 装配）
├── standalone-template/
├── docs/  tools/  config/  tests/  scripts/
└── （backup/ legacy/ 移出版本控制）
```

模块数：23 → 约 24 个（数量变化不大，但层级清晰、职责单一）。

---

## 4. 硬约束（违反即线上故障）

### C1. Java 包名 `com.wumin.*` 绝对不能改

Python 脚本按**全限定名**取类：

```python
JavaClass("com.wumin.python.DexLoader")          # wumin/loader.py
JavaClass("com.wumin.python.PythonSubclassFactory")  # cython/proxy.py
JavaClass("com.wumin.core.PermissionUtils")      # wumin/android.py
```

改包名 = 所有用户脚本失效，且 `ImportError` 是**运行时**才暴露。

> **Gradle 模块可以移动/改名，Java 包名不动。** 两者是正交的。

### C2. `project(":xxx")` 引用只在**改模块名**时才需要动

用 `settings.gradle.kts` 的 `projectDir` 重定向可以在**不改模块路径**的前提下
移动磁盘目录：

```kotlin
include(":runtime-shared")
project(":runtime-shared").projectDir = file("modules/base/runtime-shared")
```

这样 `api(project(":runtime-shared"))` 一个字都不用改。
**磁盘整理与模块改名必须分成两批做**，否则无法区分「哪次改动引入了编译失败」。

### C3. 资产移动要同步三处

`python` 模块的 assets 由 Gradle 的 `generateTask` 从多处拼装
（`python/build.gradle.kts` 的 `androidComponents.onVariants`），
且 `MergeSourceSetFolders` 有 `delete(...)` 清理列表。
移动 assets 目录要同步：
1. `sourceSets` 的 `assets.excludes`
2. `generateTask` 的 `from(...)`
3. `tasks.withType<MergeSourceSetFolders>` 里的 `delete(...)` 路径

### C4. 依赖目录深度的相对路径（已全量排查）

移动模块目录会改变相对深度，下列路径会断（**这是阶段 1 的主要雷区**）：

| 文件 | 行 | 内容 | 受影响条件 |
|------|----|------|-----------|
| `python/build.gradle.kts` | 14 | `val ANDROID_DIR = file("../..")` | 只在移动 `python` 时断（阶段 5） |
| `python/build.gradle.kts` | 84 | `file("../../android-env.sh")` | 同上 |

其余模块用的是 `rootProject.file(...)`（`app:36/52/62`、
`apk-builder-core:37`），跟随 `rootProject` 自动解析，**移动目录不受影响**。

结论：**阶段 1 移动除 `python` 外的模块是安全的**；`python` 的两处路径
留到阶段 5 一起改（届时改成 `rootProject.file("...")` 或
`project.rootDir` 形式，彻底摆脱深度依赖）。

---

## 5. 关键决策（需要确认）

| 编号 | 决策点 | 建议 | 理由 |
|------|--------|------|------|
| D1 | 磁盘是否分组到 `modules/<层>/` | **是** | 根目录从 10+ 项降到 `modules/`+`app/`+`docs/`+`tools/` 等，层级一眼可见；用 `projectDir` 重定向，零引用改动 |
| D2 | 契约模块是否统一改名为 `-api` | **是**，但要单独一批 | `core-api` 名不副实（83 行接口）；`-api` 比 `host-`/`-contract` 更一致。改名需同步 `project(":core-api")` 引用（6 处） |
| D3 | 三个极小契约模块是否合并成一个 | **否** | 它们的依赖方完全不同（`ai-api` 只被 ai 域用），合并会让不相关模块互相牵连 |
| D4 | `python` 是否拆成 `python-runtime` + `python-service` | **是，但放最后** | 收益最大（当前 7 合 1）、风险也最大（assets 拼装 + 三处同步） |
| D5 | `app/apkbuilder` 与 `apk-builder-core` 是否合并 | **否**，保持「UI vs 核心」分离 | 现在分工是清晰的：app 侧是 Activity/Task/Installer，core 是无 Android UI 依赖的纯逻辑，可被 `standalone-template` 复用 |
| D6 | `auto-inspector` 是否合并进 `auto` | **是** | 单文件 1069 行、只被 app 与 auto 使用，独立成模块的收益低于维护成本 |
| D7 | `backup/` `legacy/` 是否删除 | **移出版本控制，不删磁盘** | `git rm -r --cached` + `.gitignore`；文件留在本地供查阅，仓库瘦身 ~25MB |

---

## 6. 分阶段迁移计划

每个阶段独立可交付、可编译、可真机验证、可单独回滚。
**阶段之间不合并提交**。

### 阶段 0：零风险清理（✅ 已完成）

> 实际执行与初版计划的差异：**没有整体移除 `backup/`**。排查发现它被
> `check_diag_switch.py`、`bench_baseline.json`、`quality_gate.py` 三处依赖，
> 整体移除会打断门禁。改为只移除真正无引用的部分。

| 步骤 | 实际操作 | 结果 |
|------|----------|------|
| 0.1 `legacy/` 移出版本控制 | `git rm -r --cached legacy` | 15 文件 / 2.32 MB 不再入库（磁盘文件保留，供查阅） |
| 0.2 删除空目录 | 删 `app/.../wuminpy/plugin/` | 空目录，无引用 |
| 0.3 本地 so 备份清理 | 删 `jniLibs/arm64-v8a/*.bak_*` | 23 个 / 16 MB，仅为本地磁盘（git 本就未跟踪） |
| 0.4 `.gitignore` 补规则 | 加 `legacy/`、`*.so.bak_*` | 防止再次误入库 |
| 0.5 保留 `backup/` | 不动 | 被 3 处门禁依赖（见 P5 表） |

**验证**：`git status` 仅 15 个 `D` + 1 个 `M`；`./gradlew :app:assembleDebug` 通过；
`git ls-files legacy` 为 0。

**实际收益**：仓库跟踪 30.03 MB → **27.71 MB**（-2.32 MB，-7.7%）。
初版估的「-25MB / -78%」来自误用 `du` 目录大小，已作废。

**未做但可考虑（需先改构建流程）**：把 `python/src/main/c/wumin/*.c`（3 MB
Cython 生成物）移出版本控制。前提是让 `build_native_so.ps1` 在 `.c` 缺失时
自动调 `cythonize_bridge.py`，否则新克隆的仓库直接编译会缺文件。

### 阶段 1：磁盘分组，不改模块名（✅ 已完成）

核心手法：**模块路径保持扁平（`:core-api`），只用 `projectDir` 重定向改磁盘位置**。
这样 14 处 `project(":xxx")` 引用一个字都不用动（C2）。

`settings.gradle.kts` 里抽了个辅助函数，让 16 个模块的声明保持一致：

```kotlin
fun relocated(name: String, dir: String) {
    include(":$name")
    project(":$name").projectDir = file(dir)
}
relocated("core-api", "modules/api/core-api")
```

实际移动的 16 个模块：

| 目录 | 模块 |
|------|------|
| `modules/api/` | core-api, ai-api, plugin-api |
| `modules/base/` | runtime-shared, host-config |
| `modules/runtime/` | plugin-runtime, auto, auto-inspector |
| `modules/bridge/` | python-bridge, plugin-sdk |
| `modules/feature/` | ai, codeeditor, merminal, apk-builder-core, git, debug |

**留在根目录的 4 个模块及原因**：

| 模块 | 原因 |
|------|------|
| `app` | Gradle 惯例；且根 `build.gradle.kts` 有 `layout.projectDirectory.dir("app/src/main/assets")` 等硬编码路径 |
| `python` | `build.gradle.kts` 第 14、84 行用 `"../.."` 依赖目录深度，移动会改变 `inSourceTree` 判定 —— 留到阶段 5（C4） |
| `standalone-template` | 独立打包模板，产物单独出 |
| `plugins/*` | 本身已是子目录结构，模块路径是 `:plugins:xxx` 两级 |

根目录效果：模块目录 **23 → 5**（`app` `modules` `plugins` `python`
`standalone-template`）。

**验证**：`:app:assembleDebug` 通过；`checkTemplateRuntimeBoundary` 通过
（standalone-template 依赖的 plugin-api 已移动，说明重定向生效）；
真机回归 7 项 PASS、无崩溃、性能不变（1.8us / 1.2us / 4.7us / 79us）。

**回滚**：单提交 `git revert` 即可（移动均为 rename，Git 可完整还原）。

### 阶段 2：拆 `app` 的独立能力包（部分完成）

> ⚠️ **原计划的假设是错的**。计划写「只动 Gradle 模块归属，包名类名一律不动」，
> 实际排查后四个包**没有一个能纯移动** —— 每个都有 app 内部**代码级耦合**，
> 直接拆会形成 `app ↔ feature` 循环。耦合分三类，且多数**编译时才暴露**。

#### 三类耦合（按发现顺序）

| 类型 | 例子 | 特点 | 解法 |
|------|------|------|------|
| 显式 import | `import com.wumin.wuminpy.MainActivity` | grep 可查 | 改类名字符串 `setClassName(this, "com.wumin.wuminpy.MainActivity")` |
| **全限定名调用** | `com.wumin.merminal.TerminalTcpBridge.INSTANCE.startServer(...)`<br>`com.wumin.wuminpy.events.EventNotifier.notify(...)` | **不在 import 列表里，grep import 扫不到，编译才报** | 上移该依赖类，或补模块依赖 |
| 传递依赖缺失 | `ScriptRuntime`(:core-api)、`AIAgentRuntime`(:ai-api) | `:python` 用 implementation 引入不传递 | 显式声明契约层依赖 |

`EventNotifier`(36 行) 和 `TerminalTcpBridge` 都属于第二类 —— 这是本阶段
最耗时的地方，每编译一次才现形一个。

#### 已完成

**前置：4 个跨包公共类上移**（全部**保持原包名** → import/Manifest/用户授权零影响）

| 类 | 行数 | 去向 | 关键约束 |
|----|-----:|------|---------|
| `ComponentManager` + `ArchiveGuard` | 594+26 | `:runtime-shared` | 逻辑上移，UI(`ComponentsActivity`) 留 app |
| `NotificationWatcher` | 62 | `:auto` | **类名绝不能改**：用户通知授权记录「包名/完整类名」 |
| `EventNotifier` | 36 | `:auto` | 与上者同包，避免包分裂两模块 |

**拆出 `:trigger`**（9 文件 1528 行）
- `MainActivity.class` ×2 → `setClassName` 字符串
- 组件声明（2 Activity / 2 Service / 2 Receiver）留 app 的 Manifest
  （包名未变，`android:name` 无需改）

**拆出 `:agent`**（12 文件 4880 行）
- 留 app 的只有 `McpKeepAliveService`（99 行）：前台 Service、用
  `R.mipmap.ic_launcher` 与 `MainActivity.class`，属 app 级职责
- 依赖方向 `app → :agent` 正确

#### 未完成（决定不做）

| 包 | 行数 | 不做的理由 |
|----|-----:|-----------|
| `apkbuilder/` | 1606 | `BuildApkActivity` 用 18 个 R（含 `activity_build_apk.xml` layout）+ `BuildReport`/`PermissionTexts` 引用该 Activity。拆它要移 layout 并排查其他布局的 id 引用，成本高于收益 |
| `components/` | 193 | 只剩 `ComponentsActivity` 一个 UI 文件，单独成模块不值 |
| `ui/` | 3624 | 与 app 生命周期强耦合（原计划即不拆） |
| `drawer/` | 623 | 导航 UI，留 app |

#### 已知技术债

`:agent → :merminal` 是 **feature 之间的横向依赖**（AgentServer 要启停
8083 端口的终端桥），与「L3 不依赖 L3」原则相悖。已写在
`modules/feature/agent/build.gradle.kts` 注释里。
解耦方向：把 `TerminalTcpBridge` 收进 `:runtime-shared`，或经已有的
`ServiceRegistry` 定位。

#### 效果

```
app: 19062 → 11505 行（-40%）
新增模块：:trigger 1528 行、:agent 4781 行
```

验证（真机全通过）：MCP 8099 正常、`app_status` 返回真实设备信息、
`python_session` 启动、`TriggerFacade` 全限定名可解析并实际调用、
`NotificationWatcher`/`ComponentManager` 可解析、基础回归 7 项 PASS、无崩溃。

### 阶段 3：契约模块改名 `-api`（✅ 已完成）

原三个契约模块命名分属三套风格，统一为 `-api` 后缀：

| 原名 | 新名 | Java 包（**未变**） | namespace（未变） |
|------|------|--------------------|------------------|
| `host-core` | `core-api` | `com.wumin.core` | `com.wumin.host.core` |
| `ai-contract` | `ai-api` | `com.wumin.ai.api` / `com.wumin.core.ai` | `com.wumin.ai.contract` |
| `plugin-contract` | `plugin-api` | `com.wumin.core.plugin` | `com.wumin.plugin.contract` |

实际执行：

| 步骤 | 操作 | 处数 |
|------|------|-----:|
| 3.1 目录改名 | `git mv host-core core-api` 等 | 3 个目录 |
| 3.2 settings | `include(":core-api")` / `:ai-api` / `:plugin-api` | 3 |
| 3.3 依赖声明 | `project(":...")` 全局替换 | 14 |
| 3.4 **门禁字符串** | 根 `build.gradle.kts` 的 `forbidden` 列表里的 `"project :core-api"` / `"project :ai-api"` | 2 |
| 3.5 文档 | 10 个 `docs/*.md` 里的模块名 | 10 |

**关键点：3.4 是最容易漏的**。`CheckTemplateRuntimeBoundaryTask` 用字符串
匹配 `project :host-core` 这类字面量，不是 Gradle 的 project 引用；
模块改名后若不同步，门禁会静默失效（永远找不到旧名 → 永远通过）。
已跑 `./gradlew checkTemplateRuntimeBoundary` 验证仍生效。

**验证**：`:app:assembleDebug` 通过；`checkTemplateRuntimeBoundary` 通过；
真机回归 7 项 PASS、无崩溃、性能不变（1.7us / 1.2us / 4.8us / 85us）。

**遗留（有意为之）**：`namespace` 保持原值未改。三个模块都无 `res/`、
零 `R` 类引用，改 namespace 本身安全，但它与模块名的一致性属于
「锦上添花」，放到后续批量处理更稳妥。当前表现是
`core-api` 模块的 namespace 叫 `com.wumin.host.core`，读代码时以
**Java 包名**为准，namespace 只在需要 R 类时才有意义。

### 阶段 4：AI 域整合（✅ 已完成，方案与原计划不同）

> **原计划**想把 `AIAgentBridge` 从 `:ai` 移到 `:feature-agent`。实测发现
> `:python` 的 `PythonAIAgentService` 依赖它，移走会形成
> `agent → python-service → agent` 的环。改成**拆 `:ai` 自身**，效果更好且无环风险。

#### 实际做法

`:ai` 6947 行里 UI 占 4701 行。把 4 个零 UI 引用的运行期类拆到
`modules/runtime/ai-core`（1497 行）：

| 类 | 行数 | 说明 |
|----|-----:|------|
| `AIAgentBridge` | 685 | 任务队列桥，`:python` 唯一真正需要的 |
| `AIMemoryStore` | 526 | 长期记忆 |
| `VectorStore` | 276 | 向量库 |
| `AIAgentTaskPusher` | 10 | 契约实现 |

**包名保持 `com.wumin.ai`**（Python 按全限定名引用），因此 `:ai` 与
`:ai-core` 同包——包分裂在 Android 上合法（不用 JPMS）。

#### 依赖变化

```
改前：:python → :ai（含 4701 行 UI）
改后：:python → :ai-core（1497 行纯逻辑）
      :ai(UI)  → api(:ai-core)
```

用 `api` 而非 `implementation`：`AppServiceInstaller` 等下游要直接构造
`AIAgentTaskPusher`，这些类必须对下游可见。

**验证**：`:python` 的 `debugCompileClasspath` 里已无 `project :ai`，
只剩 `project :ai-core`。

#### 有意留在 `:ai` 的（各有理由）

| 类 | 行数 | 理由 |
|----|-----:|------|
| `AITerminalBridge` | 189 | 依赖 `:merminal`，且只被 Python **字符串**引用——运行期由 app 的 classpath 保证。拆它会令 `:ai-core` 反向依赖 feature 层 |
| `WebSearchBridge` | 385 | 同上（网络 + 仅字符串引用） |
| `ChatHistoryManager` + `ChatMessage` | 147+61 | `ChatMessage` 带 `android.view.View` 字段，承载 UI 状态，不是纯数据类 |
| `AINavigationImpl` | 28 | 要 `startActivity` 打开配置页 |
| 其余 6 个 UI 类 | 4600+ | 本来就是 UI |

真机验证：4 个迁移类 + 3 个保留类全部可解析、`AIAgentBridge.notifyTaskAvailable`
存在、MCP 8099 正常、基础回归 7 项 PASS、无崩溃。

### 阶段 5：拆 `python` 模块（❌ 决定不做）

> 原计划的四个子步骤里，**5.1 的前提被证伪**，5.2/5.3/5.4 的投入产出比不划算。
> 只保留了零风险的测试夹具清理。

#### 5.1「示例代码移出主包」是错的

`assets/example`（120 文件 516K）不是冗余，被四处真实依赖：

| 引用处 | 用途 |
|--------|------|
| `tools/check_packaging_policy.py` | 打包策略检查 |
| `tools/wuminpy_py_sync.py` | 同步到设备 `files/usr/example` |
| `tools/wuminpy_script_inventory.py` | 脚本清单 |
| `tools/wuminpy_test_runner.py` + `tests/run_all.py` | 真机测试推送用例 |

它是**产品内容**（用户学习用的示例），移出会同时破坏工具链与测试。

#### 5.3「服务层拆 :python-service」收益低于风险

- `:python` 的 Java **本就全是服务层**（`ScriptManager` 600、
  `PythonPluginBridge` 359、`PythonScriptService` 340…），
  运行时部分在 C++ / assets / so 里
- 拆开后 app 仍要**间接依赖** `:python` 的 assets/so 打包任务 ——
  Gradle 任务依赖是传递的，构建耗时不减
- assets（Python 标准库 11MB）与示例**都必须进包**，无法移出
- `ScriptManager` 是整个脚本体系核心，被 app/trigger/agent 三处使用，
  还牵着 Android Service 声明与 5 个进程池槽位，拆它有实打实的运行期风险

#### 实际只做了一件事

`ComplexTest` / `BridgeTest` 是桥接测试夹具（嵌套对象、静态字段），
放在 main 源集但 Java/Python/tests 三处**均无引用**，属死代码。
已移到 `python/src/test/java`，不再打进 APK。main 源集 Java 16 → 14 文件。

#### 遗留：若要拆，前置条件是先改 C4

`python/build.gradle.kts` 第 14、84 行用 `"../.."` 依赖目录深度，
移动模块会静默改变 `inSourceTree` 判定。真要拆必须先改成 `rootProject` 形式。

------|------|------|
| 5.1 示例移出 | `assets/example` → 独立 `:python-examples` 模块（不打包进 APK）或 `docs/examples` | 低 |
| 5.2 SDK 独立 | `assets/python/wumin` → `:python-sdk` 模块，以 assets 形式打包 | 中（Gradle asset 拼装三处同步，见 C3） |
| 5.3 服务层分离 | `python/src/main/java` 的 `ScriptManager` 等 → `:python-service` | 中高（`ScriptRuntime` 实现关系、Service 声明在 app Manifest） |
| 5.4 运行时收口 | 剩 C++/Cython/标准库 assets → `:python-runtime` | 高 |

**这一步收益最大但风险最高，建议单独立项，每个子步骤单独提交 + 回归。**

---

## 7. 明确不做（及理由）

| 不做 | 理由 |
|------|------|
| 改 Java 包名 `com.wumin.*` | Python 按全限定名取类，改了就运行期才炸（C1） |
| 把 `ui/` 从 app 拆出 | 3624 行 Activity/导航与 app 生命周期强耦合，拆分收益低于风险 |
| 合并三个契约模块 | 依赖方完全不同，合并会造成无谓牵制（D3） |
| 合并 `apkbuilder` 与 `apk-builder-core` | 现有「UI vs 纯逻辑」分工清晰，core 还要被 standalone-template 复用（D5） |
| 一次性重排全部模块 | 无法定位编译失败来源，回滚粒度太粗 |
| 拆 `:python` 的 assets / 服务层 | assets 必须进包；示例被 4 处工具链依赖；`ScriptManager` 是脚本体系核心，收益可忽略而风险不为零 |
| 拆 `:codeeditor` | 6135 行全是 UI 与网络协议，无纯逻辑可拆 |
| 改 `:runtime-shared` 的 namespace 为 `com.wumin.terminal` | 它没有 res/ 与 R 类引用，改 namespace 无实际收益 |

---

## 8. 执行结果与收尾

### 计划内阶段

| 阶段 | 状态 | 结果 |
|------|------|------|
| 阶段 0 零风险清理 | ✅ | 仓库 -2.32MB；本地磁盘 -16MB |
| 阶段 3 契约改名 | ✅ | `host-core`/`ai-contract`/`plugin-contract` → `-api` 族 |
| 阶段 1 磁盘分组 | ✅ | 根目录模块 23 → 5；`project(":xxx")` 引用零改动 |
| 阶段 2 拆 app 能力包 | ✅ 部分 | app 19062 → **11610 行（-39%）**；trigger(1528) + agent(4781) 拆出；apkbuilder/components 决定不拆（要移 18 个 R 资源，成本高于收益） |
| 阶段 4 AI 域整合 | ✅ | 改为拆 `:ai` 自身：`:python` 脱离 4701 行 UI 模块（原计划移 `AIAgentBridge` 会成环） |
| 阶段 5 拆 python | ❌ 不做 | 5.1 前提被证伪（示例被四处工具链依赖）；服务层拆分收益低于风险 |

### 计划外的追加工作

阶段完成后又做了三件不在原计划里、但直接改善「可读性 / 抽象 / 可维护性」的事：

**1. `AgentTools` 3064 → 798 行（-74%）**

全项目最大单类，按边界拆成 14 个类。关键在于**先分析状态耦合再动手**：

| 类 | 行数 | 边界性质 |
|----|-----:|---------|
| `AgentShellRuntime` | 494 | 作业/终端状态机（`Job`/`TermSession`/`EXEC`/`JOBS`/`TERMS` 整体搬，字段与方法生命周期必须一致） |
| `AgentVisionRuntime` | 697 | 截屏/OCR/CV worker 进程 |
| `AgentUiTree` | 563 | 无障碍节点树读取/裁剪/查找 |
| `McpProtocol` | 229 | JSON-RPC 协议（不认识任何具体工具名） |
| `AgentCustomTools` | 201 | 磁盘上的动态工具 |
| 7 个工具族 | 129-185 | Io/Files/Logs/Trigger/Record/System/Component |

搬移中反复踩到的三类坑（都已在提交记录里）：
- **方法重载**：`runProcess`/`jobStart` 各有 2 个版本，脚本只抓到无参版，编译报「无法将方法应用到给定类型」
- **全限定名调用**：`com.wumin.merminal.TerminalTcpBridge.INSTANCE` 不在 import 列表里，grep import 扫不到
- **`Base64` 有两个**：`java.util.Base64` 有 `getEncoder()`，`android.util.Base64` 没有

**2. 补 91 个单元测试**

之前所有验证都靠 adb 推脚本跑真机，没有编译期回归保护。

| 模块 | 测试数 | 覆盖目标 |
|------|-------:|---------|
| `:agent` | 28 | `shellQuote` 转义、`cleanBanner`、MCP 信封与 `toContent`、工具注册、`PathPolicy` |
| `:merminal` | 26 | `WcWidth` 字符宽度（CJK/emoji/代理对）、`KeyHandler` 按键序列（方向键两种模式、字母键返回 null 的语义） |
| `:trigger` | 9 | `computeNext` 的 interval/daily/event 语义 |
| `:ai-core` | 8 | `truncate` 摘要截断、`formatTimestamp` 降级 |

测试基础设施的坑：Android 单元测试里的 `org.json` 是 `android.jar` 的 stub，
调用即抛异常，需 `testImplementation("org.json:json:20240303")`。

测试顺带修掉一个真实隐患：`TriggerScheduler.computeNext` 的 daily 分支用
`Calendar.getInstance()`（墙钟）而非传入的 `now`，参数实际失效；所有调用方
碰巧都传 `System.currentTimeMillis()` 所以没暴露。已改为 `setTimeInMillis(now)`。

**3. 消除最后一笔横向依赖**

`:agent → :merminal` 已清除。做法是依赖倒置而非把 merminal 拖进基础层：

```
耦合面只有两处（字段类型 + 一个 write 调用）
  → :runtime-shared 定义 TerminalByteSink 接口
  → TerminalTcpBridge 移入 :runtime-shared（包名 com.wumin.terminal）
  → :merminal 的 TerminalSession implements 该接口
  → :agent 去掉 implementation(project(":merminal"))
```

验证结果：`:agent` 的 `debugCompileClasspath` 里已无 `project :merminal`；
`:runtime-shared` 零项目依赖。

### 最终指标

| 指标 | 重构前 | 重构后 |
|------|-------:|-------:|
| C++ 最大单文件 | 2502 行 | **871 行** |
| `AgentTools` | 3064 行 | **798 行** |
| `app` 模块 | 19062 行 | **11610 行** |
| 根目录模块目录 | 23 个平铺 | **5 个**（modules 分 5 层） |
| 单元测试 | 61 个 | **91 个** |
| 仓库跟踪体积 | 30.03 MB | 27.73 MB |

### 仍未做（有意为之）

| 事项 | 理由 |
|------|------|
| 拆 `:python`（7 合 1） | assets 必须进包；示例被 4 处工具链依赖；`ScriptManager` 是脚本体系核心，拆分风险不为零而收益可忽略 |
| 拆 `:codeeditor` | 6135 行全是 UI 与网络协议，无纯逻辑可测/可拆 |
| 改 `com.wumin.*` 包名 | Python 按全限定名取类，改包名是运行期才炸的静默故障（C1） |
| 合并三个契约模块 | 依赖方完全不同，合并会造成无谓牵制 |
| 偿还 `:agent → :trigger` | 真实业务耦合（工具要管理触发器），已加注释 |

---

## 9. 每阶段的通用验证清单

```
□ ./gradlew :app:assembleDebug 通过
□ adb install -r 成功
□ 真机回归：桥接基础 / 数组 / 子类化 / 性能 / GC / 错误处理 / wumin.android
□ MCP 端口 8099 可连（AgentServer 未受影响）
□ adb logcat -b crash 无新增 abort
□ git diff 只含预期的移动/改名，无逻辑改动
```
