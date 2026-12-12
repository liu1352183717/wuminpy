# 文件列表图标改线性风格（方案 A）实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 把文件列表行的「饱和色实心圆 + 纯白图标」换成「36dp 主色描边方块 + 18dp 线性图标」，与玻璃卡片同一套色系。

**Architecture:** 图标映射收敛到 `FileTypeStyle`（只留 label + iconRes），容器在 `BaseFileBrowserFragment.ViewHolder.bind()` 里用 `GradientDrawable` 按 accent 现场构建，4 个新线性矢量承担图形语义；样式表只改尺寸。

**Tech Stack:** Android Views（MaterialCardView + ImageView + 矢量 drawable）、JUnit4 单测、Gradle。

**Spec:** `wuminpy/docs/superpowers/specs/2026-12-11-list-icon-linear-design.md`

## Global Constraints

- 不改 `item_file_row.xml` 里任何 id（`BaseFileBrowserFragment.ViewHolder` 的契约）。
- 不改行卡片本身（`Widget.Wuminpy.ListRow` 的卡片色/圆角/描边/高度）。
- 不改 `▶`（`button_item_run`）/`⋮`（`button_item_settings`）的尺寸与位置。
- 不动首页/例子/reflow 三个 Fragment：它们共用同一布局，自动生效。
- 容器尺寸 36dp、圆角 10dp、填充 accent 8%（`0x14`）、描边 1dp accent 24%（`0x3D`）、图标 18dp、矢量线宽 1.75。
- 项目行（`isProjectItem`）accent 固定 `0xFF2E7D32`，其余用 `?attr/colorPrimary`。
- 副标题类型文案全部保留（"Python 脚本"、"文档"、"JSON 数据"…）。

## Review Focus

- 深浅色主题下描边/填充是否都可见（accent 解析失败时会退化成不可见容器）。
- `RecyclerView` 复用时 `GradientDrawable` 是否被旧行残留（每行独立绘制则无状态共享）。
- 18dp 内 1.75 线宽的 folder 轮廓是否糊成一团（真机小屏最可能出问题的一条）。
- 无扩展名文件与目录中带点的名字（如 `auto_tests.v2`）是否被误判成代码文件。

---

### Task 1: `FileTypeStyle` 收敛为 label + iconRes（TDD）

**Files:**
- Create: `wuminpy/app/src/test/java/com/wumin/wuminpy/ui/FileTypeStyleTest.java`
- Modify: `wuminpy/app/src/main/java/com/wumin/wuminpy/ui/FileTypeStyle.java`

**Interfaces:**
- Consumes: 无。
- Produces: `FileTypeStyle.Style` 仅剩 `public final String label; public final int iconRes;`；`public static Style of(String name, boolean isDirectory)`；`Style` 不再有 `bgColor` / `iconColor`。

- [ ] **Step 1: 写失败单测**

```java
package com.wumin.wuminpy.ui;

import static org.junit.Assert.assertEquals;

import com.wumin.wuminpy.R;

import org.junit.Test;

public class FileTypeStyleTest {

    @Test public void directory_uses_folder_icon() {
        FileTypeStyle.Style s = FileTypeStyle.of("auto_tests", true);
        assertEquals(R.drawable.ic_folder_line, s.iconRes);
        assertEquals("文件夹", s.label);
    }

    @Test public void ui_py_wins_over_py() {
        FileTypeStyle.Style s = FileTypeStyle.of("perf_target.ui.py", false);
        assertEquals(R.drawable.ic_file_code, s.iconRes);
        assertEquals("UI 脚本", s.label);
    }

    @Test public void python_script_is_code_icon() {
        assertEquals(R.drawable.ic_file_code, FileTypeStyle.of("_sweep.py", false).iconRes);
        assertEquals("Python 脚本", FileTypeStyle.of("_sweep.py", false).label);
    }

    @Test public void markdown_is_text_icon() {
        FileTypeStyle.Style s = FileTypeStyle.of("README.md", false);
        assertEquals(R.drawable.ic_file_text, s.iconRes);
        assertEquals("文档", s.label);
    }

    @Test public void java_is_code_icon() {
        assertEquals(R.drawable.ic_file_code, FileTypeStyle.of("MainActivity.java", false).iconRes);
    }

    @Test public void image_and_json_fall_back_to_generic_icon() {
        assertEquals(R.drawable.ic_file, FileTypeStyle.of("cover.jpg", false).iconRes);
        assertEquals("图片", FileTypeStyle.of("cover.jpg", false).label);
        assertEquals(R.drawable.ic_file, FileTypeStyle.of("adapt_test.json", false).iconRes);
        assertEquals("JSON 数据", FileTypeStyle.of("adapt_test.json", false).label);
    }

    @Test public void no_extension_is_generic() {
        assertEquals(R.drawable.ic_file, FileTypeStyle.of("Makefile", false).iconRes);
        assertEquals("文件", FileTypeStyle.of("Makefile", false).label);
    }
}
```

