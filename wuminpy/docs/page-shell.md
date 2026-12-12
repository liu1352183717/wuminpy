# 页面外壳规范（Page Shell）

## 规则

新加的 Activity **一律继承** `com.wumin.core.ui.BaseHostActivity`（模块 `:ui-kit`，`modules/base/ui-kit`）。

只有两类例外允许继续继承 `com.wumin.core.effect.BaseEffectActivity`：

| 例外 | 为什么 |
| --- | --- |
| `ScriptTerminalActivity`（终端） | 全屏沉浸式，需要渐变/透明底 |
| `PythonUIActivity` / `PythonUI2Activity`（脚本宿主） | 页面由 `.ui.py` 脚本自绘，不能塞应用级圆角外壳与实色状态栏 |

`BaseEffectActivity` 自身当然也在白名单里（它是基类）。

## 为什么

`BaseEffectActivity` 在 `onContentChanged` 里把状态栏刷透明、给窗口铺渐变背景，页面再自己补一次色，就会出现：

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

不要自己写 `applyStatusBarColor()` / `installBackdrop()` / `participatesInEffect()` —— 那是 `BaseEffectActivity` 的语义，走 `BaseHostActivity` 就不需要了。

## 门禁

`./gradlew checkPageShell`（已接入 `check`，也是 `checkRuntimeModularization` 的一部分）：

白名单之外出现 `extends BaseEffectActivity` 就失败，并提示改成 `BaseHostActivity`。

白名单在 [build.gradle.kts](../build.gradle.kts) 的 `CheckPageShellTask.allowFiles` 里，加新例外要同时改这里和本文件。

## 相关

- 实现：[BaseHostActivity.java](../modules/base/ui-kit/src/main/java/com/wumin/core/ui/BaseHostActivity.java)
- 旧的效果系统说明：[effect-system-plan.md](effect-system-plan.md)

## 颜色的唯一写入点

页面里**不许**再自己调用 `setStatusBarColor` / `setNavigationBarColor`：

- 状态栏、导航栏、窗口背景、页面根视图底色统一由 `BaseHostActivity.onContentChanged()` 写入（`colorSurfaceContainer`，取不到时退回 `colorSurface`）；
- 页面若二次着色，两个来源谁后执行谁生效，接缝会随 Android 版本/启动顺序漂移——这正是以前「顶部浅带 + 内容区异色 + AppBar 阴影」三段色的来源；
- 门禁 `checkPageShell` 第二条规则：`app` / `modules/feature` / `modules/runtime` 的 `src/main/java` 里出现这两个调用即失败，白名单只有 `BaseHostActivity.java`、`BaseEffectActivity.java`、`EffectManager.java`。

## 不属于这套体系的页面

以下不接入 `BaseHostActivity`，也不用改：

- `standalone-template/`（打包出的独立脚本应用）：`ScriptLaunchActivity`、`WakeActivity`、`CrashLogActivity`、`ScriptTerminalActivity` 属于模板自己的壳；`ScriptUIActivity`/`ScriptUI2Activity` 继承 `PythonUIActivity`，跟随脚本宿主豁免。
- `plugins/` 下的示例插件 APK（`installed-apk-hello`、`network-tool`、`clipboard-native`）：独立小程序，不参与本 app 的页面壳规则。

## 弹层

Dialog / BottomSheet / PopupWindow / 抽屉（`DrawerMenuView`）**不要自己涂底色或加 elevation**，交给主题（`colorSurfaceContainer`）与卡片样式；要贴边就用 `app_surface_container`，不要另写一套颜色。弹层不在 `checkPageShell` 的扫描范围内，靠评审兜底。
## Kotlin 页面同样适用

门禁扫 `src/main/java` 下的 `.java` **与** `.kt`：Kotlin 写的是 `class X : BaseEffectActivity()`，规则一样。

已从 `BaseEffectActivity` 迁过来的 Kotlin 页：`GitConfigActivity`、`EditorActivity`、`HistoryActivity`、`LspConfigActivity`。
终端的 Kotlin 页 `merminal/TerminalActivity.kt` 属白名单（全屏自绘 + 沉浸）。
## 面板/模板 app 不接入（已拍板）

打包出来的模板 app（`standalone-template` 的 `ScriptLaunchActivity` / `WakeActivity` / `CrashLogActivity`）**不接入**这套页面外壳，也不加 `:ui-kit` 依赖：它只跑用户的脚本，壳页越轻越好。文档保留这份豁免，门禁不扫 `standalone-template`。

主 app 里「终端」仍是唯一合法的 `BaseEffectActivity` 页面（`merminal/TerminalActivity.kt`，白名单）。
## 2026-12-12：BaseEffectActivity 已并入

- 唯一基类：`com.wumin.core.ui.BaseHostActivity`（:ui-kit）。`BaseEffectActivity` 已删除。
- 页面默认由基类统一底色：窗口/状态栏/导航栏/顶栏/内容根都刷 `colorSurfaceContainer`，避免「状态栏一条、顶栏一条、内容一条」。
- 全屏自绘页（`PythonUIActivity` / `PythonUI2Activity` / `TerminalActivity`）覆写 `paintsPageBackground()` 返回 false，不参与统一底色，仍保留效果层。
- 门禁：`./gradlew checkPageShell`；`ui-kit` 已加入业务层边界白名单（`build.gradle.kts` 的 `allowedApis`）。
