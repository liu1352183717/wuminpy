# WuminPy 设计规范 v0.1

> 状态：草案（2026-12-11），基于真机截图审计 + 现有资源文件反推。
> 适用范围：`app` 模块的 XML 外壳（底部导航、抽屉、列表、设置、编辑器壳层）。
> 不适用：`codeeditor` 内部的 WebView 编辑器正文、`merminal` 终端渲染——它们有自己的视觉语言，本文只约束**外壳**与**入口**。
>
> 相关：[UI 性能优化（Python UI2 框架，另一回事）](ui-optimization-plan.md) · [代码审查标准](code-review-standard.md) · [模块地图](module-map.md)

---

## 0. 这份文档要解决的三件事

1. **把"每页重新画一遍"变成"从组件里拼"。** 现状 70 个 layout、`textAppearance` 使用 0 次、11 种字号、间距 12/10/14/18dp 混用。
2. **把重复信息删掉。** 一级页同时有 Toolbar 标题和页内大标题（AI工具 / 插件 / 引擎），首屏白扔约 100dp。
3. **把交互范式定死。** 同一件事三种做法：AI 工具用 Switch、插件用「激活」按钮、权限用 Switch 但实际是跳系统页。

三条不变量：

- **不换皮**：M3 语义 token + 日夜双套已经成立，只调值，不重画。
- **先修断裂**：编辑器白屏、顶栏 39dp 触控区、FAB 压行，这三项优先于一切视觉优化。
- **滚动迁移**：新页面必须用新组件；老页面改到哪迁到哪；不做一次性全量替换。

现状基线（真机 Redmi Note 7 Pro，1080×2340 / 440dpi ≈ 393×851dp）：

| 指标 | 现状 | 目标 |
|---|---|---|
| 字号种类 | 11 种（10/11/12/13/13.5/14/15/16/19/20/24） | 6 档 |
| 间距基数 | 12/10/14/18/9/3/2dp 混用 | 4·8·12·16·24·32 |
| 主色对比度（白字） | 3.6:1 ❌ | ≥4.5:1 |
| 错误色对比度（白字） | 3.9:1 ❌ | ≥4.5:1 |
| 列表行 trailing 动作 | 最多 2 个（▶ + ⋮） | 1 个 |
| 一级页标题 | Toolbar + 页内大标题重复 | 只保留一处 |
| 顶栏触控热区 | 约 39dp ❌ | ≥48dp |

---

## 1. 设计原则

1. **内容优先。** 这是开发工具，密度高于装饰。列表一行能放 7 行就别放 4 行；卡片是容器，不是展品。
2. **一屏一强调。** 强调色（橙/蓝）只允许出现在"图标底"或"状态"里，**不得与主色同权重并排**。当前紫 + 橙 + 蓝 + 粉四色竞争，收回到"紫 = 动作 / 橙 = 文件夹 / 蓝 = 脚本文件"三色语义即可，其余一律中性色。
3. **同类页面同骨。** 四个一级 tab 的顶部结构、行高、空态必须一致；不一致就是缺陷。
4. **可达性兜底。** 48dp 触控、4.5:1 正文对比度、加载态 / 空态 / 错误态三态齐全——这是硬门槛，不是"后续优化"。

---

## 2. 设计令牌（Token）

### 2.1 颜色

**不新增体系**，沿用现有三层映射：`?attr/colorXxx` → `@color/theme_*` → `@color/md_theme_{light,dark}_*`。
改动只发生在 `modules/base/host-config/src/main/res/values/colors.xml`（浅色）与 `values-night/colors.xml`（深色）。

#### 需要修正的两个值（浅色态）

| token | 现值 | 问题 | 建议值 | 改动后对比度 |
|---|---|---|---|---|
| `md_theme_light_primary` | `#8B7BA0` | 白字 **3.6:1**，按钮/Switch/FAB 上文字不达 AA | `#7A6795` | **5.0:1** ✅ |
| `md_theme_light_error` | `#BA6B6B` | 白字 **3.9:1** | `#A85454` | **5.2:1** ✅ |

只需改这两行，`theme_primary` / `theme_error` 是别名引用，全站按钮、开关、FAB、错误文案自动跟着变。
**深色态不用改**：`#A391C0` on `#2C1E3F` 实测 **5.4:1**，已达标。

其余验证过的组合（无需动）：

| 组合 | 对比度 | 结论 |
|---|---|---|
| `#49454F` on `#FEFCF8`（onSurfaceVariant） | 9.1:1 | ✅ |
| `#1E1C1A` on `#FEFCF8`（onSurface） | ~15:1 | ✅ |
| `#A391C0` on `#2C1E3F`（深色主色） | 5.4:1 | ✅ |
| 设置页输入框描边 on `#F7F2FA` | 约 1.2:1 | ❌ 见 §3.4 |

#### 语义色与用途约束

| 用途 | token | 说明 |
|---|---|---|
| 动作 | `colorPrimary` | 按钮、Switch 开启、FAB、选中态 |
| 危险 | `colorError` | 删除、退出、失败 |
| 文件夹 | 固定 `folder_icon_color` | 仅图标，不用于文字/按钮 |
| 脚本文件 | 固定 `file_icon_color`→蓝 | 仅图标 |
| 容器 | `theme_surface_container` / `_high` | 卡片、分组底 |
| 分隔 | `theme_outline_soft` | 1dp 分隔线 |

**禁止**：把统计数字染成绿/橙表达"正常/警告"。数字本身是中性信息，用 `onSurface`；真要表达状态，用 `StatusChip`（见 §3.5）。

#### 双源收敛（Phase 2，不在本版执行）

`app/src/main/res/values/colors.xml` 里的 `app_surface_container` / `app_surface_container_high` / `app_outline_variant` 与 `host-config` 的 `theme_*` 是两套并行的语义色。本版先不动，标注为"待收敛"，避免大 diff。新增颜色**只准**加在 `host-config`。

---

### 2.2 字号阶梯（6 档）

| 档位 | 字号 | 用途 | TextAppearance |
|---|---|---|---|
| Hero | 24sp | 仅二级详情页主标题（如"打包 APK"），一级页不用 | `TextAppearance.Wuminpy.Hero` |
| Title | 20sp | 页面标题 / 工具栏标题 / 区块大标题 | `TextAppearance.Wuminpy.Title` |
| ItemTitle | 17sp | 列表主标题、设置项名称 | `TextAppearance.Wuminpy.ItemTitle` |
| Body | 15sp | 正文、输入框内容 | `TextAppearance.Wuminpy.Body` |
| Caption | 13sp | 元信息、副标题、说明文字 | `TextAppearance.Wuminpy.Caption` |
| Label | 11sp | 标签、Chip、键盘辅助键 | `TextAppearance.Wuminpy.Label` |

行高：Hero/Title 1.25×，其余 1.4×。标题一律 `sans-serif-medium`（不要 `textStyle="bold"` 叠加，字重会跳）。

