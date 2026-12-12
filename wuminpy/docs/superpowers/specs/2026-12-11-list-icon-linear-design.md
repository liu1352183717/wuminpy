# 文件列表图标改为线性风格（方案 A）— 设计

日期：2026-12-11
状态：已实施（2026-12-11，commit 162de56 + 审查修复 f99fb40）

## 意图与缘由

文件列表（首页 / 例子 / reflow 三页共用 `item_file_row.xml`）现在的图标是「饱和色实心圆 + 纯白粗块 glyph」：
`FileTypeStyle` 按扩展名给 12 种底色（`0xFFFFE0B2`、`0xFFBBDEFB`…），`circle_bluegray` 被 tint 成这些颜色，
图标再被 `setColorFilter` 成对应的深色号；`ic_folder` 还是 1024 视口、描边加填充的老式图标。

这套做法有两个副作用：

1. 和 `host-config` 里新做的玻璃效果（`effect_glass_surface/container/outline`）不是一套语言 —— 行卡片已经半透明了，
   左边再压一个高饱和色块，整行的重量全落在图标上。
2. 12 种底色彼此没有层级关系，只是「颜色不同」，读者要记住颜色才能区分类型；而类型本来已经写在副标题里了
   （"Python 脚本 · 1.2 KB · 昨天"）。

用户看过三版并选了 A：线性图标 + 描边容器。

## 目标

- 图标区变成「浅主色描边容器 + 主色线性图标」，和玻璃卡片同一套色系，不再抢视线。
- 类型仍然可区分，但靠**图形形状**（文件夹 / 代码 / 文本 / 通用），不靠 12 种底色。
- 深浅色主题都跟随 `?attr/colorPrimary`，不需要为两种主题各维护一份颜色。
- 不改行结构、不改任何 id、不改点击/运行/更多菜单行为；例子页和 reflow 页因为共用同一布局自动一起变。

## 非目标

- 不做长按菜单（那是行为改动，`styles.xml` 里已注明要单独做）。
- 不动 `▶` / `⋮` 两个操作按钮的尺寸与位置。
- 不重做首页顶栏、底栏、抽屉。
- 不给「项目」行加新文案或新徽标。

## 方案（已选 A）

### 容器

36dp 圆角方块，圆角 10dp：

- 填充 `accent @ 8% alpha`（`0x14` 前缀）
- 描边 1dp `accent @ 24% alpha`（`0x3D` 前缀）
- 容器由 `ViewHolder.bind()` 里用 `GradientDrawable` 现场构建（3 行），不走 XML：`shape` 的 `fillColor`/`strokeColor`
  无法引用 attr，而代码里能直接拿到主题色，还顺带解决「项目行要绿色」这种单点例外。

### 图标

4 个新建 24dp 视口、`strokeWidth=1.75`、`fillColor=none` 的线性矢量：

| 资源 | 图形 | 命中规则 |
| --- | --- | --- |
| `ic_folder_line` | 文件夹轮廓 | 目录 |
| `ic_file_code` | 页面 + `<>` | `.py` `.ui.py` 及 java/kt/c/cpp/h/js/ts/html/css/sh/sql/rs/go |
| `ic_file_text` | 页面 + 三行 | `.md` `.txt` `.log` `.rst` |
| `ic_file` | 单页轮廓 | 其余（json/csv/图片/音视频/压缩包/apk/pdf/未知） |

图标 18dp、`colorFilter = accent`。副标题里的类型文案保留 —— 图形给形状，文字给精确类型，两者不重复。

### 配色

- 默认 accent = `?attr/colorPrimary`（主题里解析，日夜自动切换）。
- **唯一例外**：`WuminPy 项目` 行仍用绿色 accent（`0xFF2E7D32`）。理由是这类行本来就罕见、且副标题写着"WuminPy 项目"，
  绿色是既有心智，不在这次切片里拆掉。

### 改动面

