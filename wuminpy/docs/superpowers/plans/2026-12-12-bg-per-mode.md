# 背景预设按模式拆分 实施计划

> **For agentic workers:** REQUIRED SUB-KILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 背景预设从「全局一份」改成「日间、夜间各一份」，让维度从三层（模式 × 主色 × 背景）降到两层（模式 × 主色）。

**Architecture:** `AccentStore` 的键拆成 `bg_day`/`bg_night`，读取按当前 `Configuration` 的模式取值；`BaseHostActivity` 里背景与主色共用同一个 `night` 判断；「配色方案」页把背景列表拆成日/夜两段，各写各的键。旧 `bg` 键在首次读取时迁移到两个新键后删除。

**Tech Stack:** Java、Android SharedPreferences、Material ThemeOverlay、JUnit4（`app/src/test`）、Gradle 门禁（`check`）。

**Spec:** `wuminpy/docs/superpowers/specs/2026-12-12-bg-per-mode-design.md`

## Global Constraints

- 不新增背景档位：仍是 `BgPreset` 的 5 档（`cream`/`grey`/`lavender`/`ink`/`navy`）。
- 不新增 overlay 资源，复用 `ThemeOverlay.Wuminpy.Bg.*`。
- 默认值：日间 `CREAM`，夜间 `INK`。
- 不合法/缺失值回落：主色 `ROSE`（现状不变），背景按模式默认（见上）。
- 颜色门禁不许放宽：`checkNoHardcodedColors` 基线不得新增条目。
- 文案、注释用中文；代码标识符沿用现有英文命名。

## Review Focus

- 旧 `bg` 键的用户升级后第一次进首页：日、夜应各取旧值一次，之后改日间不影响夜间。
- 夜间 + 每档背景：标题、卡片、边框应同色系且文字可读（这轮先验 `cream`/`ink` 两档）。
- 主色与背景分别改：互不覆盖，退出重进仍各自保持。
- 未知的 `bg_*` 脏值：不应崩溃，回落到该模式默认档。
- `check` 全量门禁：新增键不能让 `checkNoHardcodedColors` 或 `checkPageShell` 变红。

---

### Task 1: AccentStore 按模式存背景（含纯函数测试）

**Files:**
- Modify: `wuminpy/modules/base/ui-kit/src/main/java/com/wumin/core/ui/accent/AccentStore.java`
- Modify: `wuminpy/modules/base/ui-kit/src/main/java/com/wumin/core/ui/accent/BgPreset.java`
- Test: `wuminpy/app/src/test/java/com/wumin/wuminpy/theme/BgPresetModeTest.java`（新建）

**Interfaces:**
- Consumes: 现有 `BgPreset` 枚举（`id()`/`labelRes()`/`overlayRes()`/`previewColorRes()`/`fromId(String)`）。
- Produces:
  - `BgPreset.defaultFor(boolean night)` → `night ? INK : CREAM`
  - `AccentStore.bgKey(boolean night)` → `"bg_night"` / `"bg_day"`（`public static`：测试在 `:app` 模块，跨模块访问必须 public）
  - `AccentStore.getBg(Context context, boolean night)` → `BgPreset`
  - `AccentStore.setBg(Context context, boolean night, BgPreset preset)` → `void`

- [ ] **Step 1: 写失败测试 `BgPresetModeTest`**

```java
package com.wumin.wuminpy.theme;

import static org.junit.Assert.assertEquals;

import com.wumin.core.ui.accent.AccentStore;
import com.wumin.core.ui.accent.BgPreset;

import org.junit.Test;

public class BgPresetModeTest {

    @Test
    public void default_cream_by_day_ink_by_night() {
        assertEquals(BgPreset.CREAM, BgPreset.defaultFor(false));
        assertEquals(BgPreset.INK, BgPreset.defaultFor(true));
    }

    @Test
    public void keys_are_per_mode() {
        assertEquals("bg_day", AccentStore.bgKey(false));
        assertEquals("bg_night", AccentStore.bgKey(true));
    }
}
```

- [ ] **Step 2: 运行确认失败**

Run: `cmd /c gradlew.bat :app:testDebugUnitTest --tests "com.wumin.wuminpy.theme.BgPresetModeTest"`
Expected: FAIL，编译错 `defaultFor` / `bgKey` 不存在。

- [ ] **Step 3: 实现 `BgPreset.defaultFor` 与 `AccentStore.bgKey`**

`BgPreset` 追加静态方法：

```java
public static BgPreset defaultFor(boolean night) {
    return night ? INK : CREAM;
}
```

`AccentStore` 里把 `KEY_BG` 换成两把键，并追加包内可见的 `bgKey`：

