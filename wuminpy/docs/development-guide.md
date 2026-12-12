# 开发维护指南

## 环境前提

- JDK 17 + Android SDK（compileSdk 36）。Windows / macOS / Linux 均可，仓库自带 `gradlew`（Windows 用 `gradlew.bat`）。
- 需要与 `wuminpy/` 同级的 `prefix/` 目录（Android CPython 预编译产物）和 `android-env.sh`；`python/` 模块构建时会从中复制标准库、头文件和 native libs，缺失会直接报错。
- 本机（Linux/arm64）构建时还需替换 `merminal`、`python` 两个模块的原生构建方式：NDK 只有 x86_64 主机工具，改用设备端 clang 编译 `libmerminal.so` / `libwuminpy.so`，详见 `README-android-build.md`。

## 常用构建命令

构建主 app：

```bash
./gradlew :app:assembleDebug        # Windows: .\gradlew.bat :app:assembleDebug
```

单独刷新模板 APK：

```powershell
.\gradlew.bat refreshTemplateApk
```

构建模板 APK：

```powershell
.\gradlew.bat :standalone-template:assembleDebug
```

## 构建产物

主 app Debug APK：

```text
app/build/outputs/apk/debug/app-debug.apk
```

模板 APK：

```text
app/src/main/assets/template.apk
```

打包器生成的用户 APK：

```text
/sdcard/WuminPy/*.apk
```

或内部 fallback：

```text
context.filesDir/built_apks/*.apk
```

## 修改 Python bridge 的规则

### `wumin` 与 `wumin_`

运行时包：

```text
python/src/main/assets/python/wumin
```

源码包：

```text
python/src/main/assets/python/wumin_
```

需要同步维护的文件包括：

- `context.py`
- `__init__.py`
- 其它未来新增且需要编译/同步的 bridge 源码。

### `wumin_ui`

UI 包路径：

```text
python/src/main/assets/python/wumin_ui
```

约定：

- UI 能力放在 `wumin_ui`。
- 通用 Android Context 能力放在 `wumin.context`。
- 不再新增 `wumin.pyui` 兼容入口。

## 修改打包逻辑的规则

打包核心在：

```text
apk-builder-core/src/main/java/com/wumin/wuminpy/apkbuilder
```

修改建议：

- 依赖分析改 `ScriptAnalyzer` / `PythonDependencyResolver`。
- 包选择策略改 `PackageSelection`。
- 模板注入改 `TemplateInflater`。
- Manifest 修改改 `BinaryManifestEditor`。
- 签名流程改 `ApkSigner`。
- UI 展示改 `BuildApkActivity`。

修改后至少验证：

```bash
./gradlew :app:assembleDebug        # Windows: .\gradlew.bat :app:assembleDebug
```

必要时检查生成 assets：

```powershell
Test-Path app\build\intermediates\assets\debug\mergeDebugAssets\python\lib\python3.14\wumin_ui
Test-Path app\build\intermediates\assets\debug\mergeDebugAssets\python\lib\python3.14\wumin\pyui
```

期望结果：

```text
True
False
```

## 添加新的 Python bridge 包

1. 在 Python assets 中添加包。
2. 在 `app/src/main/assets/bridge_packages.json` 中声明。
3. 如果必须默认打入独立 APK，设置：

```json
"always_include": true
```

4. 如果依赖 Java 类，确认模板 APK 依赖链包含对应 Java class。
5. 如果脚本需要手动声明，支持：

```python
# @require: your_package
```

## 添加新的主 app 功能模块

建议流程：

1. 新建 Gradle module。
2. 在 `settings.gradle.kts` include。
3. 在 `app/build.gradle.kts` 添加依赖。
4. 如果跨模块调用，优先在 `core` 定义接口，通过 `ServiceRegistry` 注册实现。
5. 在 `FeatureBootstrap` 中注册服务。

## 插件相关

插件开发参考：

- `docs/PLUGIN_DEVELOPMENT.md`
- `docs/plugin-merge-protocol.md`

打包 APK 可选择插件：

- APK local/native 插件可随包注入 `assets/plugins`。
- merged 插件可参与模板合并。
- 插件默认不勾选，由用户在打包界面选择。

## 当前已知构建警告

构建可能出现：

- Java source/target 8 在 JDK 21 下的过时警告。
- `android:extractNativeLibs` Manifest 警告。
- Gradle deprecated feature 警告。

这些警告不代表当前文档描述的运行链路失败，但后续升级 AGP/Gradle 时需要专项处理。
