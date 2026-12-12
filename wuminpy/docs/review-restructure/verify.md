# 迁移后构建与测试验证报告（机器层）

- 审查对象：结构迁移系列 `16bf7f7..d1bbfb0` 的 HEAD 提交
- 执行者：build-verifier（团队 restructure-review，任务 t3）
- 执行时间：2026-12-10 21:2x–21:3x（本机时钟）
- 执行方式：只读验证。未改任何源码 / 构建脚本，未提交 git，产物只落在各模块 `build/` 下。

## 一、环境

| 项 | 值 |
| --- | --- |
| 仓库根 | `E:\Android_Project\pydroid` |
| Gradle 工程 | `E:\Android_Project\pydroid\wuminpy`（`gradlew.bat` 在 wuminpy 下） |
| HEAD | `d1bbfb0b1dcb7602eae15582961d01a1bfa326a0` |
| OS | Windows 11 10.0（amd64） |
| JDK | Java 21.0.5，Oracle JDK `21.0.5+9-LTS-239`（Gradle Daemon JVM：`D:\JDK_21`） |
| Gradle | 8.14.3（wrapper，发行包走腾讯镜像） |
| Kotlin | 2.0.21 |
| Android SDK | `D:\Android_SDK`（`local.properties` 的 `sdk.dir`） |
| 工作区状态 | `git status --short` 仅 `?? .agent-teams/`（团队运行时目录，非代码变更） |

原始日志（本次执行生成，位于已被 git 忽略的 build 目录）：

- `wuminpy/build/review/assembleDebug.log`
- `wuminpy/build/review/boundary.log`
- `wuminpy/build/review/unit-tests.log`
- `wuminpy/build/review/template-deps.log`

## 二、命令表

| # | 命令 | 耗时 | exit code | 结论 | 关键输出片段 |
| --- | --- | --- | --- | --- | --- |
| 1 | `.\gradlew.bat :app:assembleDebug --console=plain --stacktrace` | 254.6 s（Gradle 自报 4m 14s） | 0 | **PASS** | `BUILD SUCCESSFUL in 4m 14s` / `679 actionable tasks: 643 executed, 36 up-to-date`；产物 `wuminpy/app/build/outputs/apk/debug/app-debug.apk`（60,806,279 字节，2026-12-10 21:30:32） |
| 2 | `.\gradlew.bat checkTemplateRuntimeBoundary --console=plain` | 3.1 s | 1 | **FAIL** | `Execution failed for task ':checkTemplateRuntimeBoundary'. > A problem occurred starting process 'command 'gradlew.bat''`；`Caused by: java.io.IOException: Cannot run program "gradlew.bat" (in directory "E:\Android_Project\pydroid\wuminpy"): CreateProcess error=2, 系统找不到指定的文件。` |
| 2b | `cmd.exe /c ".\gradlew.bat :standalone-template:dependencies --configuration debugCompileClasspath --console=plain"`（手工复现门禁**语义**） | 34 s | 0 | **PASS** | `BUILD SUCCESSFUL`；依赖树 project 引用仅 `:auto`（(*)）、`:plugin-api`、`:plugin-runtime`、`:python-bridge`、`:runtime-shared`；forbidden 集合 7 项（`:ai`、`:ai-api`、`:auto-inspector`、`:python`、`:core`、`:core-api`、`:host-config`）**零命中**；allowed 项 `project :auto` 命中 |
| 2c | `python tools/check_packaging_policy.py`（`checkRuntimeModularization` 的另一半） | 0.1 s | 0 | **PASS** | `PACKAGING_POLICY_CHECK_OK` |
| 3 | `.\gradlew.bat :agent:testDebugUnitTest :trigger:testDebugUnitTest :ai-core:testDebugUnitTest :merminal:testDebugUnitTest :auto:testDebugUnitTest :python-bridge:testDebugUnitTest :plugin-runtime:testDebugUnitTest :codeeditor:testDebugUnitTest :apk-builder-core:testDebugUnitTest --continue --console=plain` | 22.3 s（Gradle 自报 21 s） | 0 | **PASS** | `BUILD SUCCESSFUL in 21s` / `201 actionable tasks: 55 executed, 146 up-to-date`；9 个模块 21 个测试类全部执行，0 失败 |

命令 3 的前置确认：`.\gradlew.bat tasks --all --console=plain` 中 `testDebugUnitTest` 在 27 个模块均存在，本次实跑覆盖迁移涉及的 9 个模块（含被拆出的 `:agent`、`:trigger`、`:ai-core`、`:merminal`、`:auto`）。

构建/测试过程中**没有 error 级输出**，警告仅三类：

1. `Java compiler version 21 has deprecated support for compiling with source/target version 8`（多个模块，既有配置）；
2. `agent/ai-core/auto/trigger` 的 `targetSdk` DSL 弃用；
3. `:app` 清单 `android:extractNativeLibs` 警告（app manifest 第 357 行）。

## 三、单元测试明细

数据来源：各模块 `build/test-results/testDebugUnitTest/TEST-*.xml` 的 `testsuite` 属性汇总。

| 模块 | 测试类数 | 用例数 | 失败 | 错误 | 跳过 |
| --- | --- | --- | --- | --- | --- |
| `feature/agent` | 4 | 28 | 0 | 0 | 0 |
| `feature/merminal` | 3 | 24 | 0 | 0 | 0 |
| `bridge/python-bridge` | 4 | 15 | 0 | 0 | 0 |
| `feature/apk-builder-core` | 3 | 12 | 0 | 0 | 0 |
| `feature/trigger` | 1 | 9 | 0 | 0 | 0 |
| `runtime/ai-core` | 1 | 8 | 0 | 0 | 0 |
| `runtime/auto` | 2 | 4 | 0 | 0 | 0 |
| `runtime/plugin-runtime` | 1 | 3 | 0 | 0 | 0 |
| `feature/codeeditor` | 1 | 1 | 0 | 0 | 0 |
| **合计** | **20**（+1 个 Kotlin 类，见下） | **104** | **0** | **0** | **0** |

