# 配色预设（Accent Preset）实施计划

> **给执行者：** 必需子技能：superpowers:executing-plans（本会话内逐任务执行）。步骤用 `- [ ]` 跟踪。

**Goal:** 侧边栏 → 工具与组件 → 「配色」页，用户从 10 档预设主色中选择，立即生效并在重启后保留。

**Architecture:** 每档预设编译成一个 `ThemeOverlay` 资源（只覆盖 6 个颜色属性）；`BaseHostActivity.onCreate()` 在 setContentView 前 `getTheme().applyStyle(overlay, true)`；选择存 SharedPreferences，更换时 `recreate()`。

**Tech Stack:** Java 17、AndroidX Material3、AGP（已有），JUnit4 + Robolectric（:app 已具备测试目录则由 `testDebugUnitTest` 承载）。

**Spec:** `wuminpy/docs/superpowers/specs/2026-12-12-accent-preset-design.md`

## 全局约束

- 不改任何既有 token 默认值；默认档 `rose` 必须与当前视觉**像素级一致**。
- 新增色值只允许出现在 `values/colors_accent_*.xml` 与 `values-night/colors_accent_*.xml`，否则 `checkNoHardcodedColors` 会红。
- 页面必须继承 `com.wumin.core.ui.BaseHostActivity`，布局根透明（`checkPageShell` 会验）。
- 每任务结束必须 `:app:assembleDebug` 绿。

## Review Focus

- 选择后未 `recreate()`：颜色不生效。
- `applyStyle` 与效果 overlay 顺序颠倒：玻璃/高对比下主色被覆盖回默认。
- 夜间切到浅色档：`values-night` 缺失导致 accent 变亮色刺眼。
- 未知/损坏的 preset id：不得崩溃，回落 `rose`。
- 高对比主题：`colorPrimary` 被覆盖，需确认图标可读（不额外处理，仅验收记录）。

---

### Task 1: AccentPreset 枚举 + 色板资源 + 10 个 overlay

**Files:**
- Create: `app/src/main/java/com/wumin/wuminpy/theme/AccentPreset.java`
- Create: `app/src/main/res/values/colors_accent_rose.xml`、`colors_accent_teal.xml`、`...indigo/amber/violet/slate/moss/ocean/clay/graphite`（共 10）
- Create: `app/src/main/res/values-night/colors_accent_rose.xml` …同 10 个
- Create: `app/src/main/res/values/styles_accent.xml`（10 个 `ThemeOverlay.Wuminpy.Accent.*`）
- Test: `app/src/test/java/com/wumin/wuminpy/theme/AccentPresetTest.java`

**Interfaces — Produces:**
`enum AccentPreset { ROSE, TEAL, INDIGO, AMBER, VIOLET, SLATE, MOSS, OCEAN, CLAY, GRAPHITE }`
- `String id()`（存 SharedPreferences 用，小写）
- `int labelRes()`
- `int overlayRes()`（0 表示无 overlay）
- `int previewColorRes()`
- `static AccentPreset fromId(String id)`（null/未知 → ROSE）

- [ ] **Step 1: 写失败测试** — 断言 10 个 id 唯一且小写；`fromId(null)=ROSE`；`fromId("nope")=ROSE`；`fromId("teal")=TEAL`；`overlayRes()!=0`。
- [ ] **Step 2: 跑测试确认失败** — `.\gradlew.bat :app:testDebugUnitTest --tests "*AccentPresetTest*"` → FAIL（类不存在）。
- [ ] **Step 3: 实现枚举 + 色板 + overlay 资源**
  - 每档 4 个色：`accent_<id>_primary`、`accent_<id>_primary_container`、`accent_<id>_on_primary_container`、`accent_<id>_preview`（`preview == primary`），浅深各一套。
  - rose 四色必须等于现值：`#A34E6E / #F8D9E4 / #3E0E22`（夜：`#F2A8C4 / #7B2E4C / #F8D9E4`）。
  - overlay style：
    ```xml
    <style name="ThemeOverlay.Wuminpy.Accent.Teal" parent="">
        <item name="colorPrimary">@color/accent_teal_primary</item>
        <item name="colorPrimaryContainer">@color/accent_teal_primary_container</item>
        <item name="colorOnPrimaryContainer">@color/accent_teal_on_primary_container</item>
        <item name="colorOutlineVariant">@color/accent_teal_primary_container</item>
        <item name="folder_icon_color">@color/accent_teal_primary</item>
        <item name="file_icon_color">@color/accent_teal_on_primary_container</item>
    </style>
    ```
- [ ] **Step 4: 再跑测试** → PASS。
- [ ] **Step 5: 提交** `feat(theme): 10 档预设主色与 ThemeOverlay`

