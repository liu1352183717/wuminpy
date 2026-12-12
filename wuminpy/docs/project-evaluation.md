# 项目评价与改进建议

本文记录对 WuminPy 当前工程状态的阶段性评价，重点从产品定位、架构、Python 运行时、APK 打包、安全、可维护性和发布准备度分析项目优劣。

## 一句话评价

WuminPy 不是简单的“Android 上运行 Python”示例，而是一个正在成型的移动端 Python 平台：它同时包含 Python 运行时、脚本编辑器、终端、调试、Git、AI Agent、插件系统、自动化能力和独立 APK 打包器。

按当前状态看：

- 作为个人或小团队高阶开发工具，项目价值很高，方向清晰，功能密度大。
- 作为公开发布或上架产品，仍需要系统性治理安全边界、权限模型、targetSdk、测试覆盖和 release 构建策略。

## 核心优势

### 1. 产品定位完整

项目已经超出普通 Python runtime demo 的范围，具备以下平台能力：

- 运行普通 Python 脚本。
- 运行 `.ui.py` UI 脚本。
- 提供移动端代码编辑器。
- 提供终端和日志能力。
- 支持调试、LSP、Git 集成。
- 支持 AI Agent 和终端命令桥接。
- 支持插件系统。
- 支持 Accessibility 自动化 API。
- 支持将脚本、依赖、权限、插件打包为独立 APK。

这使项目更接近“Android 上的 Python IDE + Runtime + APK Builder + Automation Platform”。

### 2. 模块化意识较强

项目已经拆分出 `app`、`python`、`python-bridge`、`runtime-shared`、`codeeditor`、`merminal`、`ai`、`auto`、`plugin-runtime`、`apk-builder-core`、`standalone-template` 等模块。

尤其值得肯定的是，项目已经明确区分：

- 主 App 可以依赖完整功能模块。
- 独立 APK 模板只应依赖 template-safe runtime。
- AI、调试、host 配置、host-only inspector 等能力不能进入 standalone template。

这种边界意识对后续做平台化和独立 APK 打包非常关键。

### 3. Python 多进程隔离方向正确

普通脚本通过脚本服务池运行，每个脚本分配到独立进程槽位；UI 脚本通过独立 `PythonUIActivity` 承载。

这种设计相比单进程执行更稳健：

- 用户脚本崩溃不容易拖垮主进程。
- Python 解释器状态污染可以通过进程级清理兜底。
- 脚本停止、插件 RPC、事件通信有相对清晰的边界。

### 4. 独立 APK 打包器设计有潜力

打包器不是简单复制完整 runtime，而是包含：

- 静态 import 扫描。
- `# @require:` 注解解析。
- 字面量动态 import 检测。
- Python 包依赖解析。
- host-only bridge 包拒绝策略。
- 模板 APK 注入。
- Manifest 编辑。
- APK 签名。

这说明项目已经在处理 Android Python 打包真正困难的问题：体积、依赖闭包、宿主能力泄漏和独立运行能力。

### 5. 文档基础较好

`docs/` 下已经有项目总览、模块地图、Python 运行时、APK 打包、Python API 边界和开发维护指南。对于这种复杂项目，文档是长期维护的关键资产，目前已有不错基础。

## 主要短板与风险

### 1. Manifest 权限过于激进

主 App 当前声明了大量敏感、系统级或 signature 级权限，包括短信、通话、定位、安装包、无障碍、所有文件管理、查询全部应用、悬浮窗等。

这会带来明显问题：

- 上架审核风险极高。
- 用户信任成本高。
- 很多系统权限普通第三方 App 实际拿不到。
- 项目本身又支持脚本、插件、AI 命令、文件访问，权限叠加后安全风险面很大。

建议将权限改为按功能最小化声明，并让独立 APK 打包器按脚本需求注入最小权限。

### 2. 主 App targetSdk 偏旧

主 App 当前 `targetSdk` 偏旧，明显依赖旧外部存储和旧权限行为。独立模板已经面向较新的 targetSdk，这会导致主 App 与 generated APK 的 Android 行为不一致。

后续如果希望公开分发，应优先规划 targetSdk 升级，并同步迁移文件访问模型。

### 3. 安全边界需要重构

项目同时具备以下高危能力：

- 执行用户 Python 脚本。
- Python 调 Java bridge。
- AI Agent 执行 shell 命令。
- 插件 RPC。
- WebView 编辑器和 JS bridge。
- 外部存储脚本目录。
- Accessibility 自动化能力。
- 独立 APK 权限注入。

这些能力单独看都合理，但组合后必须有更明确的授权模型：

- AI 执行命令应有确认、审计和限制。
- 插件调用 host service 应有权限声明和用户授权。
- 脚本访问敏感文件、网络、自动化能力应有能力声明。
- WebView bridge 应只绑定可信本地页面，远程页面绝不能共享同一 bridge。
- APK 打包时应显示权限来源和风险说明。

### 4. 脚本生命周期偏强杀式