#### 存量映射（一次性机械替换，不逐个精调）

| 现有 | 归入 |
|---|---|
| 24sp / 22sp | Hero 24 |
| 20sp / 19sp / 18sp | Title 20 |
| 17sp / 16sp | ItemTitle 17 |
| 15sp / 14sp | Body 15 |
| 13.5sp / 13sp / 12sp | Caption 13 |
| 11sp / 10sp | Label 11 |

> 已知代价：12sp 存量 43 处、13sp 31 处，机械替换后正文会整体大 1sp，页面会略微变高。这是换取"6 档可维护"的代价，接受。

#### 落地位置

`modules/base/host-config/src/main/res/values/styles.xml`（新建）：

```xml
<resources xmlns:tools="http://schemas.android.com/tools">
    <style name="TextAppearance.Wuminpy.Hero" parent="TextAppearance.Material3.HeadlineSmall">
        <item name="android:textSize">24sp</item>
        <item name="android:fontFamily">sans-serif-medium</item>
        <item name="android:letterSpacing">0</item>
    </style>
    <style name="TextAppearance.Wuminpy.Title" parent="TextAppearance.Material3.TitleLarge">
        <item name="android:textSize">20sp</item>
        <item name="android:fontFamily">sans-serif-medium</item>
        <item name="android:letterSpacing">0</item>
    </style>
    <style name="TextAppearance.Wuminpy.ItemTitle" parent="TextAppearance.Material3.TitleMedium">
        <item name="android:textSize">17sp</item>
        <item name="android:fontFamily">sans-serif-medium</item>
        <item name="android:letterSpacing">0</item>
    </style>
    <style name="TextAppearance.Wuminpy.Body" parent="TextAppearance.Material3.BodyMedium">
        <item name="android:textSize">15sp</item>
    </style>
    <style name="TextAppearance.Wuminpy.Caption" parent="TextAppearance.Material3.BodySmall">
        <item name="android:textSize">13sp</item>
    </style>
    <style name="TextAppearance.Wuminpy.Label" parent="TextAppearance.Material3.LabelSmall">
        <item name="android:textSize">11sp</item>
        <item name="android:letterSpacing">0</item>
    </style>
</resources>
```

> `app/src/main/res/values/styles.xml` 现有的 `AppToolbarTitle` / `AppNavLabel` 保留为别名（父样式改指向新档位），避免一次性改所有引用。

---

### 2.3 间距（6 档）

| token | 值 | 用途 |
|---|---|---|
| `space_4` | 4dp | 图标内边距、极小间隙 |
| `space_8` | 8dp | 图标与文字、紧凑纵向 |
| `space_12` | 12dp | 卡片内边距（横向）、行内元素 |
| `space_16` | 16dp | 页面左右边距（唯一允许的页边距） |
| `space_24` | 24dp | 区块之间 |
| `space_32` | 32dp | 大区块、空态上下留白 |

规则：

- **页边距只用 16dp**。当前首页/例子/引擎是 16dp，AI 工具/插件/设置是 20dp——统一到 16。
- **卡片内边距 12dp（横）/ 10→12dp（纵）**，不要 2dp 这种"贴边微调"，需要紧凑就减内容。
- **列表行高**：单行 56dp，双行 72dp（当前约 70dp，基本可用，统一到 72）。
- 存量 2/3/5/6/9/10/14/18/20dp 一律就近映射：2·3·5→4，6·9→8，10→12，14·18→16，20→24。

`modules/base/host-config/src/main/res/values/dimens.xml`（新建）：

```xml
<resources>
    <dimen name="space_4">4dp</dimen>
    <dimen name="space_8">8dp</dimen>
    <dimen name="space_12">12dp</dimen>
    <dimen name="space_16">16dp</dimen>
    <dimen name="space_24">24dp</dimen>
    <dimen name="space_32">32dp</dimen>

    <dimen name="radius_8">8dp</dimen>
    <dimen name="radius_12">12dp</dimen>
    <dimen name="radius_16">16dp</dimen>
    <dimen name="radius_28">28dp</dimen>

    <dimen name="touch_min">48dp</dimen>
    <dimen name="row_single">56dp</dimen>
    <dimen name="row_double">72dp</dimen>
    <dimen name="toolbar_height">64dp</dimen>
</resources>
```

> 现有 `app/src/main/res/values/dimens.xml` 的 9 个条目（`fab_margin`、`fragment_horizontal_margin` 等）保留，其中 `fragment_horizontal_margin=16dp` 可直接换成 `@dimen/space_16`。

---

### 2.4 圆角 / 高度 / 图标 / 触控

| 项 | 规范 |
|---|---|
| 圆角 | 8dp（Chip、小标签）· 12dp（输入框、按钮）· 16dp（卡片）· 28dp（FAB、BottomSheet 顶部） |
| 高度 | 用色调分层，不用阴影：surface → surface_container → surface_container_high |
| 图标 | 24dp，线性，描边约 2px，单一描边色；**不再混用双色填充图标**做导航 |
| 触控 | 视觉可以 40dp，热区必须 ≥48dp（用 padding 撑，不用 scale） |
| 状态栏 | 沿用现有 `theme_light_status_bar` 逻辑，不改 |

> 当前导航图标是线性，文件夹图标是双色填充橙，两套权重并存。文件夹图标可以保留（有语义），但**底部导航与顶栏必须同一套线性图标**。

---

## 3. 组件库（8 个）

原则：组件放 `app` 模块的 `ui/component/`（自定义 View/组合），布局里以 `<include>` 或自定义 View 引用；样式放 `host-config`。
每个组件给出规格 + 状态 + 替换目标，避免"抽象了但没人用"。

### 3.1 ScreenHeader（页面头）

**解决**：一级页同时有 Toolbar 标题和页内大标题的重复。

**决策**（二选一，本文选 A）：
- **A. 保留页内 ScreenHeader，一级页 Toolbar 不显示文字标题**（首页保留品牌名 "WuminPy"）——信息量留得住（副标题 + 状态位），改动小。
- B. 保留 Toolbar 标题，删页内大标题——更省地方，但副标题没处放。

规格：高 72dp；左图标 28dp + 12dp 间距；标题 Title 20sp；副标题 Caption 13sp 单行省略；右侧可选 `StatusChip` 或一个动作。
**必须**：四个一级 tab 全部有（首页/例子当前没有）。

