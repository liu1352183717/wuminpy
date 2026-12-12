# 主题/配色改造移交说明（2026-12-12）

换会话继续时把本文件喂给新会话即可。一页说清：改了什么、在哪、怎么验、还剩什么。

## 1. 现在的取值链路

```
日/夜开关(wuminpy_settings.xml: theme_mode 0=日 1=夜)
   ↓ BaseHostActivity.isNightMode()（读 Configuration.UI_MODE_NIGHT_MASK）
主色 AccentStore.get(ctx, night)      → 键 day / night（rose|teal|indigo|amber|violet|slate|moss|ocean|clay|graphite）
背景 AccentStore.getBg(ctx, night)    → 键 bg_day / bg_night（cream|grey|lavender|ink|navy）
   ↓
ThemeOverlay.Wuminpy.Accent.<X>  +  ThemeOverlay.Wuminpy.Bg.<Y>   （两个独立 overlay，叠加在 BaseHostActivity 上）
```

- 背景 overlay 只覆盖表面类属性：`colorSurface`、`colorSurfaceContainer(High)`、`colorOnSurface`、`colorOnSurfaceVariant`、`colorSecondaryContainer`、`colorOnSecondaryContainer`。
- 主色 overlay 只覆盖 `colorPrimary` / `colorOnPrimary` / `colorPrimaryContainer` 等。
- **规则：任何「前景色」都必须来自它所在档位的 `bg_<preset>_on_surface`，不许跨档复用。**

## 2. 关键文件

| 作用 | 路径 |
| --- | --- |
| 背景 overlay 定义 | `wuminpy/modules/base/ui-kit/src/main/res/values/styles_bg.xml` |
| 背景色（日） | `wuminpy/modules/base/ui-kit/src/main/res/values/colors_bg.xml` |
| 背景色（夜） | `wuminpy/modules/base/ui-kit/src/main/res/values-night/colors_bg.xml` |
| 主色 overlay | `wuminpy/modules/base/ui-kit/src/main/res/values/styles_accent.xml` + `colors_accent*.xml` |
| 存取 | `.../modules/base/ui-kit/src/main/java/com/wumin/core/ui/AccentStore.java`（`get` / `getBg` / `resolveBg` / `migrateLegacyBg`） |
| 生效点 | `.../modules/base/ui-kit/src/main/java/com/wumin/core/ui/BaseHostActivity.java`（`applyAccentOverlay` / `applyBgOverlay` / `isNightMode`） |
| 是否跟配色 | 同文件钩子 `followsAppPalette()`（脚本宿主返回 false，不叠 overlay）、`paintsPageBackground()`、`reloadsOnThemeChange()` |
| 脚本进程固定浅色 | `app/src/main/java/com/wumin/wuminpy/App.java` 的 `isScriptUiProcess()` → `AppCompatDelegate.setDefaultNightMode(MODE_NIGHT_NO)` |
| 深浅资源同步 | `.../modules/base/ui-kit/src/main/java/com/wumin/core/ui/accent/ThemeRuntime.java`（`applyNightMode` / `applyNightModeExact`） |
| 日夜判定（唯一入口） | `.../modules/base/host-config/src/main/java/com/wumin/core/effect/EffectManager.java` 的 `isNight(Context)`：先读 `AppCompatDelegate`，跟随系统才回落 `Configuration` |
| 切换后热生效 | `.../modules/base/ui-kit/src/main/java/com/wumin/core/ui/accent/ThemeReloader.java`（`register` / `unregister` / `recreateAll`），登记点在 `BaseHostActivity.onCreate` |
| 选色界面 | `app/src/main/java/com/wumin/wuminpy/ui/AccentPresetsActivity.java`、`AccentSwatchAdapter.java`、`BgSwatchAdapter.java` |
| 设计/计划/报告 | `wuminpy/docs/superpowers/specs/2026-12-12-bg-per-mode-design.md`、`…/plans/2026-12-12-bg-per-mode.md`、`.superpowers/sdd/bg-per-mode/task-4-report.md` |

## 3. 色值表（改色只改这三处）