- [ ] **Step 2: 跑测试确认失败**

Run: `gradlew --offline :app:testDebugUnitTest --tests "com.wumin.wuminpy.ui.FileTypeStyleTest"`
Expected: 编译失败（`R.drawable.ic_folder_line` / `ic_file_code` / `ic_file_text` 尚不存在，`Style.label` 之外无断言问题）

- [ ] **Step 3: 建 4 个新矢量资源**

`ic_folder_line.xml`：

```xml
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp" android:height="24dp"
    android:viewportWidth="24" android:viewportHeight="24">
    <path android:fillColor="#00000000" android:strokeColor="#FF000000"
        android:strokeWidth="1.75" android:strokeLineCap="round" android:strokeLineJoin="round"
        android:pathData="M3,7.5 A1.5,1.5 0 0 1 4.5,6 h4 l2,2.5 h9 A1.5,1.5 0 0 1 21,10 v8.5 A1.5,1.5 0 0 1 19.5,20 h-15 A1.5,1.5 0 0 1 3,18.5 z" />
</vector>
```

`ic_file_code.xml`：页面轮廓 `M14,3 v5 h5` + `M19,8 v11 a2,2 0 0 1 -2,2 H7 a2,2 0 0 1 -2,-2 V5 a2,2 0 0 1 2,-2 h7 z` + 代码符号 `M10,13 l-2,2 2,2 M14,13 l2,2 -2,2`。

`ic_file_text.xml`：同样页面轮廓 + 三行 `M8,9 h8 M8,12.5 h8 M8,16 h5`。

`ic_file.xml`：仅页面轮廓 `M14,3 v5 h5 M19,8 v11 a2,2 0 0 1 -2,2 H7 a2,2 0 0 1 -2,-2 V5 a2,2 0 0 1 2,-2 h7 z`。

三者的 path 属性与 `ic_folder_line` 一致（`fillColor="#00000000"`、`strokeColor="#FF000000"`、`strokeWidth="1.75"`、round cap/join）。

- [ ] **Step 4: 改 `FileTypeStyle`**

`Style` 只保留 `label`/`iconRes` 两个字段与其构造器。`of(String, boolean)` 保留全部既有 label 文案，图标按以下 4 条规则：

| 条件 | label | iconRes |
| --- | --- | --- |
| `isDirectory` | `文件夹` | `ic_folder_line` |
| `.ui.py` | `UI 脚本` | `ic_file_code` |
| `.py` | `Python 脚本` | `ic_file_code` |
| `.md/.txt/.log/.rst` | `文档` | `ic_file_text` |
| `.json/.jsonl` | `JSON 数据` | `ic_file` |
| `.csv/.tsv` | `表格数据` | `ic_file` |
| `.xml/.yml/.yaml/.ini/.cfg/.toml/.properties/.gradle/.conf` | `配置` | `ic_file` |
| `.java/.kt/.c/.cpp/.h/.hpp/.js/.ts/.html/.css/.sh/.bat/.sql/.rs/.go` | `代码` | `ic_file_code` |
| `.png/.jpg/.jpeg/.webp/.gif/.bmp/.svg/.ico` | `图片` | `ic_file` |
| `.mp3/.wav/.ogg/.m4a/.flac/.aac` | `音频` | `ic_file` |
| `.mp4/.mkv/.avi/.mov/.webm/.3gp` | `视频` | `ic_file` |
| `.zip/.tar/.gz/.7z/.rar/.xz/.bz2` | `压缩包` | `ic_file` |
| `.apk` | `安装包` | `ic_file` |
| `.pdf` | `PDF` | `ic_file` |
| 其余 | `文件` | `ic_file` |