```xml
<LinearLayout
    android:layout_width="match_parent"
    android:layout_height="wrap_content"
    android:minHeight="72dp"
    android:gravity="center_vertical"
    android:orientation="horizontal"
    android:paddingStart="@dimen/space_16"
    android:paddingEnd="@dimen/space_16"
    android:paddingTop="@dimen/space_12"
    android:paddingBottom="@dimen/space_12">

    <ImageView
        android:layout_width="28dp"
        android:layout_height="28dp"
        android:contentDescription="@null"
        android:src="@drawable/ic_xxx"
        app:tint="?attr/colorPrimary" />

    <LinearLayout
        android:layout_width="0dp"
        android:layout_height="wrap_content"
        android:layout_marginStart="@dimen/space_12"
        android:layout_weight="1"
        android:orientation="vertical">

        <TextView
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:maxLines="1"
            android:ellipsize="end"
            android:text="@string/page_title"
            android:textAppearance="@style/TextAppearance.Wuminpy.Title"
            android:textColor="?attr/colorOnSurface" />

        <TextView
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:maxLines="1"
            android:ellipsize="end"
            android:text="@string/page_subtitle"
            android:textAppearance="@style/TextAppearance.Wuminpy.Caption"
            android:textColor="?attr/colorOnSurfaceVariant" />
    </LinearLayout>

    <!-- 可选的 StatusChip -->
</LinearLayout>
```

### 3.2 AppToolbar + ToolbarAction

**解决**：首页 4 个无标签图标不可发现；编辑器 10 个动作 39dp。

规则：
- 一级页 Toolbar：左侧导航图标，右侧**最多 3 个动作 + 1 个"更多"**；每个动作热区 ≥48dp。
- 二级页 Toolbar：返回 + 标题 + 最多 2 个动作。
- 动作必须有 `contentDescription`；只有图标没有标签的动作，图标必须是行业通用图形（终端 `>_`、日志、刷新）。

### 3.3 ListRow（列表行）★ 最高复用

**解决**：70 个布局里每一页手写一套行。spec：

| 变体 | 高 | 结构 |
|---|---|---|
| `single` | 56dp | 图标 24 + 标题 17 + 可选 trailing |
| `double` | 72dp | 图标 40（圆底）+ 标题 17 + 副标题 13 + trailing |
| `switch` | 56dp | 标题 17 + Switch（右侧，48dp 热区） |
| `chevron` | 56dp | 标题 17 + `>` |
| `action` | 56dp | 标题 17 + 文字按钮 |

铁律：
- **trailing 只允许一个**。文件行的 ▶ 与 ⋮ 二选一，另一个进长按菜单或行内"更多"。
- 标题 `maxLines=1` + `ellipsize=end`；副标题同样。长文件名截断是正常行为，但**不能让 trailing 挤压标题到不可读**（当前 `00_environment_diagnostics....` 就是反例）。
- 图标与文字间距 12dp；行左右 padding 16dp。

```xml
<!-- 双行 + 单一 trailing 的标准行 -->
<LinearLayout
    android:layout_width="match_parent"
    android:layout_height="@dimen/row_double"
    android:background="?attr/selectableItemBackground"
    android:clickable="true"
    android:focusable="true"
    android:gravity="center_vertical"
    android:orientation="horizontal"
    android:paddingStart="@dimen/space_16"
    android:paddingEnd="@dimen/space_16">

    <FrameLayout
        android:layout_width="40dp"
        android:layout_height="40dp"
        android:background="@drawable/bg_icon_circle">

        <ImageView
            android:layout_width="22dp"
            android:layout_height="22dp"
            android:layout_gravity="center"
            android:contentDescription="@null"
            android:src="@drawable/ic_file" />
    </FrameLayout>

    <LinearLayout
        android:layout_width="0dp"
        android:layout_height="wrap_content"
        android:layout_marginStart="@dimen/space_12"
        android:layout_weight="1"
        android:orientation="vertical">

        <TextView
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:ellipsize="end"
            android:maxLines="1"
            android:textAppearance="@style/TextAppearance.Wuminpy.ItemTitle"
            android:textColor="?attr/colorOnSurface" />

        <TextView
            android:layout_width="match_parent"
            android:layout_height="wrap_content"
            android:ellipsize="end"
            android:maxLines="1"
            android:textAppearance="@style/TextAppearance.Wuminpy.Caption"
            android:textColor="?attr/colorOnSurfaceVariant" />
    </LinearLayout>

    <ImageButton
        android:layout_width="@dimen/touch_min"
        android:layout_height="@dimen/touch_min"
        android:background="?attr/selectableItemBackgroundBorderless"
        android:contentDescription="@string/more"
        android:src="@drawable/ic_more"
        app:tint="?attr/colorOnSurfaceVariant" />
</LinearLayout>
```

### 3.4 SectionCard（分组卡片）

**解决**：设置页用 OutlinedBox 输入框（描边实测 2.31:1，低于 3:1）与其它页的白卡片风格打架。

规格：圆角 16dp，背景 `theme_surface_container`，内边距 12dp；组内行之间用 1dp `theme_outline_soft` 分隔，不画外框；输入框显式指定 `boxStrokeColor` 为 `theme_outline`（实测 3.01:1，见 §3.4 下方实测说明）。

### 3.5 StatusChip（状态标签）

**解决**：`即时生效`/`待机`/`本地APK`/`已加载` 四种写法各画一套。

规格：高 28dp，圆角 999dp，左右 padding 12dp，Label 11sp；三种语义：中性（surface_container_high + onSurfaceVariant）、成功（tertiaryContainer）、警告（errorContainer）。**Chip 不承载动作**，可点的场景一律用文字按钮。

### 3.6 StatTile（统计块）

**解决**：引擎页 0/0/5 三个数字分别紫/绿/橙。

规格：三等分，圆角 16dp，数字 Title 20sp 中性色，标签 Caption 13sp；整块可点（进对应列表）。颜色只允许"中性"或"主色"，不得用绿/橙表示状态。

### 3.7 EmptyState（空态）

**解决**：只有引擎页有；插件页下方 500dp 纯白。

规格：垂直居中，图标 64dp（中性描边）+ 标题 ItemTitle 17sp + 说明 Caption 13sp 居中（最多两行）+ 可选主按钮。**每个可能为空的列表都必须有**：插件、AI 工具（搜索无结果）、运行中脚本、历史记录、Git 变更。

### 3.8 BottomSheet（底部面板）

**解决**：文件抽屉里「Git 操作」浮层压住一行文件名。

规格：`BottomSheetDialogFragment`，圆角 28dp 顶部，拖柄 4dp，最大高度 85%；内容区自己滚动，**底部动作区固定且不覆盖内容**（用 `paddingBottom` 或 `nestedScroll`，不要靠叠一个卡片）。

---

## 4. 页面改造顺序

按"用户痛感 × 改动成本"排序。每波独立可交付、可验证、可回滚。

### Wave 0 — token 落地（0.5 天）

| 项 | 文件 |
|---|---|
| 改 2 个颜色值 | `modules/base/host-config/src/main/res/values/colors.xml` |
| 新增 6 字号样式 | `.../values/styles.xml`（新建） |
| 新增间距/圆角/行高 | `.../values/dimens.xml`（新建） |
| 旧样式改指父样式 | `app/src/main/res/values/styles.xml` |

验收：`:app:assembleDebug` 通过；全站按钮文字对比度 ≥4.5:1（截图抽查 3 个页面）；`grep -r "textSize" app/src/main/res/layout | wc -l` 不增加。