```java
private static final String KEY_BG_DAY = "bg_day";
private static final String KEY_BG_NIGHT = "bg_night";

public static String bgKey(boolean night) {
    return night ? KEY_BG_NIGHT : KEY_BG_DAY;
}
```

- [ ] **Step 4: 运行确认通过**

Run: `cmd /c gradlew.bat :app:testDebugUnitTest --tests "com.wumin.wuminpy.theme.BgPresetModeTest"`
Expected: PASS（2 个用例）。

- [ ] **Step 5: 改读写并加迁移**

```java
@NonNull
public static BgPreset getBg(Context context, boolean night) {
    SharedPreferences p = prefs(context);
    String key = bgKey(night);
    if (!p.contains(key) && p.contains("bg")) {
        migrateLegacyBg(p);
    }
    return BgPreset.fromId(p.getString(key, BgPreset.defaultFor(night).id()));
}

public static void setBg(Context context, boolean night, @NonNull BgPreset preset) {
    prefs(context).edit().putString(bgKey(night), preset.id()).apply();
}

/** 旧版只有一个全局 bg 键：升级后按当前值写满日夜两份并删旧键。 */
private static void migrateLegacyBg(@NonNull SharedPreferences p) {
    String legacy = p.getString("bg", null);
    BgPreset v = BgPreset.fromId(legacy);
    p.edit()
        .putString(KEY_BG_DAY, v.id())
        .putString(KEY_BG_NIGHT, v.id())
        .remove("bg")
        .apply();
}
```

- [ ] **Step 6: 提交**

```bash
git add wuminpy/modules/base/ui-kit/src/main/java/com/wumin/core/ui/accent/AccentStore.java \
        wuminpy/modules/base/ui-kit/src/main/java/com/wumin/core/ui/accent/BgPreset.java \
        wuminpy/app/src/test/java/com/wumin/wuminpy/theme/BgPresetModeTest.java
git commit -m "feat(theme): 背景预设按日/夜分别存取并迁移旧 bg 键"
```

---

### Task 2: BaseHostActivity 用同一 night 判断取背景

**Files:**
- Modify: `wuminpy/modules/base/ui-kit/src/main/java/com/wumin/core/ui/BaseHostActivity.java`（`applyBgOverlay` / `applyAccentOverlay`）

**Interfaces:**
- Consumes: `AccentStore.getBg(Context, boolean)`、`AccentStore.get(Context, boolean)`（Task 1 产物）。
- Produces: `private boolean isNightMode()`（同一 Activity 内私有方法，供两个 overlay 方法共用）。

- [ ] **Step 1: 抽 `isNightMode()`，两处 overlay 共用**

```java
private boolean isNightMode() {
    return (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
            == Configuration.UI_MODE_NIGHT_YES;
}

private void applyBgOverlay() {
    getTheme().applyStyle(AccentStore.getBg(this, isNightMode()).overlayRes(), true);
}

private void applyAccentOverlay() {
    getTheme().applyStyle(AccentStore.get(this, isNightMode()).overlayRes(), true);
}
```

- [ ] **Step 2: 编译确认没有别的调用点漏改**

Run: `cmd /c gradlew.bat :app:assembleDebug`
Expected: BUILD SUCCESSFUL。若报 `getBg(Context)` 找不到调用者，说明还有别的模块在用旧签名——一起改成带 `night` 的重载。

- [ ] **Step 3: 提交**

```bash
git add wuminpy/modules/base/ui-kit/src/main/java/com/wumin/core/ui/BaseHostActivity.java
git commit -m "refactor(ui): 背景与主色 overlay 共用同一个 night 判断"
```

---

### Task 3: 「配色方案」页背景拆成日/夜两段

**Files:**
- Modify: `wuminpy/app/src/main/res/layout/activity_accent_presets.xml`（把 `list_bg` 改成 `list_bg_day` + `list_bg_night`，各带一个小标题）
- Modify: `wuminpy/app/src/main/res/values/strings_accent_page.xml`（新增两段标题）
- Modify: `wuminpy/app/src/main/java/com/wumin/wuminpy/ui/AccentPresetsActivity.java`（`bindBg` → `bindBg(list, night)`）

**Interfaces:**
- Consumes: `AccentStore.getBg(Context, boolean)`、`AccentStore.setBg(Context, boolean, BgPreset)`、`BgPreset.defaultFor(boolean)`。
- Produces: 布局 id `list_bg_day`、`list_bg_night`；字符串 `bg_section_day`、`bg_section_night`。

- [ ] **Step 1: 布局与文案**

