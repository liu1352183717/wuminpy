# WuminPy

在 Android 上直接写 Python。

内置 CPython 3.14 运行时、终端模拟器、代码编辑器、调试与自动化工具，以及统一的声明式 Python UI
`wumin.ui`。写几行 Python 就能在手机上跑出界面，也能把脚本打包成独立 APK。

<p align="left">
  <a href="https://github.com/liu1352183717/wuminpy/releases/latest"><img src="https://img.shields.io/github/v/release/liu1352183717/wuminpy?style=flat-square&label=release" alt="Release"></a>
  <a href="https://github.com/liu1352183717/wuminpy/releases"><img src="https://img.shields.io/github/downloads/liu1352183717/wuminpy/total?style=flat-square&label=downloads" alt="Downloads"></a>
  <a href="https://github.com/liu1352183717/wuminpy/stargazers"><img src="https://img.shields.io/github/stars/liu1352183717/wuminpy?style=flat-square&label=stars" alt="Stars"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/liu1352183717/wuminpy?style=flat-square" alt="License"></a>
  <img src="https://img.shields.io/badge/Android-8.0%2B-3DDC84?style=flat-square&logo=android&logoColor=white" alt="Android 8.0+">
  <img src="https://img.shields.io/badge/CPython-3.14-3776AB?style=flat-square&logo=python&logoColor=white" alt="CPython 3.14">
</p>

- 源码版本 [3.1.0](wuminpy/app/build.gradle.kts)　·　包名 `com.wumin.wuminpy`
- **系统要求**：Android 8.0（API 26）及以上，**仅 arm64-v8a**
- **许可证**：[MIT](LICENSE)