当前脚本停止依赖 native stop 和超时后 kill 进程兜底。这对清理有效，但可能导致：

- Python `finally` 逻辑来不及执行。
- 文件 flush、socket close、插件 deactivate 不完整。
- 用户体验偏硬。
- 排查问题时难以区分正常退出、异常退出和强制退出。

建议改为三阶段停止：

1. cooperative cancel：通知 Python 生命周期和事件循环。
2. native interrupt：中断 CPython 执行。
3. force kill：最后兜底。

### 5. 构建和发布策略还不成熟

当前存在一些工程化问题：

- `versionCode` 使用时间戳，不利于可复现构建和版本管理。
- release 未启用 R8，体积和逆向风险偏高。
- Gradle 仓库配置重复，构建配置仍有“能跑优先”的痕迹。
- 主 App 构建前自动刷新模板 APK，保证一致性很好，但可能拖慢日常开发构建。

建议区分 debug、internal、release 构建策略。

### 6. 测试覆盖需要补强

当前最需要补测试的是项目的核心风险链路：

- Python bridge 类型转换。
- 多脚本并发和进程池耗尽。
- stop / cleanup / force kill 行为。
- UI 脚本 Activity 生命周期。
- APK 打包依赖扫描。
- host-only 包拒绝。
- Manifest 权限注入。
- 插件 RPC 超时和异常。
- WebView bridge 安全约束。
- AI 命令执行权限与审计。

`checkRuntimeModularization` 是很好的开始，但还需要更多自动化测试覆盖运行时和打包器。

## 改进优先级

### P0：权限和安全治理

- 清理主 App Manifest 的超大权限列表。
- 建立功能级权限声明和授权模型。
- 为 AI 命令、插件调用、脚本敏感能力增加用户确认和审计。
- release 默认关闭 cleartext traffic 和不必要 backup。

### P1：targetSdk 与存储模型升级

- 主 App 迁移到现代 targetSdk。
- 逐步减少对 `/sdcard/pyscripts` 和 legacy external storage 的硬依赖。
- 增加 SAF 或 app-specific workspace 支持。

### P1：运行时生命周期治理

- 为 Python 脚本定义标准 lifecycle。
- 将停止流程拆成 cooperative cancel、native interrupt、force kill 三阶段。
- 进程池满、启动失败、bind 失败时，确保 `ScriptManager` 状态正确回滚。

### P1：测试和 CI

建议至少建立以下验证链路：

```powershell
.\gradlew.bat checkRuntimeModularization
.\gradlew.bat testDebugUnitTest
.\gradlew.bat :app:assembleDebug
.\gradlew.bat :standalone-template:assembleDebug
```

并为 `apk-builder-core`、`python-bridge`、`plugin-runtime` 增加专项单元测试。

### P2：构建治理和发布准备

- `versionCode` 改为显式版本或 CI 注入。
- release 开启 R8，并补充必要 keep rules。
- 清理重复 Maven 仓库配置。
- 为模板 APK 刷新增加可选跳过开关，提升日常开发效率。

### P2：模块进一步解耦

- AI、debug、auto-inspector 等高风险/重量级功能可做成可选 feature。
- 示例插件不要默认进入 release 主包。
- 主 App 与 standalone template 的公共能力继续下沉到 template-safe runtime。

## 阶段性评分

| 维度 | 评分 | 说明 |
| --- | ---: | --- |
| 创意和产品完整度 | 9/10 | Android Python 平台化能力完整，方向有辨识度。 |
| 架构潜力 | 8/10 | 模块化、模板边界、打包策略都有设计。 |
| 当前代码成熟度 | 6.5/10 | 能力多，但仍处于工程化过渡阶段。 |
| 安全性 | 4.5/10 | 权限、AI 命令、WebView、插件边界需要重点治理。 |
| 可维护性 | 6.5/10 | 文档不错，但主 App 过重，运行时和配置仍需治理。 |
| 公开发布准备度 | 4/10 | targetSdk、权限、cleartext、backup、release 策略需整改。 |
| 作为高级自用工具 | 8/10 | 功能密度高，实用性强，适合技术用户。 |

## 最终结论

WuminPy 的核心价值很强：它不是简单把 Python 塞进 Android，而是在做一个可编辑、可运行、可调试、可打包、可插件化、可 AI 驱动的移动端 Python 平台。

但它当前最大的风险也来自这种能力密度：权限、脚本执行、AI 命令、插件、WebView、外部存储和自动化能力叠加后，安全边界必须重新设计。

如果项目定位是自用或面向技术用户的高阶工具，当前方向很好，应该继续补稳定性、体验和打包能力。

如果项目希望成为公开产品或上架应用，建议先暂停继续堆功能，优先完成以下治理：

1. Manifest 权限瘦身。
2. targetSdk 升级。
3. AI、插件、脚本权限模型。
4. 打包器安全策略。
5. 自动化测试和 CI。
6. release 构建和 R8 策略。

完成这些后，项目会从“强大的个人工程”升级为“可以认真发布的平台型产品”。
