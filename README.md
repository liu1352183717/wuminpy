# WuminPy

Android 上的 Python 开发与自动化平台。内嵌 CPython 3.14，能在手机上写代码、跑脚本、
做无障碍自动化，并把脚本打包成独立 APK。

- **当前版本**：2.6.4（`wuminpy/app/build.gradle.kts` 的 `versionName`）
- **包名**：`com.wumin.wuminpy`
- **最低 / 目标 SDK**：26 / 28（`targetSdk = 28` 是为保留旧存储模型，属刻意取舍）
- **ABI**：仅 `arm64-v8a`

## 目录结构

```
pydroid/
├── wuminpy/              ← 当前开发目录（唯一需要改的地方）
│   ├── modules/          ← 18 个业务模块：api / base / bridge / runtime / feature
│   ├── app/ python/ standalone-template/
│   ├── plugins/          ← 5 个内置插件样例
│   ├── config/           ← detekt 基线、边界门禁白名单
│   ├── tests/ tools/ scripts/
│   ├── docs/             ← 项目文档（入口 docs/README.md）
│   └── _archive/         ← 本地归档，不入库
├── prefix/               ← CPython prefix，编译 libwuminpy.so 需要，不入库
├── docs/agents/          ← 插件生成的工作区配置
├── android.py            ← CPython 官方 Android 构建脚本
├── android-env.sh        ← 构建环境变量
└── README.md
```

> 历史上有过 `wuminpy_src_v2.6.4/wuminpy/` 这层嵌套，已取消。现在 `wuminpy/` 就是最新版。

## 快速开始

```bash
cd wuminpy

# 编译（首次会先构建 standalone-template 并刷新 assets/template.apk）
./gradlew :app:assembleDebug

# 出 release 包（用 local.properties 里配置的 jks 签名）
./gradlew :app:assembleRelease
```

构建产物在 `wuminpy/app/build/outputs/apk/`。

### 环境要求

- `ANDROID_HOME` 或 `local.properties` 里的 `sdk.dir`
- `apksigner.jar` 自动从 SDK 的 build-tools 解析（可用 `APKSIGNER_JAR` 覆盖）
- `aapt2` 覆盖路径与机器相关，**不要写进仓库的 `gradle.properties`**；
  需要时配到 `~/.gradle/gradle.properties` 或用 `-Pandroid.aapt2FromMavenOverride=...`

## 模块划分

```
宿主层   app  codeeditor  merminal  ai  auto-inspector  git  debug
模板层   standalone-template          ← 只允许依赖下面这些（构建期校验）
运行时   python-bridge  runtime-shared  auto  plugin-{contract,sdk,runtime}
打包     apk-builder-core
```

边界由构建守住，不靠自觉：

```bash
./gradlew checkRuntimeModularization
```

## 文档

全部在 [`wuminpy/docs/`](wuminpy/docs/)，建议按这个顺序读：

1. [项目总览](wuminpy/docs/project-overview.md)
2. [模块地图](wuminpy/docs/module-map.md)
3. [架构演进（v1.0 → 2.6.4）](wuminpy/docs/架构演进.md)
4. [开发维护指南](wuminpy/docs/development-guide.md)
5. [代码审查标准与流程](wuminpy/docs/code-review-standard.md)
6. [设计模式实施计划](wuminpy/docs/design-patterns-plan.md)
7. [后续优化计划（第二轮）](wuminpy/docs/optimization-plan-phase2.md)

桥接性能的基线、测量方法和逐组件分析在
[桥接框架梳理报告](wuminpy/docs/bridge-architecture-report.md)。

生成离线文档站（单文件 HTML，无依赖）：

```bash
cd wuminpy && python tools/build_docs.py   # 输出 docs/site/index.html
```

## 注意事项

- `libwuminpy.so` 是**预编译**放在 `python/src/main/jniLibs/arm64-v8a/`，Gradle 不编 C++。
  改 `python/src/main/c/` 后必须用 NDK 手动编译替换；同时同步
  `standalone-template/jniLibs/arm64-v8a/libwuminpy.so`，
  `tools/quality_gate.py` 的 `standalone-native-lib-out-of-sync` 会逐字节校验两者。
  默认调试构建暴露 `diag_*` / `stats_*` / `set_gil_release`；发布构建用
  `tools/build_native_so.ps1 -Release` 或 CMake `-DENABLE_BRIDGE_DIAG=OFF` 去掉这些入口。
- `local.properties` 与 `*.jks` 含明文口令和签名私钥，**不入库**，请自行离线备份。
- 测量桥接性能前先关掉注入钩子（LSPosed 会让数字虚高 10~37 倍），方法见
  [桥接框架梳理报告](wuminpy/docs/bridge-architecture-report.md) §7.1。