`values/colors_bg.xml`（日间浅底）与 `values-night/colors_bg.xml`（夜间深底）里，每个档位一组：

```
bg_<preset>_surface / _container / _container_high / _outline / _primary
bg_<preset>_on_surface / bg_<preset>_on_surface_variant
```

现状（夜间统一前景）：

| 档位 | 日间 surface | 夜间 surface | 前景（日 / 夜） |
| --- | --- | --- | --- |
| cream | `#FDF8F3` | `#1A1713` | `#1B1B1F` / `#FFFFFF` |
| grey | `#F2F2F2` | `#16181B` | `#1B1B1F` / `#FFFFFF` |
| lavender | `#F7F2FA` | `#1B1725` | `#1B1B1F` / `#FFFFFF` |
| ink | `#F3EEE7` | `#14100F` | `#1B1B1F` / `#FFFFFF` |
| navy | `#EEF2F8` | `#0E1420` | `#1B1B1F` / `#FFFFFF` |

### 3.1 表面栈必须整族覆盖（2026-12-12 补）

只改 surface / container 是不够的：`android:colorBackground`（页面根）、
`colorSurfaceVariant`（输入框、开关轨道）、`colorOutline`（描边、分割线）、
`colorSurfaceContainerLow/Lowest/Highest` 不走这些属性时，换底色后这些部件仍是基础主题色。
现在 `styles_bg.xml` 每档同时覆盖上述属性，`colors_bg.xml` 每档补了
`_background / _surface_variant / _outline / _container_low / _container_lowest / _container_highest`
（outline 取 on_surface 的 38% / 12% 透明）。**加新预设时这 7 个颜色名一个都不能少。**

### 3.2 非 Activity 视图树用 ThemedContext

Activity 由 `BaseHostActivity.onCreate` 叠三层 overlay；但悬浮聊天、AI 聊天内容、
工具调用卡片、程序化对话框用的是 applicationContext 或裸 `Theme.Wuminpy`，只有基础主题。
这类地方一律 `com.wumin.core.ui.ThemedContext.wrap(ctx)`，否则同一应用里会出现
"主界面玫红、AI 面板默认蓝"。

### 3.3 用户脚本界面固定浅色，不跟 App 配色

脚本宿主 `PythonUIActivity`（进程 `:ui_script`）与 `PythonUI2Activity`（`:ui2_script`）画的是**用户自己写的界面**，
脚本里的颜色是写死的（示例里普遍是 `0xFF3C4043` 这类浅底深字）。这类页面：

- `BaseHostActivity.followsAppPalette()` 返回 false → 不叠背景档 overlay、不叠主色 overlay、也不装效果层背景；
- 深浅固定为**浅色**，与 App 选日间还是夜间、选 cream 还是 navy 全部无关；
- 双保险两处：
  1. `App.onCreate()` 里 `isScriptUiProcess()` 命中时 `AppCompatDelegate.setDefaultNightMode(MODE_NIGHT_NO)`；
  2. `BaseHostActivity.attachBaseContext()` 给这两个 Activity 单独换一份 `Configuration`（`UI_MODE_NIGHT_NO`）。
     只有 (1) 不够：AppCompat 的 delegate 在 `attachBaseContext` 之后会按自己的 mode 再包一层，两处都设才稳。

> 曾经的翻车现场：夜间模式 + 深背景档下，脚本页跟着 App 变深底，脚本里的深字直接看不见（`12_ui_dashboard` 一片黑）。
> 结论是脚本界面只认「浅色基准」，要深色请脚本自己着色，不要指望 App 的主题帮忙。

## 4. 验证方法

```powershell
cd E:\Android_Project\pydroid\wuminpy
cmd /c ".\gradlew.bat checkNoHardcodedColors checkRuntimeModularization checkPageShell :app:testDebugUnitTest :app:assembleDebug"
adb -s 4306def2 install -r app\build\outputs\apk\debug\app-debug.apk
```

改 prefs 冷启动验组合（app 是 debuggable，可直接走 run-as）：

