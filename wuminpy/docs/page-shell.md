# 页面外壳规范（Page Shell）

## 规则

新加的 Activity **一律继承** `com.wumin.core.ui.BaseHostActivity`（模块 `:ui-kit`，`modules/base/ui-kit`）。

`BaseEffectActivity` 已于 2026-12-12 并入并删除，现在**只有 `BaseHostActivity` 一个基类**。
不再需要「例外继承别的基类」，要改行为就覆写基类的钩子：

| 钩子 | 默认 | 什么时候改 |
| --- | --- | --- |
| `paintsPageBackground()` | `true` | 全屏自绘页（终端、脚本宿主）返回 `false`：基类不再铺统一底色 |
| `followsAppPalette()` | `true` | 界面由用户脚本自绘时返回 `false`：不叠背景档/主色 overlay，深浅固定浅色 |
| `participatesInEffect()` | `true` | 密集文本页（日志、崩溃日志、代码区）返回 `false`：避免半透明底让文字发灰 |
| `handlesOwnInsets()` | `false` | Compose / 游戏 / 终端自己处理系统栏时返回 `true` |
| `reloadsOnThemeChange()` | 同 `paintsPageBackground()` | 配色切换时不该被重建的页面（正在跑任务的终端、脚本宿主）返回 `false` |

脚本宿主 `PythonUIActivity` / `PythonUI2Activity` 现在同时覆写前两个钩子：页面由 `.ui.py` 自绘，
既不能塞应用级圆角外壳，也不能被 App 的背景档/主色带跑（细节见 [theme-handoff.md](theme-handoff.md) §3.3）。

## 为什么

早期基类 `BaseEffectActivity`（已删除）在 `onContentChanged` 里把状态栏刷透明、给窗口铺渐变背景，页面再自己补一次色，就会出现：

- 顶部一条比内容区更浅的带（状态栏 + AppBarLayout 区域）；
- 内容区又是另一种底色；
- `AppBarLayout` 因为层级不同带出一层「浮起来」的阴影。

`BaseHostActivity` 把这几件事收成一套：

1. 状态栏 / 导航栏取 `colorSurfaceContainer` **实色**；
2. 窗口背景与圆角外壳内部都铺同一个 surface 底，`AppBarLayout` 与内容区同色；
3. 顶栏自己抬 `WindowInsets`，页面不需要再写 `setStatusBarColor` / `setDecorFitsSystemWindows`。

## 新页面怎么做

```xml
<!-- 布局根：id 必须是 pageShellRoot，基类按这个 id 建圆角外壳 -->
<com.google.android.material.appbar.AppBarLayout android:id="@+id/appBar" ...>
```

```java
public class XxxActivity extends BaseHostActivity { ... }
```

模块要加依赖：`implementation(project(":ui-kit"))`。

不要自己写 `applyStatusBarColor()` / `installBackdrop()` —— 前者由基类统一处理，后者是效果层的事；页面只需要按需覆写上表里的钩子。

## 门禁

`./gradlew checkPageShell`（已接入 `check`，也是 `checkRuntimeModularization` 的一部分）：

- 当前生效的规则：`app` / `modules/feature` / `modules/runtime` 的 `src/main/java` 下，除 `BaseHostActivity.java`、`EffectManager.java`
  外不许出现 `setStatusBarColor` / `setNavigationBarColor`。
- 继承检查（`extends BaseEffectActivity`）已随该类删除而取消；`CheckPageShellTask.allowFiles` 白名单仍保留，
  终端与脚本宿主例外继续记在本文件和 [build.gradle.kts](../build.gradle.kts) 两处。

## 相关

- 实现：[BaseHostActivity.java](../modules/base/ui-kit/src/main/java/com/wumin/core/ui/BaseHostActivity.java)
- 旧的效果系统说明：[effect-system-plan.md](effect-system-plan.md)

## 颜色的唯一写入点

页面里**不许**再自己调用 `setStatusBarColor` / `setNavigationBarColor`：

- 状态栏、导航栏、窗口背景、页面根视图底色统一由 `BaseHostActivity.onContentChanged()` 写入（`colorSurfaceContainer`，取不到时退回 `colorSurface`）；
- 页面若二次着色，两个来源谁后执行谁生效，接缝会随 Android 版本/启动顺序漂移——这正是以前「顶部浅带 + 内容区异色 + AppBar 阴影」三段色的来源；
- 门禁 `checkPageShell`：`app` / `modules/feature` / `modules/runtime` 的 `src/main/java` 里出现这两个调用即失败，白名单只有 `BaseHostActivity.java`、`EffectManager.java`。

## 不属于这套体系的页面

下面这些不属于本 app 的页面壳体系，不用改：

- `standalone-template/`（打包出的独立脚本应用）：`ScriptLaunchActivity`、`WakeActivity`、`CrashLogActivity`、`ScriptTerminalActivity` 属于模板自己的壳，不依赖 `:ui-kit`；`ScriptUIActivity`/`ScriptUI2Activity` 继承 `PythonUIActivity`，跟随脚本宿主豁免。
- （对照：主 app 里的 `PythonUIActivity` / `PythonUI2Activity` 仍然继承 `BaseHostActivity`，只是覆写 `followsAppPalette()` 与 `paintsPageBackground()` 两个钩子。）
- `plugins/` 下的示例插件 APK（`installed-apk-hello`、`network-tool`、`clipboard-native`）：独立小程序，不参与本 app 的页面壳规则。

## 弹层

Dialog / BottomSheet / PopupWindow / 抽屉（`DrawerMenuView`）**不要自己涂底色或加 elevation**，交给主题（`colorSurfaceContainer`）与卡片样式；要贴边就用 `app_surface_container`，不要另写一套颜色。弹层不在 `checkPageShell` 的扫描范围内，靠评审兜底。
## Kotlin 页面同样适用

门禁扫 `src/main/java` 下的 `.java` **与** `.kt`：Kotlin 写的是 `class X : BaseHostActivity()`，规则一样。

已迁到 `BaseHostActivity` 的 Kotlin 页：`GitConfigActivity`、`EditorActivity`、`HistoryActivity`、`LspConfigActivity`。
终端的 Kotlin 页 `merminal/TerminalActivity.kt` 属白名单（全屏自绘 + 沉浸）。
## 面板/模板 app 不接入（已拍板）

打包出来的模板 app（`standalone-template` 的 `ScriptLaunchActivity` / `WakeActivity` / `CrashLogActivity`）**不接入**这套页面外壳，也不加 `:ui-kit` 依赖：它只跑用户的脚本，壳页越轻越好。文档保留这份豁免，门禁不扫 `standalone-template`。

主 app 里终端页 `merminal/TerminalActivity.kt` 也继承 `BaseHostActivity`，只覆写 `paintsPageBackground()` 与 `handlesOwnInsets()`。
## 2026-12-12：BaseEffectActivity 已并入

- 唯一基类：`com.wumin.core.ui.BaseHostActivity`（:ui-kit）。`BaseEffectActivity` 已删除。
- 页面默认由基类统一底色：窗口/状态栏/导航栏/顶栏/内容根都刷 `colorSurfaceContainer`，避免「状态栏一条、顶栏一条、内容一条」。
- 全屏自绘页（`PythonUIActivity` / `PythonUI2Activity` / `TerminalActivity`）覆写 `paintsPageBackground()` 返回 false，不参与统一底色，仍保留效果层。
- 门禁：`./gradlew checkPageShell`；`ui-kit` 已加入业务层边界白名单（`build.gradle.kts` 的 `allowedApis`）。