- [ ] **Step 5: 跑测试确认通过**

Run: `gradlew --offline :app:testDebugUnitTest --tests "com.wumin.wuminpy.ui.FileTypeStyleTest"`
Expected: PASS（7 tests）

- [ ] **Step 6: 提交**

```bash
git add wuminpy/app/src/main/java/com/wumin/wuminpy/ui/FileTypeStyle.java wuminpy/app/src/test/java/com/wumin/wuminpy/ui/FileTypeStyleTest.java wuminpy/app/src/main/res/drawable/ic_folder_line.xml wuminpy/app/src/main/res/drawable/ic_file_code.xml wuminpy/app/src/main/res/drawable/ic_file_text.xml wuminpy/app/src/main/res/drawable/ic_file.xml
git commit -m "refactor(ui): 文件类型图标收敛为 4 个线性图形"
```

### Task 2: 样式与布局尺寸对齐新容器

**Files:**
- Modify: `wuminpy/app/src/main/res/values/styles.xml`（`ListRowIconFrame`、`ListRowIconCircle`、`ListRowIconImage`）
- Modify: `wuminpy/app/src/main/res/layout/item_file_row.xml`

**Interfaces:**
- Consumes: Task 1 的 4 个 drawable。
- Produces: 布局里 `image_view_item_transform` 不再有 `app:tint`，`icon_background` 仍是普通 `View`（底色由代码画）。

- [ ] **Step 1: 改样式**

`ListRowIconFrame` 与 `ListRowIconCircle`：`layout_width/height` 40dp → `36dp`。`ListRowIconImage`：40dp → 36dp、`padding` 8dp → 9dp。

- [ ] **Step 2: 改布局**

删除 `app:tint="#FFFFFF"`；`tools:src` 从 `@drawable/ic_folder` 改为 `@drawable/ic_folder_line`。其余不动（包括 `tools:ignore="ResourceName"`）。

- [ ] **Step 3: 确认无其它引用旧图标命名**

Run: `rg -n "ic_folder\b" wuminpy/app/src/main --glob '!**/build/**'`
Expected: 只剩 `FileTypeStyle` 之外的无关引用（抽屉/工具栏用 `ic_folder` 属正常，不动）

### Task 3: `ViewHolder.bind()` 换成 accent 容器

**Files:**
- Modify: `wuminpy/app/src/main/java/com/wumin/wuminpy/ui/BaseFileBrowserFragment.java`（`ViewHolder.bind(FileItem)` 内 icon/bg 段）

**Interfaces:**
- Consumes: Task 1 的 `FileTypeStyle.Style(label, iconRes)`。
- Produces: `private static GradientDrawable iconContainer(Context ctx, int accent)`（`ViewHolder` 内静态方法或外层私有静态方法，实现自选位置）。

- [ ] **Step 1: 写容器构建与着色**

替换现有的：

```java
icon.setImageResource(style.iconRes);
icon.setColorFilter(style.iconColor);
View bg = itemView.findViewById(R.id.icon_background);
if (bg != null) { ... circle_bluegray + tint ... }
```

为：

```java
int accent = isProject
        ? 0xFF2E7D32
        : resolveColor(com.google.android.material.R.attr.colorPrimary, /*fallback*/ 0xFF6C5CA8);
icon.setImageResource(style.iconRes);
icon.setColorFilter(accent);
View bg = itemView.findViewById(R.id.icon_background);
if (bg != null) bg.setBackground(iconContainer(itemView.getContext(), accent));
```

`resolveColor` 用 `TypedValue` + `theme.resolveAttribute` 解析 `com.google.android.material.R.attr.colorPrimary`（M3 主题里 `colorPrimary` 在该库里；解析不到时用 `0xFF6C5CA8` 兜底）。