```powershell
adb push accent.xml /data/local/tmp/ar.xml
adb shell "run-as com.wumin.wuminpy cp /data/local/tmp/ar.xml shared_prefs/accent_presets.xml"
adb shell "am force-stop com.wumin.wuminpy; am start -n com.wumin.wuminpy/.MainActivity"
```

`shared_prefs/accent_presets.xml` 结构：

```xml
<map>
    <string name="bg_day">cream</string>
    <string name="bg_night">cream</string>
    <string name="day">rose</string>
    <string name="night">rose</string>
</map>
```

四种组合已验证：夜+cream、日+ink、夜+ink、日+cream，截图 `wuminpy/_archive/logs/T4-{C,I,J,K}.png`，修复前对照 `T4-A.png`。

热切换（不重启进程）用这条走一遍：抽屉 → 配色方案 → 点「夜间模式」里任一主色 → 立刻回到抽屉，主色图标/开关应已是新色；再点「夜间背景」任一档，背景应立即换掉。全程不杀进程、不冷启动。

## 5. 踩过的坑（别重复）

1. **`gradlew check` 不绿不是你的错**：`compileReleaseJavaWithJavac` 的 6 个 `R.layout.*`（`activity_ai_config`、`activity_code_log`、`activity_editor_code`、`activity_lsp_config`、`code_activity_crash_log`、`code_activity_history`）在 release 变体没并进 app R。2026-12-12 查明根因是**本机 `app/build` 陈旧增量**：这 6 个布局搬进 feature 模块后，`mergeReleaseResources` 的 `data_binding_layout_info_type_merge/release` 还留着它们的 layout info（45 条 = 39 app + 6 库），于是 view binding 被生成到 `com.wumin.wuminpy.databinding` 却去 app R 找符号。`./gradlew.bat :app:clean` 后 release 编译直接通过（干净构建不复现，这 6 个 binding 全仓无引用）。用第 4 节的命令做验收。
2. **`:app` 不能直接引用 `:ui-kit` 的资源名**（`R.color.accent_*` 会「找不到符号」）；跨模块取色用 `resolveColor(ctx, androidx.appcompat.R.attr.colorPrimary, fallback)` / `com.google.android.material.R.attr.colorOnSurface`。
3. **`checkNoHardcodedColors` 会拦 Java 里的 `0xAARRGGBB`**；本仓没有 `palette.xml`，要么走主题属性，要么登记 `wuminpy/config/gate/hardcoded-colors-allow.txt`。
4. **`applyStyle(..., true)`** 才是强制覆盖；不传 force 时同名属性改不动。
5. WebView 顶部白带要代码 `setBackgroundColor(TRANSPARENT)`，光改 windowBackground 不够。
6. **改完 prefs 不会自己生效，必须重建活页面**。`ThemeReloader` 的登记原先没人调，`LIVE` 永远是空的，`recreateAll()` 是空操作——选完色只看到「已应用」Toast 和页面关掉，底下的页面还停在旧颜色（只有杀进程冷启动才对）。现在 `BaseHostActivity.onCreate` 登记、`onDestroy` 注销；全屏自绘页（终端、脚本 UI 宿主）按 `paintsPageBackground()` 判为不重建，避免打断正在跑的任务（见 `reloadsOnThemeChange()`）。
7. **不要在 `super.onCreate` 之前读 `Configuration.uiMode` 定日夜**。那时 AppCompat 还没把夜间模式应用到本页资源，冷启动会读到系统值（系统日间 + App 夜间 → 叠出「日间背景 + 夜间文字」）。一律走 `EffectManager.isNight()`，它先看 `AppCompatDelegate.getDefaultNightMode()`。
8. 冷启动时若看到整屏发白、白字浮在浅底上，先等 2~3 秒：那是「正在刷新调试资源…」的半透明浮层，不是主题 bug。
9. **对话框和弹出菜单不吃 Activity 的配色 overlay，除非你显式认领**。默认 `android:alertDialogTheme` 指向框架的 `Theme.Material.Dialog.Alert`（浅色实底），于是深背景档下会弹出一块白板；AppCompat 的弹出菜单则按 AppCompatDelegate 的浅深取值，日间 + ink/navy 时是「深底深字」。修法两层：①`Theme.Wuminpy` 里把 `alertDialogTheme`/`android:alertDialogTheme` 指到 `ThemeOverlay.Wuminpy.Dialog`（items 全用 `?attr/colorSurfaceContainerHigh` / `?attr/colorOnSurface*`，**不要写死 `@color/theme_*`**，否则盖掉用户选的背景档）；②让深浅资源跟**背景档**而不是 theme_mode 走：`ThemeRuntime.applyNightMode(ctx, mode)` 在 `App.onCreate`、`BaseHostActivity.onCreate`、`DrawerSwitchHandler.applyTheme`、`AccentPresetsActivity.applyAndRefresh` 四处同步 `AppCompatDelegate`。注意此时 `BaseHostActivity.isNightMode()` 必须仍按用户选的日/夜槽位算（不能用 delegate），否则日间 + 深背景会把主色偷偷换成夜间档。
10. **想用 `?attr/colorPrimary` 当底板，就必须自带 `colorOnPrimary`**。预设主色原先只有 primary / primaryContainer / onPrimaryContainer / preview 四个 token，`colorOnPrimary` 一直在吃 M3 默认值（浅色=白、深色=深紫），把 FAB 换成 `colorPrimary` 后夜间会出现「浅绿底 + 深紫图标」。现在每个预设都补了 `accent_<x>_on_primary`：values 里 `#FFFFFF`、values-night 里 `#101010`。
11. **悬浮按钮曾经"看起来没变色"**：主页 FAB 用的是 `colorPrimaryContainer`，容器色在 values-night 里是深档（例如 rose `#7B2E4C`），日间模式 + 深背景档时取夜间容器 → 一块暗酒红，跟旁边亮色的图标对不上。现在主页/重排/AI 工具页的 `fab_main` 改成 `?attr/colorPrimary` + `?attr/colorOnPrimary`（实心主色），子 FAB 用 `?attr/colorPrimaryContainer` + `?attr/colorOnPrimaryContainer`（同族浅一档），层次和跟色都保住。