逐类明细（用例数）：`AgentShellRuntimeTest` 7、`AgentToolRegistryTest` 9、`McpProtocolTest` 8、`PathPolicyTest` 4、`TriggerSchedulerTest` 9、`AIMemoryStoreTest` 8、`KeyHandlerTest` 12、`WcWidthTest` 11、`merminal/ExampleUnitTest` 1、`AccessibilityBridgeTest` 3、`auto/ExampleUnitTest` 1、`BatchInvokerTest` 4、`DexLoaderTest` 4、`MethodMatcherTest` 4、`BuiltinUi2ControlsTest`（`com.wumin.ui2`）3、`PluginTrustTest` 3、`codeeditor/ExampleUnitTest` 1、`ApkBuildOptionsBuilderTest` 3、`NativeLibSyncTest` 1、`ZipAlignmentTest` 8。

说明：`runtime-shared` 与 `app` 本轮无 `src/test`，因此不在上表；`merminal` 的 `ExampleUnitTest.kt` 与 Java 用例合并统计在 24 例内。

## 四、门禁失败（命令 2）的根因与影响面

**根因**：`wuminpy/build.gradle.kts` 的 `CheckTemplateRuntimeBoundaryTask`（第 45 行声明，第 66–72 行启动子进程）在 Windows 分支里直接

```
commandLine("gradlew.bat", ":standalone-template:dependencies",
    "--configuration", configName, "--console=plain")
```

`gradlew.bat` 是批处理脚本，`CreateProcess` 不能直接执行 `.bat`，必须经 `cmd /c`。第 60 行注释所写「Windows 用 gradlew.bat（Gradle 会自行经 cmd 执行批处理）」不成立，于是任务在子进程启动阶段就失败，**根本没来得及做边界校验**。证据：`--stacktrace` 中的 `Cannot run program "gradlew.bat" ... CreateProcess error=2` 来自 Gradle 进程启动器，不是断言失败。

**归属**：`git diff 16bf7f7..HEAD -- wuminpy/build.gradle.kts` 对该文件只改了两处 forbidden 条目文本（`"project :ai-contract"` → `"project :ai-api"`、`"project :host-core"` → `"project :core-api"`，阶段 3 改名同步，commit `18f9d25`），启动器代码属未改动上下文。故**该失败是既有缺陷，不是本次迁移引入**。

**影响面**：

- 在 Windows 本机，`checkTemplateRuntimeBoundary` 永远红，`checkRuntimeModularization` 也随之红，命令 2b 已证明这是**启动器缺陷而非契约被破坏**——门禁真正要守的两条（模板不含 host-only 运行时、含 `:auto`）在语义上均满足。
- CI 侧不受影响：`.github/workflows/quality.yml` 的 `gate` job 跑在 `ubuntu-latest`、`working-directory: wuminpy`，第 63 行 `./gradlew checkRuntimeModularization --console=plain` 会走代码里的 `sh gradlew` 分支，不会触发该 Windows 缺陷。
- `docs/code-review-standard.md` 第 205 行仍描述为「现有 `checkTemplateRuntimeBoundary` 用 `cmd /c gradlew.bat`」，与当前代码（已改为直接 `gradlew.bat` / `sh gradlew`）不一致，属文档漂移；同一文档 v1.1 变更记录声称「修复了 `checkRuntimeModularization` 的 Windows-only 依赖」，本次实测表明 Windows 分支仍未真正修好。
- 该门禁**不在标准 `check` 生命周期内**：根 `build.gradle.kts` 第 98 行注册任务，第 103–106 行只把它挂到聚合任务 `checkRuntimeModularization`，没有 `tasks.named("check") { dependsOn(...) }`。因此只跑 `check` / `assembleDebug` 不会触发模板边界校验（`assembleDebug` 的 679 个任务里未出现它）。这一点与「`check` 依赖门禁」的预期表述有偏差，建议在总报告中如实记录。

**建议修复方向（本轮不改代码，仅记录）**：Windows 分支改为 `commandLine("cmd", "/c", "gradlew.bat", ...)`，或直接用 `execOperations` 的 `javaexec`/由 Gradle 自身执行子构建；同时把门禁挂到 `check` 上，并更新 `docs/code-review-standard.md` 第 205 行。

## 五、结论

```
构建 : :app:assembleDebug PASS —— BUILD SUCCESSFUL in 4m 14s，679 任务，产出 app-debug.apk（60.8 MB），无 error。
门禁 : checkTemplateRuntimeBoundary FAIL（exit 1，CreateProcess error=2，Windows .bat 启动器缺陷，既有非本次引入；语义复核 2b/2c 均 PASS）。
测试 : 9 模块 104 用例 0 失败 0 跳过，BUILD SUCCESSFUL in 21s —— PASS。
```

**是否影响收尾**：不构成迁移回退理由。构建与单元测试两条主证据全绿，说明 21 个提交的结构迁移没有破坏编译与既有测试；唯一的红灯是 Windows 本机上的门禁启动器缺陷（迁移前即存在，CI 的 Linux 路径正常，契约语义经手工复核仍成立）。给总报告的建议定级：**L2 / medium**——「门禁在本机不可用」会让人误以为边界被破坏，且与标准文档自述不符，应单独立项修复；但不应据此判本次迁移 needs_revision。

补充约束确认：本报告是机器层唯一交付物，未触碰业务代码；`git status --short` 在全流程结束后仍只有 `?? .agent-teams/`，无构建产物或临时文件进入版本控制视野。
