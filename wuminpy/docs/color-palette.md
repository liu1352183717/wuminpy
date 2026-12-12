# 配色单一入口

改整个 app 的颜色，只动下面这几处，不要改到布局或 Java 里的 `#RRGGBB`。

## 1. 主色 / 表面色（Material 3）

- 浅色：`modules/base/host-config/src/main/res/values/colors.xml`
  - `md_theme_light_primary`、`md_theme_light_surface`、`onSurface`、`surfaceContainer`、`outline` 等
  - 语义别名 `theme_primary` / `theme_surface` / `theme_surface_container` 都指向这些 `md_theme_light_*`
- 深色：`modules/base/host-config/src/main/res/values-night/colors.xml`（同名 `md_theme_dark_*`）

`values/themes.xml` 里 `colorPrimary=@color/theme_primary` 等已把主题属性接到别名上，所以改 `md_theme_*` 即全站生效（Toolbar、卡片、按钮、开关、文字色都走这些 attr）。

## 2. 玻璃/磨砂底色

- 底色：`modules/base/host-config/src/main/res/values/colors_effect.xml` 与 `values-night/colors_effect.xml` 的 `effect_glass_solid`
- 背板：`modules/base/host-config/src/main/res/drawable/effect_backdrop_glass.xml` 与 `drawable-night/` 同文件

## 3. 页面专用色（少量）

- 编辑器：`modules/feature/codeeditor/src/main/res/values/themes.xml` 的 `Theme.Wuminpy.Editor`
- 日志：`modules/feature/codeeditor/src/main/java/com/wumin/codeeditor/log/LogEditorView.kt` 的颜色字段（需要按日志类型分色，不是主题色）

## 4. 门禁：防止新代码再写死颜色

```bash
cd wuminpy
./gradlew checkNoHardcodedColors --offline   # 已接入 check
```

- 规则：源码里不允许 `Color.parseColor("#RRGGBB")` 与 `0xAARRGGBB` 字面量（`app/src` + `modules`，跳过 `plugins/`）。
- 基线：`config/gate/hardcoded-colors-allow.txt`，格式 `相对路径<TAB>字面量`，一行一条；`#` 开头的整行是注释（**只能放行首**，因为颜色字面量本身含 `#`）。
- 撤销某条基线：把字面量改成 `@color/theme_*` / `?attr/color*` 后删掉对应行；门禁会报 stale 提示。