12. **别让用户脚本界面继承 App 的深浅**。`PythonUIActivity` / `PythonUI2Activity` 跑在 `:ui_script` / `:ui2_script` 进程，早先跟着 App 的日/夜与背景档走深浅，夜间模式下脚本页被刷成 `#121212`，脚本里写死的深色文字全部阵亡。现在固定浅色（见 §3.3）。排查时可直接看 Activity 的 Configuration：`adb shell run-as com.wumin.wuminpy …` 拿不到就加一行 `Log.d(TAG, "uiMode=" + (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK))`，`0x20` 就是深色。

## 6. 逐屏审计结论（2026-12-12）

22 个 Activity 全部继承 `BaseHostActivity`，三层 overlay 都生效；布局层无
`android:background="#..."` 之类直写色（仅终端选区手柄 `#2196F3`）。
已修：顶栏标题/导航图标（colorPrimary）、顶栏四个动作图标、列表文件图标、
背景表面栈、AI 模块与悬浮工具箱的 ThemedContext。

按设计**不跟预设**、不要"修"的部分：

- 终端：`merminal/core/TerminalColorScheme.java` 的 ANSI 调色板（语义色）。
- 代码编辑器：`codeeditor/log/LogEditorView.kt` 的日志级别配色（语义色）。
- `ToolCallView.java:292-300` 工具类别色、`FileTypeStyle` 文件类型点。
- `theme_error*` / `colorTertiary` 等语义色（AI 状态文字走 themeColor 兜底）。

## 7. 还剩什么

- ~~配色页两条 Minor~~：`BgSwatchAdapter` 空值分支已删（`@NonNull BgPreset`），import 已统一。
- ~~`gradlew check` 的 release 资源合并债~~：根因是陈旧增量，`:app:clean` 即消（详见 §5 第 1 条）。
- 多选批量栏（复制/移动/删除）仍是未实现的需求，与配色无关，且全仓没有 spec —— 要做先定需求。
- 配色页目前只有 10 主色 × 5 背景的固定档位，没有「自定义取色」（设计里是明确的非目标）。