[English](README.en.md) | **简体中文** · [在线文档](https://liu1352183717.github.io/wuminpy/) · [使用手册](wuminpy/docs/使用手册.md) · [开发文档](wuminpy/docs/README.md)

<p align="center">
  <img src="wuminpy/docs/screenshots/demo-controls.gif" width="72%" alt="用 Python 在 Android 上写界面">
</p>

## 下载

| 平台 | 地址 |
| --- | --- |
| Gitee（国内） | <https://gitee.com/liu1352183717/wuminpy/releases/latest> |
| GitHub | <https://github.com/liu1352183717/wuminpy/releases/latest> |

每个 Release 挂 `app-release.apk`（装上就能用，不需要额外步骤）。

CPython 运行时包 `prefix-python3.14-arm64-v8a.zip` **只在换运行时的那一版提供**（目前挂在 `v2.6.4`），
从源码构建时由 `wuminpy/tools/fetch_prefix.py` 按 `wuminpy/tools/prefix.lock` 自动取，不用手动找版本。

## 30 秒上手

1. 下载并安装 `app-release.apk`（[GitHub](https://github.com/liu1352183717/wuminpy/releases/latest) / [Gitee](https://gitee.com/liu1352183717/wuminpy/releases/latest)）。
2. 打开 App 的「例子」，运行示例脚本或 `.ui.py` 页面。
3. 需要操作其他 App 时，在系统设置中开启 WuminPy 无障碍服务。

完整步骤见 [使用手册](wuminpy/docs/使用手册.md)。

## 能做什么

- **直接跑 Python**：交互式解释器、脚本文件、标准库齐全，可 pip 装纯 Python 包。
- **写界面**：统一的 `wumin.ui` 提供主题令牌、Material 控件、Lazy 布局、导航、转场、XML include/merge、批次合并与页面状态恢复。
- **系统悬浮窗**：`from wumin import floaty`，普通脚本与界面页共用一套入口；支持拖动/吸边、显示/隐藏、多窗口，脚本结束时自动回收。
- **终端与编辑器**：内置 merminal（真 PTY，带 coreutils）、代码编辑器、LSP 补全与 DAP 断点调试；支持 Shizuku 终端命令代理。
- **自动化与 MCP**：通过无障碍服务做点击、滑动、找控件和悬浮节点检查；内置 MCP 工具供 AI/自动化客户端调用，支持 Agent 工具和悬浮/虚拟屏 UI 调试。
- **调试与资源观测**：编辑器、MCP 可共享调试会话与断点；`runtime_get_resources` 可查看任务运行中及结束清理后的资源计数。
- **离线学习文档**：App 内直接查看从第一行 Python 到 `wumin.ui` 的学习路线（Python 基础 8 章、Wumin UI 10 章）、产品介绍、真机截图与桥接框架 API 文档；完全离线，跟随当前主色、背景和日夜模式。
- **扩展包**：内置组件页可安装 Pillow、NumPy、OpenCV、ONNX Runtime 等预编译 Python 包，显示下载进度并支持暂停/继续和断点续传。
- **界面体验**：玻璃 HUD 悬浮球、启动画面与 Android 12+ SplashScreen 衔接。
- **打包成 APK**：把脚本和运行时一起打成独立的 APK 发给别人。
- **插件**：宿主支持插件扩展（`wuminpy/plugins/` 有样例）。

## 为什么是 WuminPy

| 你想要的 | WuminPy 的组合 |
| --- | --- |
| 在手机上写完整 Python 应用 | CPython 3.14、编辑器、终端、LSP 补全与 DAP 调试 |
| 不写 Android 也能做原生界面 | 声明式 `wumin.ui`：主题、控件、Lazy 列表、导航与转场 |
| 让 Python 操作手机 | 无障碍自动化、悬浮节点检查、事件与 MCP 工具 |
| 离线学习与查阅 | 内置 Python / UI 学习指南、产品介绍与桥接 API 文档 |
| 分享给别人 | 把脚本和运行时打包成独立 APK |

适合 Python 学习者、自动化脚本作者，以及想把脚本做成手机应用的开发者。

## 截图

<p align="center">
  <img src="wuminpy/docs/screenshots/01-home.png" width="24%" alt="首页">
  <img src="wuminpy/docs/screenshots/07-terminal.png" width="24%" alt="终端">
  <img src="wuminpy/docs/screenshots/04-editor.png" width="24%" alt="代码编辑器">
  <img src="wuminpy/docs/screenshots/08-theme.png" width="24%" alt="配色方案">
</p>

<p align="center">
  <img src="wuminpy/docs/screenshots/demo-controls.gif" width="32%" alt="Python 写界面">
  <img src="wuminpy/docs/screenshots/03-night-home.png" width="32%" alt="夜间模式">
  <img src="wuminpy/docs/screenshots/05-dashboard.png" width="32%" alt="Python 读取设备信息">
</p>

截图都在真机上截的（PKR110 / Android 16），源文件在 `wuminpy/docs/screenshots/`。
更多可运行的例子在 App 内「例子」页，源码在 `wuminpy/python/src/main/assets/example/`。

## Python 调用 Java 的性能

在 Redmi Note 7 Pro（Android 10 / arm64-v8a）上用 Benchmark 包实测的常见调用耗时：

| 场景 | 单次耗时 |
| --- | --- |
| 静态方法，无参数 | 约 1.3 µs |
| 静态方法，2 个 int | 约 1.2 µs |
| 实例方法，无参数 | 约 1.6 µs |
| 创建 Java 对象 | 约 3.8 µs |
| 返回 Java 对象 | 约 3.3 µs |
| 批量 8 次调用（`wumin.batch`） | 约 10.5 µs（约 1.3 µs/次） |

以上为 Benchmark 包（非 debuggable）测量值；Debug 包会受 ART CheckJNI 影响偏慢，不同设备和系统版本会有差异。

## 从源码构建

### 1. 环境

- **JDK 17+**（AGP 8.11 要求；Gradle 8.14.3 由 wrapper 自动下载）
- **Android SDK**：通过 `ANDROID_HOME`，或 `wuminpy/local.properties` 里的 `sdk.dir`
- **Python 3.10+**：跑 `wuminpy/tools/` 下的脚本（拉运行时、质量门禁、打包）

### 2. 拉 CPython 运行时

`prefix/` 体积太大不进 Git，首次构建前跑一次：

```bash
python wuminpy/tools/fetch_prefix.py            # 下载并解压到 prefix/
python wuminpy/tools/fetch_prefix.py --check    # 只校验本地
python wuminpy/tools/fetch_prefix.py --force    # 已存在也重下
```

脚本按 `wuminpy/tools/prefix.lock` 里的 `sha256` / `size` 校验，对不上直接失败，
不会留下半成品。

### 3. 编译

```bash
cd wuminpy
./gradlew :app:assembleDebug        # 调试包
./gradlew :app:assembleRelease      # 发布包（需要签名配置，见下）
```

产物在 `wuminpy/app/build/outputs/apk/`。

发布包签名：把 keystore 放到仓外安全位置，在 `wuminpy/local.properties` 里配
`storeFile` / `storePassword` / `keyAlias` / `keyPassword`。
**`*.jks` 与 `local.properties` 都不要提交。**

### 4. 质量门禁与测试

```bash
cd wuminpy
./gradlew check
python tools/quality_gate.py
```

`quality_gate.py` 会额外校验：模块依赖边界、standalone 模板里的 `.so`
与 `jniLibs` 是否逐字节一致、随包二进制是否被剥掉符号等。

### 5. 说明：Python 框架采用源码分发

`python/src/main/assets/python/` 下的框架源码直接进入 APK；只有底层桥接模块编译在 `libwuminpy.so` 中。
公开仓已包含构建所需的原生库，无需重新编译 native 即可构建普通 Debug/Release 包。
修改普通 Python 源码后需提升 `app/build.gradle.kts` 的 `ASSET_BUNDLE_VERSION`。

## 目录结构

```
pydroid/
├── wuminpy/
│   ├── app/                  ← 宿主 App（Activity、主题、更新检查…）
│   ├── modules/              ← 业务模块：api / base / bridge / runtime / feature
│   │   └── feature/merminal/ ← 终端；prebuilt/assets 里是二进制运行时
│   ├── python/               ← Python 框架与原生桥接
│   │   ├── src/main/assets/python/  ← wumin.* 全部 Python 源码、示例与技能
│   │   ├── src/main/jniLibs/        ← 预编译 libwuminpy.so
│   │   └── src/main/assets/bin/     ← python3 等预编译工具
│   ├── standalone-template/  ← 打包 APK 用的模板工程
│   ├── plugins/              ← 内置插件样例
│   ├── tests/ tools/ scripts/
│   └── docs/                 ← 项目文档
├── prefix/                   ← CPython 运行时（fetch_prefix.py 下载，不入库）
├── android.py / android-env.sh  ← CPython 官方 Android 构建脚本
└── README.md
```

## 版本与更新

- App 内「关于 → 检查更新」可手动查；启动时也会在后台静默检查，**只有新版本才弹窗**。
- 弹窗里有更新说明、安装包大小，可直接下载安装；
  选「本版本不更新」会记住该版本，出现更高版本时才再提示。
- 更新源同时查 Gitee 与 GitHub，取版本号更高的那一个（两个源发布进度可能不一致）。
- 当前版本更新记录见 [CHANGELOG](wuminpy/CHANGELOG.md)，各版本详细说明在仓库的 `release-notes-v*.md`。

## 支持项目

如果 WuminPy 对你有帮助，欢迎到 [GitHub 仓库](https://github.com/liu1352183717/wuminpy) 点一个 Star，或在 Issues 里反馈问题和建议。

## 反馈

- **Issues**：[GitHub Issues](https://github.com/liu1352183717/wuminpy/issues) /
  [Gitee Issues](https://gitee.com/liu1352183717/wuminpy/issues)
- **QQ 群**：674341803（Wumin.Py 用户群）；App 内「开源声明」「赞助支持」页点群名可直接跳转
- **邮箱**：1352183717@qq.com

## 第三方

CPython 运行时来自 CPython 官方 Android 构建，遵循 PSF 许可证；
AndroidX / Material Components 等遵循 Apache-2.0；
其余第三方组件清单见 App 内「关于 → 开源声明」。

## 许可证

[MIT](LICENSE)