> **实施记录（2026-12-11，已完成）**
> 4 个文件改动落地；`:app:processDebugResources` 与 `:app:assembleDebug` 均 BUILD SUCCESSFUL（77MB debug APK）。
> 真机（Redmi Note 7 Pro）装包后逐像素核对：Switch 轨道 `#8B7BA0 → #7A6795`、退出图标 `#BA6B6B → #A85454`，两处均已生效。
> 可见副作用两处（有意为之）：工具栏标题字重 bold → medium；底部导航标签 12sp → 11sp。
> 截图：`_archive/ui-audit-20261211/20-home-after.png`、`21-ai-after.png`、`22-drawer-after.png`。

### Wave 1 — 编辑器断裂修复（1–2 天）★ 先做

| 项 | 说明 |
|---|---|
| 白屏定位 | 打开 1.4KB `.py` 正文空白（两次复现，≥6s）。先查 WebView 资源加载 / 文件读取，再谈样式 |
| 加载态 | WebView 首帧前显示骨架或"正在打开…" |
| 错误态 | 读文件失败要给出文件名 + 原因 + 重试 |
| 文件名 | Toolbar 或状态栏显示当前文件名（现在完全没有） |
| 顶栏拆分 | 10 个动作拆两行或收进「更多」，每项 ≥48dp |
| 键盘辅助键 | 符号条保持，但 Label 用 11sp，热区 48dp |

验收：`adb shell uiautomator dump` 检查顶栏每个可点节点 bounds ≥48dp；打开文件 ≤1s 可见正文；断网/权限异常时有错误提示。

> **实施记录（2026-12-11，部分完成）**
>
> **根因（已更正）**：真机上 WebView 的沙箱渲染进程 `sandboxed_process0` **偶发**启动失败
> （`ActivityManager: Failure starting process ... at android.os.Process.startWebView`），
> 一次失败后 WebView 不会自己重试，JS 永不执行 → 页面永久白屏。
> **不是设备不支持多进程**：同一台 Redmi Note 7 Pro 在 `cmd webviewupdate enable-multiprocess` 下可正常渲染，
> 且 AutoJs 等应用可用；反复 `install -r` + `force-stop` 后最容易触发。
>
> **已修**：
> - 自动重试：4s 未收到 `onEditorReady` → 自动 `reload` 一次（偶发失败自愈）；再 5s 仍失败才报错。
> - 错误态三件：说明 + 「重试」+「纯文本查看」（`activity_editor_code.xml` 的 `editorUnavailable`）。
> - 纯文本降级：不依赖 WebView，等宽、只读、可复制（`showPlainTextFallback`）。
> - 文件名：进入编辑器即刷新状态栏文件名（`updateTitle()` 前移）。
>
> **验证**：旧机（393dp）与新机（423dp）各装一次 debug 包；正常路径均直接渲染代码，看门狗不误报；
> 关闭多进程与开启多进程两种状态下各复测一次，均正常。
> 截图：`_archive/ui-audit-20261211/31-editor-guard.png`、`32-editor-plaintext.png`、`52-oldphone-autoretry.png`。
>
> **顶栏（另行落地，采用自适应而非滚动）**：`code_toolbar_button` 的 `iconSize` / `textSize` 改为 dimen，
> 按 `values(-sw360/400/480)` 分四档（14/16/17/18dp 图标、9/10/10.5/11sp 文字），10 个动作全部可见。
> 取舍：393dp 下每项约 45dp，仍略低于 48dp 热区——换取"控件不隐藏、不滚动"。
> 截图：`_archive/ui-audit-20261211/53-old-toolbar-adaptive.png`。

### Wave 2 — 一级四页外壳统一（3–5 天）

范围：`MainActivity` 外壳 + AI 工具 + 例子 + 插件 + 引擎四页。

| 动作 | 复用组件 |
|---|---|
| 一级页 Toolbar 去掉重复标题 | AppToolbar |
| 四页统一 ScreenHeader | ScreenHeader |
| 文件/AI 工具/插件列表换行组件 | ListRow |
| 插件页补空态、AI 工具补"搜索无结果" | EmptyState |
| 状态标签统一 | StatusChip |
| 引擎页统计块 | StatTile |
| FAB 与列表末行重叠 | 列表 `clipToPadding=false` + `paddingBottom=88dp` |

验收：四页截图并排，header 高度、行高、空态、Chip 一致；FAB 不再覆盖任何一行；列表行 trailing 只有 1 个。