`activity_accent_presets.xml` 里把原 `list_bg` 那一段复制成两段，标题分别为 `@string/bg_section_day`、`@string/bg_section_night`，列表 id 相应改为 `list_bg_day`、`list_bg_night`（样式沿用原 `list_bg` 的 `layout_width/height/LinearLayoutManager` 配置）。

`strings_accent_page.xml`：

```xml
<string name="bg_section_day">日间背景</string>
<string name="bg_section_night">夜间背景</string>
```

- [ ] **Step 2: 改 Activity**

```java
private void bindBg(RecyclerView list, boolean night) {
    BgPreset current = AccentStore.getBg(this, night);
    list.setAdapter(new BgSwatchAdapter(
            java.util.Arrays.asList(BgPreset.values()),
            current,
            bg -> {
                AccentStore.setBg(this, night, bg);
                ThemeReloader.recreateAll();
            }));
}
```

`onCreate` 里：

```java
bindBg(findViewById(R.id.list_bg_day), false);
bindBg(findViewById(R.id.list_bg_night), true);
```

- [ ] **Step 3: 编译**

Run: `cmd /c gradlew.bat :app:assembleDebug`
Expected: BUILD SUCCESSFUL。

- [ ] **Step 4: 删除 Task 1 留下的过渡重载**

`AccentPresetsActivity` 与 `BaseHostActivity` 都改完后，`AccentStore.getBg(Context)`、`setBg(Context,BgPreset)` 已无调用点：

```bash
grep -rn "AccentStore.getBg(\|AccentStore.setBg(" wuminpy --include=*.java --include=*.kt
```

Expected: 只剩带 `boolean` 的调用。然后把这两个 `@Deprecated` 重载从 `AccentStore.java` 删除（连同其上的 `shortcut:` 注释），再 `cmd /c gradlew.bat :app:assembleDebug` 确认无人引用。

- [ ] **Step 5: 提交**

```bash
git add wuminpy/app/src/main/res/layout/activity_accent_presets.xml \
        wuminpy/app/src/main/res/values/strings_accent_page.xml \
        wuminpy/app/src/main/java/com/wumin/wuminpy/ui/AccentPresetsActivity.java
git commit -m "feat(theme): 配色页背景分日/夜两段各自保存"
```

- [ ] **Step 6: 提交删除重载**

```bash
git add wuminpy/modules/base/ui-kit/src/main/java/com/wumin/core/ui/accent/AccentStore.java
git commit -m "refactor(theme): 删除背景存取的单参数过渡重载"
```

---

### Task 4: 门禁与真机验证

**Files:**
- Modify: 无（只验证；若门禁报红，按报错改对应文件）

**Interfaces:**
- Consumes: Task 1–3 的产物。
- Produces: 验证结论与截图（`wuminpy/_archive/logs/`）。

- [ ] **Step 1: 可达成门禁**

Run: `cmd /c gradlew.bat checkNoHardcodedColors checkRuntimeModularization checkPageShell :app:testDebugUnitTest :app:assembleDebug`
Expected: BUILD SUCCESSFUL。

> 为什么不是 `gradlew check`：`compileReleaseJavaWithJavac` 在未含本改动的 HEAD 上也失败——6 个生成的
> `R.layout.*`（activity_ai_config / activity_code_log / activity_editor_code / activity_lsp_config /
> code_activity_crash_log / code_activity_history）在 release 变体没并进 app R。这是既存问题，单列后续任务，
> 不阻塞本次交付（详见 `.superpowers/sdd/bg-per-mode/task-4-report.md`）。

- [ ] **Step 2: 装机**

Run: `cmd /c gradlew.bat :app:assembleDebug` 然后 `adb -s 4306def2 install -r app\build\outputs\apk\debug\app-debug.apk`
Expected: `Success`。

- [ ] **Step 3: 行为验证（人为操作 + 截图）**

1. 日间进「配色方案」→ 选「薰衣草」→ 退出重进，日间仍是薰衣草。
2. 切夜间 → 选「墨黑」→ 退出重进：夜间墨黑，日间仍薰衣草。
3. 夜间逐档（cream/grey/lavender/ink/navy）各截一张，确认标题、卡片、边框同色系、文字可读。

- [ ] **Step 4: 提交验证产物（如需）**

```bash
git add wuminpy/_archive/logs/night-bg-*.png
git commit -m "test(theme): 夜间各背景档位截图验证"
```

---

## 收尾

- 设计文档 `docs/superpowers/specs/2026-12-12-bg-per-mode-design.md` 与计划一起提交。
- 若夜间某档仍出现文字与底色不配套，按设计文档第「为什么」一节的规则处理：把该处固定色资源改成主题属性，再补截图。
