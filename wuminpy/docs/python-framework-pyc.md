# Python 框架的字节码发行（pyc-only）

从 2026-12 起，公开分发里的 Python 框架（`wumin` / `wumin_ui` / `wumin_ai` … 共 13 个包）
**只发编译后的字节码，不发源码**。用户能 `import`、能跑，但看不到实现。
本文件说明这套机制怎么工作、改框架时要做什么、以及怎么导出公开树。

## 1. 哪些包属于“框架”

```
wumin  wumin_ai  wumin_auto  wumin_auto_inspector  wumin_plugin
wumin_ui  wumin_ui2  wumin_vision  wumin_ml  wumin_components
wumin_agent  wumin_ocr  wumin_cv
```

这份名单在三处出现，必须一致（改名单要三处一起改）：

| 位置 | 作用 |
| --- | --- |
| `python/build.gradle.kts` 的 `frameworkPackages` | 决定把哪些目录打进 `assets/python/lib/python3.14/` |
| `tools/build_python_framework.py` 的 `PACKAGES` | 决定编译哪些包 |
| `app/.../EnvironmentBootstrapper.java` 的 `FRAMEWORK_PACKAGES` | 决定安装时把哪些包同步到 `files/usr/lib/python3.14/` |
| `tools/export_public_tree.py` 的 `FRAMEWORK_PACKAGES` | 决定公开树里删掉哪些源码 |

框架根目录下的两个单文件模块 **也算框架**，只发字节码：

| 模块 | 作用 | 发布形态 |
| --- | --- | --- |
| `wumin_adapt.py` | Java 侧 `Adapter`/`LayoutParams` 的 Python 包装 | `wumin_adapt.pyc` + `wumin_adapt.pyi` |
| `wumin_images.py` | 图标/图片资源封装 | `wumin_images.pyc` + `wumin_images.pyi` |

`wumin_adapt.py`、`wumin_images.py` 由同一个生成器编译（`compile_root_modules()`），产物落在
`prebuilt/framework/` 根目录，打包时 `from(frameworkDir) { include("wumin_*.pyc") }` 放到
`assets/python/` 根，与顶层模块同名，sourceless import 直接命中。

**坑**：`assets.excludes` 只对目录生效，写 `"python/wumin_adapt.py"` 这种单文件模式不会挡住它。
源码拦截实际靠 aapt：

```kotlin
aaptOptions.ignoreAssetsPattern = "!.git:wumin_adapt.py:wumin_images.py"
```

改完 Gradle 后必须删掉 `python/build/intermediates/assets` 再构建，否则 merge 任务可能沿用旧产物。

标准库、`examples/`、`tests/` 不在框架内，照旧发源码。

## 2. 三种形态

| 形态 | 触发 | 说明 |
| --- | --- | --- |
| `source` | `-Ppython.framework=source` | 直接用 `python/src/main/assets/python/` 下的 `.py` 打包（私有开发调试用） |
| `prebuilt` | 默认；`python/prebuilt/framework/` 存在时自动启用 | 用 `tools/build_python_framework.py` 生成的 `.pyc` 打包（发版用） |
| 缺产物 | `python/prebuilt/framework/` 不存在且没给参数 | Gradle 直接报错，不会悄悄回退到源码 |

`python/build.gradle.kts` 会做两项校验：

1. `prebuilt/framework/MANIFEST.json` 必须存在；
2. 私有仓里源码与 prebuilt 并存时，**源码有 `.py` 比 MANIFEST 新就构建失败**——防止改了框架却发出旧字节码。

## 3. 改完框架要做什么

```bash
# 1) 用 3.14 的宿主解释器重新编译（必须 3.14，脚本会自检版本）
python tools/build_python_framework.py         # 或 .tools/cpython314/python.exe tools/build_python_framework.py
# 2) 涨资产版本，让已装用户更新时重新抽取
#    app/build.gradle.kts -> ASSET_BUNDLE_VERSION +1
# 3) 构建 + 自测
./gradlew :app:assembleDebug
```

`ASSET_BUNDLE_VERSION` 不涨，老用户机器上的 `files/usr/lib/python3.14/` 就不会更新。

## 4. 安装时的抽取

`EnvironmentBootstrapper.syncFramework()` 对 13 个包调用
`TerminalSetupHelper.syncAssetsDirectory`（复制 + 删除 assets 中已不存在的旧文件）。
用 sync 而不是 copy 是必须的：否则从源码版升级到 pyc 版的用户，
设备上会残留上一版的 `.py`，既可能盖住新的 `.pyc`，也等于把源码留给了用户。

## 5. 两个隐藏坑（都踩过）

1. **`TerminalSetupHelper.shouldSkipAsset`** 原本会跳过 `*.pyc`，导致字节码根本抽不出来，设备上只剩 `.pyi`。
2. **`wumin/__init__.py` 的 Java 导入钩子**用 `os.path.exists("<sub>.py")` 判断子模块是否存在。
   pyc 部署时该判断为假，`wumin.context` 会被当成 Java 包，于是
   `from wumin.context import require_current_activity` 拿到 `_JavaPackageProxy`，
   运行期报 `TypeError: '_JavaPackageProxy' object is not callable`。
   现在判断同时接受 `.py` / `.pyc`。

两个坑的共同特征：**编译期全绿，只有真机跑起来才炸**。改完框架务必真机跑一个
`examples/02_ui/*.ui.py`，确认日志里有 `[ui] ... resumed` 且无 traceback。

## 6. 导出公开树

```bash
python tools/export_public_tree.py            # 输出 dist/wuminpy-public
python tools/export_public_tree.py --dest D:/pub --force
```

脚本做的事：

* 复制仓库，跳过 `.git` / `build` / `.gradle` / `.tools` / `node_modules` / `dist` 等；
* 跳过 `*.jks` / `*.keystore`（发布私钥绝不外发），只放入标准 `debug.keystore`；
* **删掉 13 个框架包的源码目录**，只留 `python/prebuilt/framework/` 的字节码；
* 自检：公开树里再出现框架 `.py` 就报错退出。

导出后必须验证一次能构建：

```bash
cd dist/wuminpy-public/wuminpy && ./gradlew :app:assembleDebug
```

## 7. 已知边界

* `.pyc` 只是“不直接给源码”，不是密码学保护：反编译字节码仍可还原近似源码。
  真要更强保护，需要另外做代码虚拟化/加密加载，不在本方案范围内。
* 字节码与 Python 版本强绑定（当前 3.14）。升级 CPython 必须重新生成。