> **实施记录（2026-12-11，第 1 切片完成：去重复页名）**
>
> 做了什么：AI 工具 / 插件 / 引擎三页的页头里，20sp 页名被删掉，只留一行 13sp 说明（`TextAppearance.Wuminpy.Caption`）。
> 页头内边距由 20/18/20/10dp 改为 `space_16 / space_12 / space_16 / space_8`，图标由 32dp+padding4 改为 24dp（视觉尺寸不变，少一层内边距）。
>
> 删的是哪一边：删页内那个，不删顶栏那个。理由——5 个一级页里只有这 3 页有页内大标题，
> 首页和例子本来就靠顶栏认路；把顶栏标题清空会让 2 个页面失去页面标识，反而更不一致。
> 所以顶栏 = 页面身份（唯一一处），页内 = 一句话说明 + 该页操作（导入/刷新、状态 Chip）。
>
> 效果：三页页头少一行、约 30dp 垂直空间；AI 工具页首屏多露出一行工具。文件：
> `fragment_ai_tools.xml`、`fragment_plugin.xml`、`fragment_scriptengine.xml`。
>
> 验证：`:app:assembleDebug` 通过；真机（Redmi Note 7 Pro）安装后逐页截图
> `_archive/ui-audit-20261211/61-cur-ai.png`（改前）、`62-ai-header.png`、`63-plugin-header.png`、`64-engine-header.png`（改后）。
>
> 未做（留给后续切片）：ListRow 行组件替换、插件页与 AI 工具搜索无结果空态、StatusChip 统一、引擎页 StatTile。
>
> **实施记录（2026-12-11，第 2 切片完成：ScreenHeader 收敛成 style）**
>
> 做法：没有用 `<include>`。`<include>` 不能给内部控件传参（三页的图标和文案各不相同），
> 要么退化成代码里 `findViewById` 逐页 set，要么就得复制三份 —— 都违背"只有一个来源"。
> 改用 **style**：`Widget.Wuminpy.ScreenHeader`（容器：横排、`center_vertical`、`space_16/12/16/8` 内边距）、
> `Widget.Wuminpy.ScreenHeaderIcon`（24dp）、`Widget.Wuminpy.ScreenHeaderDesc`（0dp + weight 1、`space_12` 左距、Caption 字号、`colorOnSurfaceVariant`）。
> 三页结构统一成 `[icon][desc weight=1][本页操作]`，并顺手删掉包着说明文字的那层空壳 LinearLayout。
>
> 踩到的坑：style 名里带点（`Widget.Wuminpy.ScreenHeader`）时 aapt 会把它当成隐式父样式去解析
> `Widget.Wuminpy`，直接 `resource style/Widget.Wuminpy not found`；必须显式写 `parent=""`。
>
> 顺带修正：插件页原来没有页头图标，与另两页不一致，补上 `nav_plugin`。
>
> 验证：`:app:assembleDebug` 通过；真机截图 `65-ai-header-style.png`、`66-plugin-header-style.png`、
> `67-engine-header-style.png`，与上一版 `62/63/64` 逐页对比，除插件页多出图标外视觉无变化 ——
> 说明这次是纯结构收敛，没顺手改外观。
>
> 仍未做：ListRow、空态、StatusChip、StatTile、FAB 压行。
>
> **实施记录（2026-12-11，第 3 切片完成：StatusChip 统一）**
>
> 动手前先量了一遍，结论推翻了原计划：`app_bg_badge_neutral` 在源码里共 11 处引用，
> 但**只有 4 处是真的标签**，其余 7 处是 40dp/72dp 图标容器、36dp 路径栏、
> 2 个 Spinner 背景、1 段提示文字底色。这张 drawable（8dp 圆角 + 1dp 描边）本质是
> **中性容器**，名字里的 `badge` 是误导。原计划的"11 处全收敛成 StatusChip"如果照做，
> 会把图标容器变成药丸标签 —— 所以只改真正是标签的 4 处。
>
> 顺带查出两个真 bug（不只是"不一致"）：
>
> | 问题 | 证据 | 后果 |
> |---|---|---|
> | 引擎状态与技能角标用 `shape="oval"` | `circle_green.xml` 等 | 「运行中」3 字、「插件活跃」4 字会被拉成不同曲率的椭圆，同一枚标签随文案变形 |
> | 这两处底色是硬编码 `#FF81C784` / 蓝 / 蓝灰 | 同上 | 不跟 `values-night` 变化；深色模式下近白的 `colorOnSurface` 文字压在浅绿底上，对比度不达标 |
>
> 落地：新增 `Widget.Wuminpy.StatusChip`（minHeight 28dp、左右 `space_12`、Label 11sp、
> 药丸 999dp），语义底走两张新 drawable —— `app_bg_chip_neutral`（`app_surface_container_high`，
> 该色有 night 覆盖）与 `app_bg_chip_active`（`?attr/colorTertiaryContainer`）。
>
> 一处有意偏离规格：规范写"高 28dp"，实现用 `minHeight=28dp` + 高度 `wrap_content`。
> 固定高度在系统字号放大时会把文字裁掉；`minHeight` 既守住视觉基准又不裁字。
>
> 分类 ≠ 状态：技能角标「内置/自定义」原来内置=蓝灰、自定义=绿，绿色没有语义依据
> （两种都只是分类）。改为统一中性，分类信息交给文字本身。引擎页的
> 「运行中/插件活跃」才是真状态，保留成功语义，且**背景与文字色必须成对改**
> （`applyStatusChip`，用 `MaterialColors.getColor` 取 `colorOnTertiaryContainer`）——
> 只换底色不换文字色正是原 `circle_green` 的病根。
>
> 验证时发现并修掉的一个连带问题：标签改成填充药丸后，插件列表行里的「本地APK」标签
> 和右边「激活」按钮（`TonalButton`，也是填充药丸）并排几乎一模一样，用户分不出哪个能点。
> 按本文 §3.5「Chip 不承载动作」把动作降级为 `TextButton`。截图 `73`（修前）与 `75`（修后）对比明显。
>
> 验证：
> - `:app:assembleDebug` 通过（exit 0）。
> - 真机截图：`71-chip-aitools.png`（即时生效）、`72-chip-skill.png`（内置角标，已由变形椭圆变规整药丸）、
>   `74-chip-engine.png`（待机）、`75-chip-plugin-textbtn.png`（标签 vs 文字动作）。
> - **未验证**：`app_bg_chip_active` 的实际渲染。两次尝试都没造出状态——
>   激活插件触发的是「插件签名不一致」安全拦截（属既有保护逻辑，未越过），
>   运行脚本后 `运行中` 仍为 0。该路径目前只有构建期证据：`?attr/colorTertiaryContainer`
>   与 `R.attr.colorOnTertiaryContainer` 均在编译期解析通过，但对比度未经肉眼确认。
>   下次有真实运行场景时需补一张截图。
>
> 顺带发现（未改）：AI 工具技能行里「内置」同时出现在角标和下面的元信息行（`📦 内置 | ...`），
> 同一行内重复表达一次；建议后续把元信息行里的 `内置/用户` 去掉。
>
> 仍未做：ListRow、空态、StatTile、FAB 压行。`app_bg_badge_neutral` 的更名（→ `app_bg_neutral_container`）
> 见第 7 切片（已单独提交）。
>
> **实施记录（2026-12-11，第 4 切片完成：引擎页 StatTile）**
>
> 问题：三块统计分别是紫（`colorPrimary`）、绿（`colorTertiary`）、橙（`orange_500`），
> 这正好撞上本文 §2.1 的禁令——"把统计数字染成绿/橙表达正常/警告"。实际上这三个数字
> 是"运行中 / 活跃插件 / 进程槽位"，彼此不是状态关系，颜色除了"让三块有点区别"没有别的用途，
> 而三块本来就有文字标签区分。真状态由旁边那枚 StatusChip 承担。
>
> 落地：新增 4 个 style 收掉三块重复结构 —— `Widget.Wuminpy.StatTile`（卡片：0dp/weight 1、
> `space_4` 外边距、圆角 `radius_16`、`app_surface_container` 底、`app_outline_variant` 描边）、
> `.StatTileContent`（内容列，`space_12` 内边距）、`.StatTileValue`（数字：Title 20sp、bold、
> `colorOnSurface`）、`.StatTileLabel`（标签：Caption 13sp、`colorOnSurfaceVariant`）。
> 另外把 `stats_row` 的 12/12/8dp 与「运行中的脚本」小标题的 20/8/20/6dp 归到 `space_*`，
> 小标题从 `textSize=13sp` 改指 `TextAppearance.Wuminpy.Caption`。
>
> 视觉变化：数字 24sp → 20sp、圆角 8dp → 16dp、标签 12sp → 13sp、数字一律深色。
> 三个魔数（24/12/8dp 圆角）换成 token 后，这块只剩一个来源。
>
> 未做：规范写"整块可点（进对应列表）"。三个 `card_*` 虽有 id，但代码里没有任何点击处理，
> 补跳转需要真实的列表目标页，本轮没有可验证的落点，故不实现——**统计块目前不可点**，
> 这不是回归，是原本就不可点、这次如实记下来。
>
> 验证：`:app:assembleDebug` 通过；真机截图 `80-stattile.png`（改后）与 `74-chip-engine.png`（改前）对比。
>
> 仍未做：ListRow、空态、FAB 压行、StatTile 整块可点。
>
> **实施记录（2026-12-11，第 5 切片完成：EmptyState）**
>
> 做了两件事：新建 AI 工具页的空态，和把引擎页那处手写的空态改成引用同一套 style。
>
> 新增 4 个 style：`Widget.Wuminpy.EmptyState`（容器：居中纵排、`space_24` 内边距、默认 gone）、
> `.EmptyStateIcon`（64dp、alpha 0.55、`android:tint` 跟随主题、`contentDescription=@null` 标装饰）、
> `.EmptyStateTitle`（ItemTitle 17sp、`colorOnSurface`）、`.EmptyStateDesc`（Caption 13sp、
> 居中、最多 2 行、`colorOnSurfaceVariant`）。另建 `ic_search_empty.xml`（放大镜矢量，
> 填充写白、颜色交给 tint，一张图同时适配明暗）。
>
> 空态文案分两种：带关键词 →「没有匹配的工具 / 换个关键词试试，或清空搜索框」；
> 空关键词 →「还没有任何工具 / 点右下角 + 新建工具或技能」。混成一句"暂无数据"
> 会让用户以为是功能坏了，而不是自己输的词没匹配上。四条文案按 §6 规则进 `strings.xml`。
>
> 为什么只做这两处：§3.7 要求"每个可能为空的列表都必须有"，但插件列表要触发空态
> 得先删掉用户的插件（会动数据），运行中脚本/历史/Git 变更同理。**能真机复现的才写**，
> 其余留给下一轮，不先摆一个没法验证的空壳进去。
>
> 验证：
> - `:app:assembleDebug` 通过。
> - `82-empty-search.png` / `83-empty-search-full.png`：搜索框输 `zzzzqx` → 空态出现
>   （图标 + 17sp 标题 + 13sp 说明，居中）；`84-search-cleared.png`：点 ✕ 清空 → 列表恢复，
>   说明 visible/gone 双向切换没有把 RecyclerView 留在错误状态。
> - `81-empty-engine.png`：引擎页空态迁到 style 后位置与结构不变（标题 16sp → 17sp）。
>
> 仍未做：ListRow、插件/历史/Git 空态、FAB 压行、StatTile 整块可点。
>
> **实施记录（2026-12-11，第 6 切片完成：ListRow 合并）**
>
> 先量后改，结果比预期干净：文件列表的行走 `BaseFileBrowserFragment`，
> 三个子类（首页 `TransformFragment`、例子 `SlideshowFragment`、reflow `ReflowFragment`）
> 各自 `getItemLayoutResId()` 返回自己的布局。三个布局的 **id 完全一致**
> （连 reflow 都照抄了 `image_view_item_transform` 这个名字），
> 而 `item_slideshow.xml` 与 `item_reflow.xml` **逐字节相同**，
> `item_transform.xml` 只是参数漂移：
>
> | 属性 | 首页 | 例子 / reflow |
> |---|---|---|
> | `minHeight` | 72dp | 76dp |
> | `cardCornerRadius` | 18dp | 8dp |
> | `cardElevation` | 1dp | 0dp |
> | `strokeColor` | `theme_outline_soft` | `app_outline_variant` |
> | 图标框 | 44dp（内 40dp） | 48dp（内 42dp） |
> | 标题 / 副标题 | 15sp / 12sp | 15sp / 12sp |
>
> 做法：新建唯一一份 `item_file_row.xml`，尺寸交给 9 个样式
> （`ListRow` 卡片、`ListRowContent` 内层、`ListRowIconFrame/Circle/Image`、
> `ListRowTextColumn`、`ListRowTitle`、`ListRowSubtitle`、`ListRowActionButton`），
> 三个子类改指同一布局，删掉 3 个旧布局与一个已无人引用的 dimen
> （`item_transform_image_length`，48dp，全工程 0 引用）。
> 净减约 240 行重复布局。
>
> 视觉变化（首页最明显，因为它原来是 15sp/18dp 的那一套）：标题 15→17sp 加粗、
> 副标题 12→13sp、圆角 18→16dp、描边色统一、行左内边距 12→16dp、
> 图标字形 22→24dp（`space_8` 内边距，正好对上规范的 24dp）、
> 行高以 `row_double`(72dp) 为准。
>
> **没做的事，以及为什么**：规范 §3.3 的铁律是"trailing 只允许一个"，
> 文件行的 ▶ 与 ⋮ 必须二选一。这条**做不了**——`grep -rn setOnLongClickListener`
> 在整个 `ui/` 下是 **0 处**，没有任何长按菜单；一旦删掉 ⋮，重命名/删除/分享入口
> 就全没了。所以两个按钮都保留，也因此按钮只能维持 38dp，低于 48dp 热区下限。
> 要修这条得先补长按菜单，那是行为改动，不在视觉切片里塞。
>
> 验证：
> - `:app:assembleDebug` 通过。
> - `85-listrow-home.png`（首页）、`86-listrow-examples.png`（例子）：两页渲染一致，
>   证明合并后的布局对两个页面都成立。
> - `87-listrow-menu.png`：点行尾 ⋮ 弹出「分享 / 删除」，说明 id 契约与点击绑定
>   在合并后仍然有效（这是本次最大的回归风险，已验证）。
> - reflow 页未逐个打开看，但它现在与例子页**是同一份布局文件**，
>   结构上不可能有差异，只剩数据不同。
>
> **实施记录（2026-12-11，第 7 切片完成：drawable 改名）**
>
> `app_bg_badge_neutral` → `app_bg_neutral_container`。纯重命名，**零视觉变化**，
> 单独一个提交，不掺任何尺寸或颜色改动——这样评审时可以只看 diff 是不是
> 1 个资源改名 + N 行引用，不必分辨视觉部分。
>
> 为什么值得单独做：这个名字是第 3 切片的全部麻烦来源。它叫 `badge`，
> 却只有 2/11 处当标签用，其余是图标容器、Spinner 背景、路径栏、提示文字底色。
> 留着它，下一个人（或模型）大概率还会照名字把它当角标继续加。
>
> 顺带把 `corners radius="8dp"` 改成 `@dimen/radius_8`，与 token 体系对齐。
>
> 验证：`:app:assembleDebug` 通过（证明 `@dimen/radius_8` 与全部 9 处新引用解析正常）；
> 真机打开「更多设置」页（这一页用到 3 处），`89-more-settings.png`——
> 三处图标容器外观与改名前一致。
>
> **实施记录（2026-12-11，第 8 切片完成：抽屉首屏与展开状态）**
>
> Wave 3 里「抽屉 28 项 → ≤10 项」这条，量完之后要分成两个问题看：
>
> 1. **总项数没变，也不需要变。** `DrawerMenuConfig.build()` 产出 28 个可操作项，
>    但它们分在 6 个可折叠分组里。抽屉的内容量不是问题。
> 2. **首屏被权限开关占满了，这才是问题。** 代码里写着
>    `: id == PARENT_PERMISSION;  // 首次启动默认展开「权限服务」`——
>    6 个权限开关摊在首屏，把「外观 / 开发者 / 工具 / 关于 / 更多设置」全推到屏幕外。
>
> 顺带查出一个真 bug：`setup()` 里 `isColdStart ? null : loadExpandedState()`
> 意味着**冷启动根本不读持久化**。`saveExpandedState()` 每次 onPause 都在老实保存，
> 但冷启动把结果丢掉、按默认重新展开。用户看到的是"我明明展开过，重启又变回去了"。
>
> 改动（3 处 + 1 个删除）：
> - `DrawerController.setup()`：删掉 `isColdStart ? null :` 分支，冷启动也读持久化。
> - `DrawerController.loadExpandedState()`：缺省值由 `id == PARENT_PERMISSION` 改为 `false`。
> - `DrawerMenuConfig.addParent()`：`expandedMap == null` 时同样按折叠处理，
>   避免调用方漏传就退回老行为。
> - 删掉 `menu/navigation_drawer.xml`。
>
> 那个 XML 值得单独说：它**零引用**（抽屉由代码构建 + 自定义适配器），
> 是抽屉重建前的遗留副本，里面有一整套 28 项菜单定义——也就是"28 项"的定义
> 在工程里存在两份，改死的那份不会有任何效果。但它同时是那批 id 的唯一声明处，
> 所以删它之前必须先把 id 迁到 `values/ids.xml`（该文件本来就存在，只登记了 4 个）。
> 这一步是"删了会编译失败"的典型，delete-then-fix 比"看它像死的就直接删"更安全。
>
> 验证（三步，都做了）：
> - `91-drawer-fresh.png`：清掉 `drawer_expanded_v2` 后冷启动，全部折叠，
>   首屏正好 7 个入口：权限服务 / 外观与通知 / 开发者调试 / 工具与组件 / 关于 / 更多设置 / 退出程序。
>   **首屏项数从"1 个父项 + 6 个权限开关"降到 7 个一行一个**，而没有任何入口被删。
> - `92-drawer-expanded.png`：手动展开「外观与通知」。
> - `93-drawer-restored.png`：HOME 让 onPause 保存 → `force-stop` → 冷启动 → 抽屉，
>   「外观与通知」仍展开、权限组仍折叠。修复前这两者会对调。
>   注意 `force-stop` 不走 onPause，所以必须先按 HOME 再杀进程，否则测的不是持久化。
>
> 仍然没做：合并/删除分组项。那需要你拍板"砍掉的项去哪"，
> 本轮只做了不删任何入口的那部分。
>
> **实施记录（2026-12-11，第 9 切片完成：设置页 SectionCard）**
>
> **先纠正本文自己写错的一个数**：§3.4 原话是"输入框描边在浅紫底上约 1.2:1，
> 几乎看不见"。实测（截图逐像素采样）是 **2.31:1**——方向没错（确实低于 3:1），
> 但 1.2 这个数把问题夸大了两倍。凭印象写下的数字会误导后来人的判断，已按实测改写。
>
> 同页面 5 张同角色卡片，参数是这样的：
>
> | 项 | 改造前 | 改造后 |
> |---|---|---|
> | 底色 | 3 张 `app_surface_container`（浅紫）+ 2 张 `colorSurface`（白） | 统一 `app_surface_container` |
> | 圆角 | 全部 8dp | `radius_16` |
> | 描边 / 高度 | `app_outline_variant` / 0dp | 不变 |
>
> 底色两套是最明显的问题：同一页、同一角色（Python / 日志 / 脚本路径 / MCP / 关于）
> 却有白卡和紫卡两种，看起来像两个体系。截图 `89` 里能直接看出「日志」那张是白的、
> 上面那张是紫的。
>
> 做法：新建 `Widget.Wuminpy.SectionCard`（5 张卡片共用，去掉每张的 5 行重复属性）
> 与 `Widget.Wuminpy.SectionInput`（继承 `OutlinedBox`，显式给 `boxStrokeColor`）。
>
> 为什么输入框要显式指定描边色：M2 的 `OutlinedBox` 默认描边由 `colorOnSurface`
> 压 alpha 派生，压在 `app_surface_container` 上实测 2.31:1。指定成 `theme_outline`
> (#7C7A80) 后：
>
> - 纯色理论值 **3.84:1**；
> - 实测（1dp 描边被抗锯齿稀释后取最深像素）**3.01:1**。
>
> 3.01 只是刚过 WCAG 1.4.11 的 3:1 线，**余量很小**，而且这个数依赖屏幕密度：
> 高 DPI 屏上线更实、接近理论值，低 DPI 会更糊。要更稳就得换更深的描边，
> 但那样输入框会显得很重，本轮没有为此新增颜色 token。
>
> 验证：
> - `:app:assembleDebug` 通过。
> - `94-settings-sectioncard.png`：5 张卡片底色统一、圆角 16dp、描边加粗可见；
>   与 `89-more-settings.png` 对比。
> - 像素采样：描边 `(164,161,165)` → `(143,140,145)`，对比度 2.32 → 3.01。
>
> 未验证：深色模式下的描边对比度（`theme_outline` 有 night 值，但没量）。
>
> **实施记录（2026-12-11，第 10 切片：深色模式验收）**
>
> 这轮不改代码，只补 §8 里一直欠着的那一条："改完需在真机切夜间截一次图"。
> 前 9 个切片全都在浅色下验过、深色一律没验，这本身是个风险敞口。
>
> 做法：抽屉 → 外观与通知 → 夜间模式，然后逐页截图（首页 / AI 工具 / 引擎 / 插件 / 更多设置），
> 并对关键元素做逐像素对比度测量：
>
> | 元素 | 深色实测 | 结论 |
> |---|---|---|
> | StatusChip 文字 / 底色 | `(202,196,208)` on `(48,45,54)` = **7.93:1** | 通过（≥4.5） |
> | StatTile 数字 / 卡片 | `(230,225,230)` on `(37,35,42)` = **12.03:1** | 通过 |
> | 输入框描边 | token `theme_outline` 深色 `#938F99`，对框内 `(21,20,24)` 理论 **5.81:1** | 通过（≥3） |
> | 首页 ListRow / 卡片 | 底色、文字、描边均随 night 值切换 | 视觉正常 |
>
> **这一轮我自己犯了个错，记下来**：第一次测深色输入框描边时得到 2.01:1，
> 我差点据此去"修"。复核发现——量的是**卡片描边** `#4B4652`，不是输入框描边：
> 两者在图里只差约 40px，我的扫描带打偏了一格。（真值 `#4B4652` = `(75,70,82)`，
> 与我测到的数一模一样，这就是线索。）
>
> 教训有两条，写下来免得下次重犯：
> 1. **逐像素测 1dp 细线不可靠**。1dp 在 440dpi 上只有约 2.75px，取极值很容易取到
>    抗锯齿的半覆盖像素，测出来的数会系统性偏低。所以浅色那条"实测 3.01:1"也偏低，
>    token 的理论值是 3.84。两个数都留着，但要分清哪个是哪种测法。**判断该用理论值 +
>    视觉确认，不要拿抗锯齿像素当判据。**
> 2. 页面里相邻 40px 的两个元素可能一个是控件边界、一个只是装饰边框，
>    量之前先确认坐标落在谁身上。
>
> 顺带记录一个**不要改**的东西：深色下卡片描边 `app_outline_variant` = `#4B4652`，
> 压在卡片底 `#232128` 上只有约 1.7:1。这是装饰性容器边框，卡片自身有与页面不同的
> 填充来区分层次，不属于 WCAG 1.4.11 管制的"控件边界"，不必拉到 3:1。
> 专门写在这里，防止以后有人（或模型）看到 1.7 就动手加粗。
>
> 验证完已把设备主题切回「跟随系统」。
>
> 结论：**深色模式没有需要修的缺陷**。前 9 个切片的颜色改动在深色下都成立。

### Wave 3 — 结构收敛（5–8 天）

| 项 | 说明 |
|---|---|
| 首页改「工作台」 | 最近打开 / 运行中 / 收藏；文件浏览降为二级入口（与"例子"合并为"文件"） |
| 抽屉瘦身 | 28 项 → ≤10 项，设置迁到独立「设置」页；分组：Python / 编辑器 / MCP / 权限 / 关于 |
| 权限前移 | 首次使用引导 + 用到时唤醒；抽屉不再把 6 个权限开关放首屏 |
| 设置页分组 | SectionCard；MCP Token 掩码显示 + 复制 |
| 文件抽屉 | BottomSheet 重做，修 Git 操作浮层压行 |

验收：抽屉项 ≤10；新用户首次进入 3 步内能跑通 hello world；设置页分组可折叠。

### Wave 4 — 二级页滚动迁移（持续）

打包 / 组件管理 / 信息页 / 文档 / 赞助 / Git 配置 / LSP 配置 / 历史 等，改到哪迁到哪，不排期。

### 不做的事

- 不迁 Compose（除已有 3 个文件，不扩大）。
- 不改 WebView 编辑器内部主题。
- 不动 `wumin_ui`（Python UI2 框架，另一套体系，见 [ui-optimization-plan.md](ui-optimization-plan.md)）。
- 不做一次性全量 layout 重写。

---

## 5. 交互范式（写死，避免再分叉）

| 场景 | 范式 |
|---|---|
| 立即生效的开/关 | `Switch`（行范式 `3.3 switch`） |
| 需要跳系统页 | 行尾 `›` + 文案"去设置"，**不要用 Switch** |
| 不可逆操作 | 二次确认，动词化按钮（"删除"不是"确定"） |
| 列表行点击 | 整行进详情 |
| 行内次要动作 | 只留 1 个；其余进长按菜单或 overflow |
| 顶部动作 | ≤3 个 + 1 个「更多」；纯图标必须有 `contentDescription` |
| 加载 | ≤300ms 不显示；>300ms 骨架屏；>2s 加进度文案 |
| 空 | 图标 + 标题 + 一句引导（+ 可选按钮） |
| 错误 | 说清"什么失败 + 为什么 + 怎么办"，不用"操作失败" |

---

## 6. 落地规则与评审清单

### 禁止清单

1. 禁止新增第 7 种字号 / 第 7 档间距。
2. 禁止在布局里写死 `12sp`、`20dp` 这类裸值（必须走 `@style` / `@dimen`）。
3. 禁止一个页面里出现两个同权重的强调色。
4. 禁止列表行放两个 trailing 动作。
5. 禁止可点元素热区 <48dp。
6. 禁止新增硬编码中文（进 `strings.xml`；存量 90 处随迁移处理）。
7. 禁止可空的列表没有空态。

### PR 评审 10 条

- [ ] 新增 UI 是否只用了 6 档字号 / 6 档间距？
- [ ] 新增颜色是否走 `?attr/colorXxx`，且没在 `app` 里加 token？
- [ ] 触控热区是否 ≥48dp？
- [ ] 列表行 trailing 是否 ≤1？
- [ ] 是否有加载/空/错误三态？
- [ ] 文案是否进 `strings.xml` 且有 `contentDescription`？
- [ ] 等级页标题是否只出现一次？
- [ ] 暗色态是否验证过（至少截图一次）？
- [ ] 是否复用了 §3 的组件而不是新写一套？
- [ ] 对比度是否 ≥4.5:1？

### Token 命名约定

| 类型 | 前缀 | 例 |
|---|---|---|
| 颜色（跨模块） | `theme_` | `theme_primary` |
| 尺寸 | `space_` / `radius_` / `row_` | `space_16` |
| 文字样式 | `TextAppearance.Wuminpy.*` | `TextAppearance.Wuminpy.Title` |
| 组件布局 | `view_` | `view_list_row.xml` |
| 组件样式 | `Widget.Wuminpy.*` | `Widget.Wuminpy.ListRow` |

---

## 7. 与现有文档的边界

- [ui-optimization-plan.md](ui-optimization-plan.md)：讲的是 **Python `wumin_ui` 框架**的挂载性能（TextView 首次布局 3.4ms、列表虚拟化），不是 App 外壳视觉。两者不冲突，别互相引用当依据。
- [ui2-custom-controls.md](ui2-custom-controls.md)：Python 侧自定义原生控件的 API，与本文的 `app` 外壳组件无关。
- [code-review-standard.md](code-review-standard.md)：本文的 §6 应并入其审查项（下一版合并）。

---

## 8. 本版未覆盖

- 动效（页面转场、列表增删、Switch 反馈）：等结构稳定后再定。
- 大屏/折叠屏适配（当前 393dp 单栏）：骨架里预留 `sw600dp` 分支，不实现。
- 国际化：文案收敛后再评估，当前 `strings.xml` 仅 33 条。
- 深色模式真机验收：本版颜色按 token 推算，改完需在真机切夜间截一次图。

---

## 附录：审计证据

真机截图目录：`_archive/ui-audit-20261211/`（15 张，Redmi Note 7 Pro / 1080×2340）

| 文件 | 内容 | 对应问题 |
|---|---|---|
| `01-home.png` | 首页（实为文件列表） | IA 冗余、FAB 压行 |
| `02-ai-tools.png` | AI 工具 | 标题重复、行内挤压 |
| `03-examples.png`、`10-example-basic.png` | 例子 / 文件列表 | 与首页同构 |
| `04-plugin.png` | 插件 | 无空态、开启范式不一 |
| `05-engine.png` | 引擎 | 空态范例、数字配色无语义 |
| `06-drawer.png` | 抽屉 | 28 项、权限首屏 |
| `07-more-settings.png` | 更多设置 | 输入框描边、Token 明文 |
| `12/13/14-editor*.png` | 编辑器（白屏） | P0 断裂、顶栏 39dp |
| `15-editor-file-menu.png` | 文件抽屉 | Git 操作浮层压行 |