### Task 2: AccentStore（持久化 + 纯函数归一化）

**Files:**
- Create: `app/src/main/java/com/wumin/wuminpy/theme/AccentStore.java`
- Test: `app/src/test/java/com/wumin/wuminpy/theme/AccentStoreTest.java`

**Interfaces — Consumes:** `AccentPreset`。**Produces:** static `AccentPreset get(Context)`、`void set(Context, AccentPreset)`、`void reset(Context)`、`String KEY = "accent_preset"`、`String PREFS = "appearance"`。

- [ ] **Step 1: 写失败测试**（Robolectric 仅用于 Context；若 `:app` 无 Robolectric 依赖，则把断言放在纯函数 `AccentPreset.fromId` 上并在本任务补 `testImplementation "org.robolectric:robolectric:4.14.1"`）。
- [ ] **Step 2: 跑测试** → FAIL。
- [ ] **Step 3: 实现** `AccentStore`（`get` 未设置返回 ROSE；`reset` 移除键）。
- [ ] **Step 4: 跑测试** → PASS。
- [ ] **Step 5: 提交** `feat(theme): AccentStore 持久化预设选择`

### Task 3: 「配色」页面

**Files:**
- Create: `app/src/main/java/com/wumin/wuminpy/ui/ThemeColorActivity.java`
- Create: `app/src/main/res/layout/activity_theme_color.xml`
- Modify: `app/src/main/AndroidManifest.xml`（注册 Activity，`android:exported="false"`）

- [ ] **Step 1: 布局** — `LinearLayout(FrameLayout: AppBarLayout+MaterialToolbar@style/Widget.Wuminpy.Toolbar) + NestedScrollView + RecyclerView(id=list) + 底部 MaterialButton(id=btn_reset, style=Widget.Wuminpy.OutlineButton)`；根与 AppBar 背景透明。
- [ ] **Step 2: Activity** — 继承 `BaseHostActivity`，`setPageLayout(R.layout.activity_theme_color)`；`LinearLayoutManager` + 10 行 item（复用 `item_drawer_child_normal` 不行，新建 `item_theme_color.xml`：圆点 View + 标题 + 勾选 ImageView）；点击 → `AccentStore.set` + `recreate()`；`btn_reset` → `AccentStore.reset` + `recreate()`；toolbar 返回 `finish()`。
- [ ] **Step 3: 构建** → `:app:assembleDebug` 绿。
- [ ] **Step 4: 提交** `feat(theme): 配色选择页（预览+恢复默认）`

### Task 4: 应用 overlay + 抽屉入口

**Files:**
- Modify: `modules/base/ui-kit/src/main/java/com/wumin/core/ui/BaseHostActivity.java:onCreate`（在 `super.onCreate` 之后、`onContentChanged` 之前）
- Modify: `app/src/main/java/com/wumin/wuminpy/ui/DrawerMenuConfig.java`（工具与组件组加 `theme_color`）
- Create: `app/src/main/res/drawable/ic_palette.xml`（24dp 单色矢量，`?attr/colorOnSurface`）

- [ ] **Step 1: 挂钩** —
  ```java
  int overlay = com.wumin.wuminpy.theme.AccentStore.get(this).overlayRes();
  if (overlay != 0) getTheme().applyStyle(overlay, true);
  ```
  注意 ui-kit 不能依赖 app：改为在 `BaseHostActivity` 暴露 `protected int accentOverlayRes() { return 0; }`，`ThemeColorActivity` 与其他需要预览的页面覆写；全局生效点在 `MainActivity` 与 `ThemeColorActivity` 的 `onCreate` 里 `applyThemeAccent()`（app 侧静态工具）。
- [ ] **Step 2: 抽屉入口** — 加菜单项，id/标题「配色」，图标 `ic_palette`，点击 `startActivity(ThemeColorActivity)`。
- [ ] **Step 3: 构建 + 装机**：`assembleDebug` → `adb install -r` → 抽屉进「配色」→ 选 teal → 返回主界面确认开关/图标/FAB 变青。
- [ ] **Step 4: 提交** `feat(theme): 应用预设 overlay 并在抽屉接入配色页`

### Task 5: 端到端验收

- [ ] **Step 1:** 重启 App（`am force-stop` + `am start`）→ 主界面仍为所选青。
- [ ] **Step 2:** 进「配色」→ 恢复默认 → 回玫红。
- [ ] **Step 3:** 开夜间模式 → 切 indigo → 抽屉/页面均为夜间 indigo。
- [ ] **Step 4:** 截图存 `wuminpy/_archive/logs/accent-{teal,indigo,rose}.png`；提交 `test(theme): 预设配色验收截图与说明`。