| 文件 | 改动 |
| --- | --- |
| `app/src/main/res/values/styles.xml` | `ListRowIconFrame` / `ListRowIconCircle` 40dp → 36dp，`ListRowIconImage` padding 8 → 9dp |
| `app/src/main/res/layout/item_file_row.xml` | 去掉 `app:tint="#FFFFFF"`，`tools:src` 换新图标 |
| `app/src/main/java/com/wumin/wuminpy/ui/FileTypeStyle.java` | `Style` 去掉 `bgColor`/`iconColor`，只留 `label` + `iconRes`；12 种底色表塌成 4 条规则 |
| `app/src/main/java/com/wumin/wuminpy/ui/BaseFileBrowserFragment.java` | `bind()` 里把「circle 底色 + 图标色」换成「accent + 容器 GradientDrawable」 |
| `app/src/main/res/drawable/ic_folder_line.xml` 等 4 个 | 新增线性矢量 |
| `app/src/test/java/com/wumin/wuminpy/ui/FileTypeStyleTest.java` | 新增：扩展名 → 期望 iconRes / label 的单测（TDD 先红后绿） |

## 我做的判断（可推翻）

1. 容器用代码画而不是 XML drawable —— 避免为日夜各写一份描边/填充色资源，也让「项目绿色」这种例外不用再开一套 drawable。
2. 4 个图形而不是 12 个 —— 12 个线性图标在 18dp 里会互相长得一样，反而更难认。
3. 项目行保留绿色 —— 只此一处例外。
4. 类型文案保留在副标题 —— 不删，因为图标已不承担精确类型。

## 验证

1. 先写 `FileTypeStyleTest`：`foo.py`→`ic_file_code`，`a.md`→`ic_file_text`，`x.jpg`→`ic_file`，目录→`ic_folder_line`，`perf.ui.py` 优先于 `.py`。红 → 实现 → 绿。
2. `gradlew --offline :app:testDebugUnitTest :app:assembleDebug`（assemble 顺带跑 `checkBusinessLayerBoundary` 等门禁）。
3. `adb install -r` + 启动，截首页和「例子」页两张图，人工确认：图标不糊、深浅色都对、项目行仍然绿。
4. 结果与截图回填到本文件末尾。

## 实施回填（2026-12-11）

- accent 最终取 `androidx.appcompat.R.attr.colorPrimary`（经 MaterialColors.getColor）：`android:colorAccent` 在本主题链里等于 colorSecondary，取它会拿到灰紫 #9A8FAA（对比度 2.98:1），不是设计要的 #7A6795。
- 描边透明度按 24% 落地为 `0x3D`，填充 8% `0x14`，两个常量在 ViewHolder 里。
- 线性图标线宽 2.33（24 视口）→ 36dp 容器 + 9dp padding 下呈现 1.75dp。
- 共享的 `ic_file` 保持原样，列表改用新增 `ic_file_line`（避免「新建文件」FAB 被顺带改风格）。
- 项目目录行用新色 `@color/project_accent`：values #FF2E7D32、values-night #FF81C784。
- 验证：FileTypeStyleTest 10/10 绿；assembleDebug 绿；真机首启截图 `_archive/logs/icon-linear-home-v2.png`（浅色）。**深色主题未能在本机验证**：MIUI 忽略 `cmd uimode night yes`（回读仍为 no），项目行绿色在深色下的对比度仍是待验证项。

### 终值（按真机观感迭代后，2026-12-11 22:00）

- 容器 36dp / 圆角 10dp / 描边 1dp `0x3D` / 填充 `0x14`；图标槽位与容器同大（36dp），`ImageView` 四周 inset 7dp → 可视区 22dp。
- 矢量统一 28×28 视口：文件夹 24.5×17（描边 1.9）、页面 9.6×24.6（描边 1.75）、代码文件页面 + `</>`（描边 1.75）、彩色圆点 r=2.75 叠右上（inset 6dp）。
- 迭代记录：初版 7×20 太小 → 11×24（26dp 容器）→ 15×15.5（线宽 2.2）→ 17×13.5（线宽 2.5，偏宽）→ **定稿：页面保持 9.6×24.6、`ImageView` 由 26dp 放大到 36dp 槽位**（真正让页面"长大"的是图像视图尺寸，不是路径坐标）。
- 水平居中：`ListRowContent` paddingStart 16 / paddingEnd 16、路径卡片内层 12 / 12；uiautomator 实测左右留白均 83px（1080 宽），修复前左 83 / 右 61。
- 截图：`_archive/logs/icon-page-match.png`（定稿整页）、`icon-page-thin3.png`（长字节版本）、`center.png`（居中验证）。