# 配色预设（`accent preset`）设计

日期：2026-12-12 · 状态：待批准 · 规模：小（1 页 + 1 存储 + 8 个 ThemeOverlay）

## 意图

侧边栏 → 工具与组件 → 新增「配色」页，用户从预设色板里挑一个主题主色，立即生效、重启后保留。
给不折腾的普通用户一个「换个颜色」的开关，同时不破坏夜间 / 玻璃 / 高对比三套既有外观。

## 目标 / 非目标

- 目标：预设色板（10 档）、保存与恢复、选中即预览、确认后 `recreate()` 生效、恢复默认。
- 非目标：任意色号取色器、玻璃底亮度、每个控件独立配色、在线配色商城。
- 反目标：改完某个页面没跟到（例如编辑器、终端、抽屉半透明层）——宁可只覆盖 `colorPrimary` 家族，也不做半套自由着色。

## 约束（已核实）

- Android 运行时**只能** `theme.applyStyle(styleRes, true)` 预置 style；不能注入任意 ARGB 到 attr。
- 主题入口：`modules/base/host-config/src/main/res/values/themes.xml`（`Theme.Wuminpy` 的 `colorPrimary=@color/theme_primary`）。
- 页面外壳统一 `com.wumin.core.ui.BaseHostActivity`（44 个 Activity 已迁移），是唯一需要挂钩的入口。
- 效果由 `ThemeOverlay.Wuminpy.Effect.*` 叠加，颜色 overlay 必须能在效果 overlay 之前应用，才能被效果覆盖。
- 颜色基线：`config/gate/hardcoded-colors-allow.txt` 376 条，本次不新增直写色值（新色值只出现在 `values/colors_accent_*.xml`）。

## 方案（选定 A）

### 1. 色板与 token

预设 10 档，每档 4 个色值（浅色 + 深色各一套）：

| 档 | lightPrimary | lightContainer | darkPrimary | darkContainer |
|---|---|---|---|---|
| rose（默认，现状） | #A34E6E | #F8D9E4 | #F2A8C4 | #7B2E4C |
| indigo / teal / amber / violet / slate / moss / clay / ocean / graphit … | 由 Material 3 色板取值 | 同左 | 同左 | 同左 |

覆盖属性（每档一个 `ThemeOverlay.Wuminpy.Accent.<Name>`）：

- `colorPrimary` / `colorPrimaryContainer` / `colorOnPrimaryContainer`
- `colorOutlineVariant`（抽屉头像圈）
- `folder_icon_color` / `file_icon_color`（列表图标）

`colorOnPrimary` 固定 `#FFFFFF`（浅）与 `#1B1725`（深），避免每档算对比度。

### 2. 存储

`wuminpy/app/src/main/java/com/wumin/wuminpy/theme/AccentStore.java`

- `SharedPreferences("appearance")`，键 `accent_preset`，默认 `rose`。
- `AccentStore.getPreset(Context)` / `setPreset(Context, AccentPreset)`；`AccentPreset` 是 enum（id、显示名、styleRes、预览色）。

### 3. 应用

`BaseHostActivity.onCreate()` 里，在 `super.onCreate()` 之后、`setPageLayout`/`setContentView` 之前：

```java
int overlay = AccentStore.getPreset(this).overlayRes();
if (overlay != 0) getTheme().applyStyle(overlay, true);
```

效果 overlay（玻璃/高对比）照旧在 `applyPageChrome()`/`installBackdrop()` 阶段叠加，后者覆盖前者，顺序不变。

### 4. 页面

`wuminpy/app/src/main/java/com/wumin/wuminpy/ui/ThemeColorActivity.java` + `res/layout/activity_theme_color.xml`

- 标题「配色」，列表 10 行：色块圆点 + 名称 + 选中勾。
- 底部「恢复默认」按钮。
- 点选立即预览（`AccentStore.setPreset` + `recreate()`），返回即生效；无额外确认框（可撤销）。

### 5. 抽屉入口

`app/src/main/java/com/wumin/wuminpy/ui/DrawerMenuConfig.java`（工具与组件组）加一项 `theme_color` → `ThemeColorActivity`，图标复用 `ic_palette`（新增 24dp 单色矢量）。

## 测试

- `:app:testDebugUnitTest`：`AccentStoreTest`（默认值、往返、未知 id 回落 rose）；`AccentPresetTest`（10 档 id 唯一、overlay 非 0）。
- 装机验收：选 teal → 抽屉开关/图标/FAB/文件夹图标变青 → 强制重启仍青 → 恢复默认回玫红。

## 影响面

新增 6 个文件 + `BaseHostActivity` 5 行 + 抽屉配置 1 行；不改任何既有 token 的默认值（默认档 = 现状玫红）。

## 未定项（builder 自行决定）

- 色板具体 10 个色号（按 Material 3 标准 tonal palette 取 P40/P90）。
- 列表用 `RecyclerView` 还是 `RadioGroup`（10 行固定，`RadioGroup` 更省）。