`iconContainer`：`new GradientDrawable()`，`setCornerRadius(dp(10))`、`setColor((accent & 0x00FFFFFF) | 0x14000000)`、`setStroke(dp(1), (accent & 0x00FFFFFF) | 0x3D000000)`。

- [ ] **Step 2: 检查未用到的旧代码**

Run: `rg -n "style\.bgColor|style\.iconColor|circle_bluegray" wuminpy/app/src/main --glob '!**/build/**'`
Expected: 0 命中（`circle_bluegray.xml` 若无其它引用，可留作他用，不删）

- [ ] **Step 3: 提交**

```bash
git add wuminpy/app/src/main/java/com/wumin/wuminpy/ui/BaseFileBrowserFragment.java wuminpy/app/src/main/res/values/styles.xml wuminpy/app/src/main/res/layout/item_file_row.xml
git commit -m "feat(ui): 文件列表图标改为主色描边容器 + 线性图标"
```

### Task 4: 构建、装机、截图回填

**Files:**
- Modify: `wuminpy/docs/superpowers/specs/2026-12-11-list-icon-linear-design.md`（末尾追加验证记录）

**Interfaces:**
- Consumes: Task 1–3 全部产物。
- Produces: 设计文档里的验证记录（命令 + 输出摘要 + 截图路径）。

- [ ] **Step 1: 全量验证**

Run: `gradlew --offline :app:testDebugUnitTest :app:assembleDebug`
Expected: `BUILD SUCCESSFUL`，EXIT=0；`FileTypeStyleTest` 全绿

- [ ] **Step 2: 装机冒烟**

Run: `adb install -r wuminpy/app/build/outputs/apk/debug/app-debug.apk`；`adb shell am start -W -n com.wumin.wuminpy/.MainActivity`；`adb shell logcat -d -t 400 | rg "FATAL|AndroidRuntime"`
Expected: `Success`；`Status: ok`；无 FATAL 输出

- [ ] **Step 3: 截图**

首页一张、点「例子」再一张，存 `wuminpy/_archive/logs/icon-linear-home.png` 与 `icon-linear-example.png`。

- [ ] **Step 4: 回填设计文档并提交**

在设计文档末尾加「验证记录」小节（命令、结论、截图路径、发现的偏差）。然后 `git add` 该文档并提交 `docs: 记录线性图标改造的验证结果`。

## Self-Review

- Spec 覆盖：容器尺寸/颜色/圆角、4 图标映射、项目绿色例外、文案保留、不改 id/按钮/卡片 —— Task 2/3 逐条对应；验证小节 → Task 4。
- 类型一致：`Style` 只剩 `label`/`iconRes`，Task 3 只用这两个；`resolveColor`/`iconContainer` 仅在 Task 3 内部使用，不跨任务。
- Review Focus 的 4 条：主题色解析（Task 3 Step 2 的 fallback + Task 4 深浅色截图）、RecyclerView 复用（容器每行新建，无共享）、18dp 线宽糊（Task 4 人工看图）、误判（Task 1 的 `.ui.py` 优先与无扩展名用例）。
- 比例：4 个任务、无大段代码转写。
## 执行记录（2026-12-11）
- 任务 1-3 合并一次提交：FileTypeStyle 收敛为 (label, iconRes)，新增 4 个 24dp/1.75 线性图标；ListRowIcon 36dp、GradientDrawable 描边容器按 accent 现画。
- 验证：FileTypeStyleTest 7/7 通过（先红后绿，红=资源缺失编译失败）；assembleDebug 成功；真机安装首启截图 _archive/logs/icon-linear-home.png、icon-linear-files.png。
- 审查（独立 subagent）判「修后合入」，已修：accent 由 colorAccent 改 androidx.appcompat.R.attr.colorPrimary（原值实为 colorSecondary，对比度 2.98:1）；共享 ic_file 复原，列表改用新增 ic_file_line；描边 0x40→0x3D、填充/描边抽常量；bg/accent 提到 ViewHolder 构造器缓存；项目行改用 @color/project_accent（含 values-night）；FileTypeStyle 补 Locale.ROOT + null 守卫；测试 7→10 条（补 label、大写扩展名、null）。剩余已知：深色主题对比度未真机验证。
