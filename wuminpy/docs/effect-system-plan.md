# 界面效果系统（Effect System）设计方案

> 状态：**设计文档，尚未实现**。目标版本 v2.7.0。
> 关联：`docs/design-system.md`（视觉基座与组件规范）、`docs/editor-drawer-bottomsheet-plan.md`（编辑器抽屉）。
> 本文只回答「怎么做、为什么这样做、先做什么」，不含可运行代码。

---

## 0. 结论先行

1. **值得做，但"玻璃"在这台机器上必须重新定义**：能模糊的是**背景**，不是**背后的内容**。
   实时取景模糊（`RenderEffect`）是 API 31 才有的能力；本项目 `minSdk 26`、实测机型 **API 29**，
   所以"滚动时代码在玻璃后面流动"这种效果本机**拿不到**，不要许诺。
2. **可行且好看的做法**：设计好的静态背景 + 半透明磨砂面 + 1dp 发丝描边与顶部高光。
   模糊在**构建期**完成（预模糊资源），运行时零成本，全部 API 都能跑。
3. **必须两套配方，混用就废**：页内卡片是"磨砂面板"（白 62–82%）；
   抽屉/弹层要"**抓帧磨砂**"（抓一帧 → 模糊 → 提饱和 → 只叠 10–20% 白）才叫真玻璃。
   这点是渲染示意图之后才发现的——白 72% 做抽屉，会把背后内容擦成一块白板（见 §2.5）。
4. **抽象成本比想象的低**：全 App 已有约 **420 处 `?attr/color*` 语义引用**，
   一次 `ThemeOverlay` 就能改到绝大多数控件。真正的缺口只有 **约 40 处直连 `@color/app_*` 的容器色**，
   把它们迁到 M3 语义角色，覆盖率就从"大概能看"变成"确定全覆盖"。
5. **工作量估算**：Phase 0 地基 ≈ 1 天，Phase 1 玻璃 ≈ 3–4 天（含抓帧磨砂），
   Phase 2 收口 ≈ 1–2 天。新增第二个效果的边际成本 ≈ 半天。
6. **最大的风险不是技术，是视觉**：纯白背景上的玻璃等于白做。这套系统的成败在背景层和
   "背后有没有东西"，而这两件事都是**设计决定**，需要你先拍板（见 §9）。

---

## 1. 现状实测

以下全部是量出来的，不是估的。

| 项目 | 实测值 | 对玻璃方案的意义 |
|---|---|---|
| `minSdk` / `targetSdk` / `compileSdk` | 26 / 28 / 36 | 要为 API 26 兜底 |
| 测试机 | Redmi Note 7 Pro，**Android 10 = API 29**，arm64-v8a，qcom | `RenderEffect`/`windowBlurBehind` 均不可用 |
| Material Components | **1.13.0** | `colorSurfaceContainer*`、`colorOutlineVariant` 等 M3 容器角色**可用**（1.12+ 引入） |
| 布局中 `?attr/colorXxx` 引用 | **≈420 处**（OnSurfaceVariant 120、OnSurface 93、Surface 75、Primary 37、Outline 18、SurfaceVariant 17…） | 主题覆盖能自动改到绝大部分界面 |
| 直连 `@color/theme_*` | **≈20 处** | 少量，可顺手收编 |
| 直连 `@color/app_*` 容器色 | **≈40 处**（outline_variant 25、surface_container 11、container_high 2、nav_tint 2） | **这是覆盖缺口**，`ThemeOverlay` 改不到资源直连 |
| 使用 `MaterialCardView` 的布局 | **29 个** | 玻璃面的主要载体，规格要统一 |
| Activity 总数 | **15 个**（app 11 + codeeditor 3 + …） | 效果注入需要逐 Activity 生效 |
| 现有主题机制 | 单一 `Theme.Wuminpy`（`host-config`）+ `values(-night)` 两套 token | 日夜正交，可直接叠加"效果"维度 |
| 现有切换机制 | `ThemeHelper` → `AppConfig`(`wuminpy_settings`) → `AppCompatDelegate.setDefaultNightMode` | 已有持久化 + 重建通路，效果切换可复用 |
| 共同基类 | **不存在**（15 个 Activity 各自 `extends AppCompatActivity`） | 需要建一个，否则每加一个效果要改 15 处 |
| 已有半透明 | `theme_surface_translucent` = `#E6FEFCF8` / `#E61E1C1A`（90%），顶栏在用 | 说明"半透明表面"这条路已开过头，不是引入新范式 |

**结论**：地基已经具备七成。缺的三成是——容器色没进主题层、没有统一注入点、没有背景层。

---

## 2. 这台机器上的"玻璃"到底是什么

### 2.1 能力分层

| 能力 | API | 本机可用 | 代价 |
|---|---|---|---|
| `RenderEffect.createBlurEffect` 实时模糊 | 31+ | ❌ | 每帧 GPU 采样 |
| `Window.setBackgroundBlurRadius` 窗口模糊 | 31+ | ❌ | 系统级，不可控 |
| `RenderScript` `ScriptIntrinsicBlur` | 17+（31 弃用） | ⚠️ 可用但重 | 一次性 30–80ms @1/8 缩略 |
| **抓帧磨砂**（开抽屉/弹层时抓一帧 → 模糊 → 缓存） | 全部 | ✅ | 每次打开一次，不进每帧 |
| **静态背景 + 预模糊资源** | 全部 | ✅ | **零运行时成本** |
| 单纯的半透明色块 | 全部 | ✅ | 一次 alpha 混合 |

所以：**方案只能落在最后三行**。这不是妥协，iOS 之外绝大多数 Android 应用的"玻璃"也是这么做的。

### 2.2 一个反直觉的判据：背景决定一切，透明度是次要的

- 背景是纯白 `#FEFCF8`，卡片做 70% 白 → 卡片是 `#FEFEFD`，**肉眼看不到任何变化**。
- 背景是柔和渐变紫白，卡片 70% 白 → 卡片边缘出现颜色差，加发丝高光，玻璃感立刻成立。

也就是说：**玻璃效果 80% 的工作量在背景层，20% 在卡片**。
很多"玻璃 UI"翻车，都是因为把 100% 的力气花在卡片透明度上，背景纹丝不动。

### 2.3 三层结构

```
┌─────────────────────────────────────────────┐
│ L3  Hairline + Highlight  1dp 描边 + 顶部高光 │  ← 玻璃的"存在感"来自这层
├─────────────────────────────────────────────┤
│ L2  Frosted surface  半透明磨砂面（卡片/顶栏） │  ← 可读性由这层的 alpha 地板保证
├─────────────────────────────────────────────┤
│ L1  Backdrop  设计好的渐变背景（日/夜两套）    │  ← 效果成立的前提
└─────────────────────────────────────────────┘
```

关键约束：

- **L1 必须注入在窗口最底层**，且不随内容滚动（或只做轻微视差）。它由基类统一挂载，
  **不允许**散落进各个布局——否则 15 个 Activity 就是 15 种背景。
- **L2 只在"第一层表面"使用 alpha**。嵌套容器（卡片里的卡片）必须实底或用更高 alpha，
  否则两层 alpha 叠起来颜色会随机变深，同一个组件在不同页面长得不一样。
- **L3 不是装饰**：没有发丝和高光，半透明面在浅色背景上会"糊成一片"，这是玻璃 UI 最常见的劣化。

### 2.4 哪些东西不能玻璃化

| 对象 | 处理 | 原因 |
|---|---|---|
| 编辑器代码区（WebView / CodeMirror） | **保持实底** | 代码可读性优先；WebView 透明化在旧 WebView 上有渲染 bug |
| 列表行（RecyclerView item） | 不做半透明 | overdraw 翻倍，滚动掉帧的第一现场 |
| Toast / 系统控件 | 不处理 | 不在我们控制内 |
| 输入框描边 | 单独提亮，不跟随卡片 alpha | 现有描边对比度已只有 2.3:1，再降就不可见 |

### 2.5 玻璃在什么位置才成立（本轮渲染示意图后的结论）

设计初稿写完，按真实 token 渲染了三张示意图（`docs/images/effect/`，**非真机截图**，
用于判断视觉方向），结论比预期重要，必须写进方案：

![默认 vs 玻璃（日间）](images/effect/compare-light.png)

![日间 vs 夜间玻璃](images/effect/compare-daynight.png)

![抽屉：实底 vs 抓帧磨砂](images/effect/compare-drawer.png)

**① 大面积空白的页面上，玻璃不成立。**
首页背景是柔和的渐变，卡片做 72% 白之后，得到的是"浅色卡片配一点点色偏"，
肉眼读不出"玻璃"，只读得出"很淡的卡片"。这不是参数没调好，是**背后没有东西可透**。

**② 抽屉/顶栏/弹层才是玻璃的主场，但配方完全不同。**
第一次按"白 72%"做抽屉磨砂，结果是把背后内容**彻底擦掉**——抽屉变成一块纯白板，
和现在的纯色抽屉几乎没区别。改成 `模糊 + 提饱和 1.45× + 提亮 1.08× + 只叠 14% 白`，
背后卡片的轮廓才开始隐隐透出来。

所以**必须有两套磨砂配方，不可混用**：

| | 页内磨砂（A） | 抓帧磨砂（B） |
|---|---|---|
| 用在 | 首页卡片、设置分组、列表容器 | 抽屉、BottomSheet、对话框、顶栏 |
| 背后是什么 | 我们自己设计的渐变 | 真实内容 |
| 配方 | 白色 **62–82%** | 模糊 + 提饱和 + 提亮 + 白色 **10–20%** |
| 效果 | 干净的磨砂面板 | 真玻璃 |

**③ 抓帧磨砂在本机可行。**
因为它只需要在**打开遮罩的那一瞬间**算一次：抓 `decorView` 一帧 → 缩到 1/8 → 模糊 → 缓存，
随后抽屉滑动、展开收起全部复用一个 bitmap，不进每帧渲染管线。
代价是一次性的 40–60ms（可放到抽屉动画的第一帧之后，用户感知不到），
以及"内容变了要重抓"的失效管理（每次打开重抓即可）。

这条路线把"玻璃"从"浅浅的卡片"救回成"真的能看见背后"，
是本方案与常见 Android 玻璃实现最大的差别，也是最值得先做的一块。

---

## 3. 抽象设计

### 3.1 目标

- 一键切换，立即生效。
- 新增一个效果 = **加资源 + 注册一条**，不改任何页面代码。
- 切换入口本身也要数据驱动（新增效果自动出现在设置里）。
- 与日夜模式**正交**：3 种日夜 × N 个效果，不是 3N 个主题。

### 3.2 `EffectSpec` 契约

一条效果就是一个数据对象。建议放在 `host-config`（各模块都能读到，且已有 `AppConfig` 做持久化）。

| 字段 | 类型 | 作用 | 玻璃取值 |
|---|---|---|---|
| `id` | String | 稳定标识，写入 `wuminpy_settings` | `"glass"` |
| `nameRes` | int | 设置项显示名 | 「玻璃」 |
| `descRes` | int | 一句话说明 | 「半透明磨砂面板」 |
| `themeOverlay` | int | 颜色覆盖 style | `ThemeOverlay.Wuminpy.Effect.Glass` |
| `backdrop` | BackdropSpec | L1 背景层 | 渐变 mesh + 预模糊 |
| `frost` | FrostSpec | L2/L3 的 alpha/描边/高光/阴影 | 见 §4 |
| `apiFloor` | int | 低于此 API 不显示 | 26 |
| `perfTier` | enum | `SAFE` / `HEAVY`（性能画像，用于自动降级） | `SAFE` |
| `previewRes` | int | 设置项缩略图（可选） | — |

`BackdropSpec`：`kind`（`NONE` / `GRADIENT` / `IMAGE`）、`res` + `nightRes`、`parallaxFactor`、`scrimAlpha`。

`FrostSpec`：`surfaceAlpha`、`containerAlpha`、`containerHighAlpha`、`strokeAlpha`、`strokeWidthDp`、
`topHighlightAlpha`、`shadowAlpha`、`shadowRadiusDp`。

### 3.3 应用管线

```
冷启动 / 重建
    │
    ├─ BaseEffectActivity.onCreate()
    │     1. Effect effect = EffectRegistry.get(AppConfig.effectId)
    │     2. getTheme().applyStyle(effect.themeOverlay, true)   ← 必须在 setContentView 之前
    │     3. super.onCreate(); setContentView(...)
    │     4. attachBackdrop(rootView, effect.backdrop)           ← 插到 window 装饰层最底
    │
    └─ 用户点击「玻璃」
          1. AppConfig.effectId = "glass"
          2. activity.recreate()
          3. 已存在的其他 Activity：下次 resume 时检测 id 变化再 recreate（或直接不管，回到前台自然重建）
```

要点：

- 用 `getTheme().applyStyle(overlay, true)` 做**叠加**，不要 `setTheme()` 整体替换——
  后者会丢掉 manifest 里的 `Theme.Wuminpy.NoActionBar` 等基础设定，`windowActionBar` 会复活。
- `applyStyle` 必须在 `setContentView` 之前，因为布局里的 `?attr/` 在 inflate 时就解析了。
- 背景层通过 `decorView.addView(view, 0)` 插入，保证在所有内容之下、`windowBackground` 之上。

### 3.4 命名规范

| 类型 | 规则 | 例 |
|---|---|---|
| 效果颜色 | `effect_<id>_<角色>` | `effect_glass_surface` |
| 颜色文件 | `values/effect_<id>.xml` + `values-night/effect_<id>.xml` | — |
| 主题覆盖 | `ThemeOverlay.Wuminpy.Effect.<Name>` | `...Effect.Glass` |
| 背景图 | `effect_backdrop_<id>` / `_night` | `effect_backdrop_glass.webp` |
| 注册表 | `EffectRegistry` | `EffectRegistry.get(id)` |

**禁止**：页面里出现 `if ("glass".equals(id))`；布局里直连 `@color/effect_*`；
为某个效果单独改布局结构。

### 3.5 新增一个效果要动什么

1. `values/effect_myid.xml` + `values-night/effect_myid.xml` —— 定义该效果的整套表面色与描边色。
2. `ThemeOverlay.Wuminpy.Effect.MyId` —— 把 `?attr/colorSurface`、`?attr/colorSurfaceContainer`、
   `?attr/colorSurfaceContainerHigh`、`?attr/colorOutlineVariant`、`?attr/colorSurfaceVariant`
   映射到上面那套色。
3. 背景资源（可复用玻璃的，也可新增一张 webp）。
4. `EffectRegistry` 加一条 `EffectSpec`。

**完成。** 页面、抽屉、切换入口、持久化全部自动跟上。这是"抽象"是否成立的唯一判据，
已在「高对比」效果上实测过（见 §11.8）——那次只改了 `host-config` 一个模块。

**当前契约（v2.6.5 起）**：

| 你要写的 | 位置 |
|---|---|
| 效果的颜色/alpha | `host-config/res/values(-night)/colors_effect.xml` |
| 主题覆盖（映射 5 个 `?attr` 槽位） | `host-config/res/values/themes.xml` |
| 背景 drawable（可为空） | `host-config/res/drawable[-night]/` |
| 图标 | `host-config/res/drawable/ic_effect_*.xml` |
| **注册一条** | `EffectRegistry`（顺序即菜单顺序，第一条必须是默认） |

**不要写的**：抽屉菜单项（`DrawerMenuConfig` 按注册表循环生成）、开关分发
（`DrawerSwitchHandler` 按槽位处理）、系统栏内边距（`BaseEffectActivity` 统一）、
抽屉抓帧（`FrostDrawerBinder` 统一）、任何页面代码。

### 3.6 与日夜模式的正交

日夜靠资源限定符（`values` / `values-night`），效果靠 ThemeOverlay 叠加。
两者相乘，不需要 2×N 套主题：

```xml
<!-- values/effect_glass.xml -->        effect_glass_surface = #A6FFFFFF（白 65%）
<!-- values-night/effect_glass.xml -->  effect_glass_surface = #17FFFFFF（白 9%）
```

同一份 `ThemeOverlay.Wuminpy.Effect.Glass` 在日夜下自动取到不同 alpha——
这正是"玻璃要日夜分别调参"与"只维护一套覆盖"能同时成立的原因。

---

## 4. 玻璃的 token 规格（可直接落地的数值）

### 4.1a 页内磨砂（配方 A）的颜色与 alpha 地板

日间（背景为浅紫白渐变，最深/最浅样本约 `#EDE7F0` → `#FAF6FE`）：

| 角色 | 值 | 说明 |
|---|---|---|
| surface（页面底） | `#FFFFFF` @ **62%** | 与背景拉开最小色差 |
| surfaceContainer（卡片） | `#FFFFFF` @ **72%** | 主载体 |
| surfaceContainerHigh（浮起重点块） | `#FFFFFF` @ **82%** | StatTile / 顶栏 |
| outlineVariant（发丝） | `#7A6795` @ **14%** | 1dp |
| 顶部高光 | `#FFFFFF` @ **55%** | 1dp，只画上沿 |

夜间（背景 `#17151C` → `#2A2340` 径向光）：

| 角色 | 值 |
|---|---|
| surface | `#FFFFFF` @ **6%** |
| surfaceContainer | `#FFFFFF` @ **9%** |
| surfaceContainerHigh | `#FFFFFF` @ **12%** |
| outlineVariant | `#FFFFFF` @ **10%** |
| 顶部高光 | `#FFFFFF` @ **14%** |
| 阴影 | **取消**，改用 1dp 边表达层次 |

**文字色一律不带 alpha**。`colorOnSurface` / `colorOnSurfaceVariant` 在玻璃下保持 100% 不透明——
这是可读性的最后一道闸门，任何"文字也半透明"的做法都是错的。

### 4.1b 抓帧磨砂（配方 B）的配方

| 步骤 | 参数 | 说明 |
|---|---|---|
| 1 抓帧 | `decorView` 当前内容，缩到 1/8 | 抓一次，缓存 |
| 2 模糊 | 半径 ≈ 12dp（1/8 尺度上约 3px） | 双 pass 盒式即可 |
| 3 提饱和 | ×**1.45** | 模糊会洗掉颜色，不提就像蒙了层灰 |
| 4 提亮 | ×**1.08** | 微调，别超过 1.12，否则发白 |
| 5 叠白 | **10–20%**（日间取 16%，夜间取 10%） | **绝对不能 70%**，那会擦掉背后内容 |
| 6 发丝 + 高光 | 同配方 A：1dp / 55% 白 / 上沿 | 玻璃的"存在感" |
| 7 失效 | 每次打开遮罩重抓 | 不做增量失效，省事且够用 |

夜间配方 B：叠白降到 8–10%，提亮改 ×1.15，并在面板底部加一层 12% 黑，防止底部过亮。

**为什么不能两套混用**：配方 A 的 72% 白是为"背后只有渐变"设计的；
用它做遮罩会把真实内容压没。反过来配方 B 的 16% 白放在页面上，
卡片会淡到和背景分不开。两者的判据都是"背后有什么"。

### 4.2 对比度核算（算过，不是拍的）

方法：取背景**最亮像素** → 按卡片 alpha 合成出卡片实际颜色 → 与该色上的文字色算 WCAG 对比度。
不能拿平均背景算，平均值会高估可读性。

日间卡片：白 72% 叠在 `#F3EEF9` 上 = `#FCFAFD`

| 前景 | 对比度 | 判定 |
|---|---|---|
| `onSurface` `#1E1C1A` | **16.4:1** | 远超 AA |
| `onSurfaceVariant` `#49454F` | **8.9:1** | 超 AA |

夜间卡片：白 8% 叠在 `#201C27` 上 = `#322E38`

| 前景 | 对比度 | 判定 |
|---|---|---|
| `onSurface` `#E6E1E5` | **10.2:1** | 超 AA |

结论：**玻璃不会伤害正文可读性**，风险转移到别处——见 §4.4 与 §7。

### 4.3 圆角、描边、阴影

| 项 | 值 | 备注 |
|---|---|---|
| 卡片圆角 | 16dp（`design-system.md` §3.4 现有值） | 玻璃面圆角过小会显脏 |
| 发丝宽度 | 1dp | 0.5dp 在 440dpi 下会被抗锯齿冲淡 |
| 顶部高光 | 1dp，仅上沿，55% 白 | 玻璃的"折射"暗示，必须保留 |
| 阴影 | 日间：`#2C1E3F` @ 8%，Y=4dp，模糊 16dp；夜间：无 | 夜间靠边不靠影 |
| 内边距 | 16dp | 与现有卡片一致 |

### 4.4 背景层设计（最容易翻车的一层）

日间：三点柔和色斑的 mesh 渐变，饱和度低但**必须可辨**

- 主色斑：`#F3EEF9`（紫白），位于左上
- 次色斑：`#EAF0F8`（冷白），位于右下
- 暖点：`#F7EFEC`（极浅杏），位于中部偏下
- 不做模糊也成立；做了预模糊更"贵"

夜间：`#17151C` 底 + 中央偏上 `#2A2340` 径向光（半径约屏高 60%）+ 底部回落到 `#131118`。
夜间背景**必须有光斑**，全黑背景上做玻璃等于隐形。

**视差**：背景随列表滚动位移 `scrollY * 0.12`，尺度很小，但能显著消除"贴纸感"，成本近乎为零。

### 4.5 可读性闸门（写成流程，不靠眼判）

每个阶段结束时执行：

1. 截图 → 在卡片区域采样**最亮与最暗两个像素**。
2. 按实际 alpha 合成卡片色。
3. 与 `onSurface` / `onSurfaceVariant` 算对比度，**正文 ≥ 4.5:1、次要文字 ≥ 4.5:1、图标 ≥ 3:1**。
4. 不达标 → **抬 alpha 地板**（不是改文字色）。

这条闸门在 `design-system.md` 已有先例（§3.4 输入框描边那次误判就是靠实测纠正的）。

---

## 5. 覆盖清单

"覆盖全部"必须逐项签字，否则一定会漏出白底突兀块。

| 页面 / 表面 | 玻璃处理 | 备注 |
|---|---|---|
| 首页（工作台）`content_main` | ✅ 整页 | 卡片 = surfaceContainer |
| 顶栏 `app_bar_main` | ✅ 半透明 + 底部发丝 | 现用 `theme_surface_translucent`，换成效果 token |
| 底部导航 | ✅ 半透明 + 顶部发丝 | 图标/文字色不动 |
| 侧边栏（300dp 抽屉） | ✅ 整块磨砂 | 抽屉是玻璃最佳展示位 |
| AI 工具 / 例子 / 插件 / 引擎 | ✅ 整页 | 列表行不玻璃，容器玻璃 |
| 设置（更多设置） | ✅ 整页 | 分组卡片玻璃 |
| 关于 / InfoPage / 赞助 | ✅ 整页 | — |
| BottomSheet | ✅ 面板玻璃，scrim 加深 | scrim 必须比现在更深，否则层次崩 |
| 对话框（Material Dialog） | ✅ 面板玻璃 | 跟随 `?attr/colorSurface`，需单独调阴影 |
| 状态栏 / 导航栏 | ✅ 透明 + 背景延伸 | 沿用 `theme_light_status_bar` 既有逻辑 |
| 编辑器 `EditorActivity` 外框 | ✅ 顶栏 + 抽屉 + FAB | 内容区不动 |
| 编辑器代码区 | ❌ **实底** | 可读性 |
| 日志页 `LogActivity` / `CrashLogActivity` | ⚠️ 外框玻璃，日志文本区实底 | 长文本，同理 |
| 输入框 / 描边 | ⚠️ 保留现有描边，不跟随 alpha | 已只有 2.3:1 |
| Toast / 系统控件 | ❌ | 不在控制内 |

**判定口径**：一个页面算"覆盖"= 切到玻璃后，整页截图里**看不到任何一块纯实色矩形突兀浮在渐变上**。

**落地优先级**（与直觉相反，务必按此顺序）：

| 顺序 | 表面 | 用哪套配方 | 理由 |
|---|---|---|---|
| 1 | 抽屉、BottomSheet、对话框、顶栏 | **B 抓帧** | 背后有真实内容，玻璃在这里才成立，收益最大 |
| 2 | 首页卡片、设置分组、列表容器 | A 页内 | 面积最大，但没有"透"的成分，只能做到干净 |
| 3 | 底栏、状态栏 | A 页内 | 面积小，跟着走 |
| 4 | 编辑器外框 | A 页内 | 内容区实底 |

先做 1，一周内就能看出这套方案值不值得继续；先做 2 会得到"好像没什么变化"的挫败感。

---

## 6. 一键切换的交互

### 6.1 位置

抽屉 → **外观与通知** → 新增子组 **「界面效果」**（与现有的日间/夜间同级，单选语义）。

现状该组有：悬浮窗、前台通知、字体大小？、日间模式、夜间模式。新增一组不改变现有结构。

### 6.2 形态

- 单选：当前生效项高亮 + 勾选，其余常态。
- 条目**由 `EffectRegistry` 生成**，不硬编码——这是"后续可加更多效果"在 UI 层的要求。
- 每项两行：主标题（玻璃）+ 副标题（半透明磨砂面板）。副标题可关，防止抽屉过密。

### 6.3 生效策略

- 点击 → 写 prefs → `recreate()` 当前 Activity（与现有日夜切换行为一致，用户已有心理预期）。
- 会闪一下，接受；若要掩盖，可加 150ms 淡入，列为可选优化。
- 其他已存在的 Activity：回到前台时检测 id 变化再重建（简单实现即可，不必做全局广播）。

### 6.4 冷启动

`BaseEffectActivity` 在 `setContentView` 前读一次 prefs 并 `applyStyle`，首帧即为目标效果，无闪烁。

---

## 7. 风险与成本

| 风险 | 严重度 | 说明与对策 |
|---|---|---|
| **真·动态模糊做不到** | 高 | API 29 无 `RenderEffect`。已用"背景预模糊"规避。若你要的是"背后内容在动"，本机无解，不要许诺 |
| **overdraw 上升 → 掉帧** | 中高 | 玻璃让背景从 1 层变 2 层。对策：列表行不透明；用 `dumpsys gfxinfo <pkg> framestats` 对比基线的 jank 比例，超 +5% 就降级 |
| **视觉糊成一片** | 中 | 发丝 + 高光是必需的，删了就废。另：卡片 alpha 不要低于 62%（日） |
| **嵌套 alpha 叠色** | 中 | 只允许第一层表面带 alpha，规矩写进 `design-system.md` |
| **WebView 透明化渲染异常** | 中 | 编辑器内容区不做玻璃，绕开 |
| **维护成本** | 低 | 每效果 ≈ 2 个 colors 文件 + 1 个 overlay + 1 条注册 |
| **APK 体积** | 低 | 每张背景 webp ≈ 60–120KB，控制在 2–3 张 |
| **内存** | 低 | 背景按 1/2 分辨率解码后拉伸（渐变看不出），约 2.5MB |
| **15 个 Activity 都要改** | 低 | 一次性改动，之后不再涉及 |

**明确不谈的**：用户自定义背景图（相册取图）、动态取景模糊——都不是这一期的目标，
但 §3 的 `BackdropSpec.kind = IMAGE` 已经为前者留了位置。

---

## 8. 分阶段落地（任务清单，暂不写代码）

### Phase 0 · 地基（改完视觉应当零变化）

| # | 任务 | 涉及 |
|---|---|---|
| 0.1 | `Theme.Wuminpy` 补齐 M3 容器角色：`colorSurfaceContainer` / `…Low` / `…High` / `…Highest` / `colorSurfaceVariant` / `colorOutlineVariant`，值 = 当前 `app_*` 与 `md_theme_*` 的现色 | `host-config/themes.xml`、`values(-night)/colors.xml` |
| 0.2 | 把 ≈40 处 `@color/app_surface_container*`、`@color/app_outline_variant` 改为 `?attr/colorSurfaceContainer*`、`?attr/colorOutlineVariant` | app 模块 layouts/drawables |
| 0.3 | 建 `BaseEffectActivity`（`host-config`，需补 `api(libs.appcompat)`），15 个 Activity 换基类；默认效果 = 现状 | `host-config`、15 个 Activity |
| 0.4 | `EffectSpec` / `EffectRegistry` / `EffectManager` / 背景挂载；`AppConfig` 加 `effect_id` | `host-config` |
| 0.5 | 切换入口（数据驱动），此时只有「默认」一项 | `DrawerMenuConfig`、`DrawerController` |

**Phase 0 验收（硬门槛）**：玻璃尚未接入，但"默认"效果下，全 App 逐页截图与**改动前逐像素对比无差异**。
做不到就说明迁移改坏了东西，不许进 Phase 1。

### Phase 1 · 玻璃

| # | 任务 |
|---|---|
| 1.0 | **抓帧磨砂管线**（配方 B）：抓帧 → 1/8 → 模糊 → 缓存 → 失效。先只接到抽屉上 |
| 1.1 | 背景层：日/夜 mesh 渐变（矢量或预模糊 webp）+ 视差 |
| 1.2 | 玻璃 token：`values/effect_glass.xml` + `values-night/effect_glass.xml`（含 A/B 两套） |
| 1.3 | `ThemeOverlay.Wuminpy.Effect.Glass` |
| 1.4 | 页内卡片规格（配方 A）：圆角 / 发丝 / 顶部高光 / 阴影；`design-system.md` 增加一节 |
| 1.5 | 顶栏（B）、底栏（A）、抽屉（B）、BottomSheet（B）、Dialog（B）分别调参，scrim 加深 |
| 1.6 | 对比度闸门实测（§4.5），不达标抬 alpha 或降叠白 |

### Phase 2 · 收口

| # | 任务 |
|---|---|
| 2.1 | 编辑器 / 日志 / CrashLog 外框适配（内容区实底） |
| 2.2 | 深色玻璃单独调参 + 逐页截图验收 |
| 2.3 | 性能验收：`gfxinfo` 对比基线，jank 增幅 ≤ 5% |
| 2.4 | 自动降级：低端机/省电模式回落「默认」（可选项，见 §9 Q5） |

### Phase 3 · 验证抽象

| # | 任务 |
|---|---|
| 3.1 | 只用 §3.5 的四步，加一个**示例效果**（建议「AMOLED 极夜」：纯黑底 + 低 alpha 冷白面），全程不改任何页面代码 |
| 3.2 | 若 3.1 需要改页面 → 抽象不成立，回头改 §3，而不是打补丁 |

---

## 9. 需要你拍板的问题

1. **玻璃强度**：轻（日间卡片 62–72% 白，克制）/ 中（再加背景色斑饱和）/ 重（更强色斑 + 更高高光）。
   我建议**轻**，这是长期用不累的那一档。
2. **编辑器要不要外框玻璃**：顶栏、抽屉、FAB 玻璃化，代码区实底——同意吗？
3. **深色玻璃默认开吗**：日夜跟随系统时，夜间自动切到深色玻璃。还是"仅在用户显式选了玻璃时"才生效？
4. **效果数量**：这期只出玻璃，还是顺手把第二个（极夜）一起做，用来证明抽象？
5. **性能红线**：jank 增幅超过多少就**自动退回默认**？我建议 +5%，且只对低端机开启自动降级。
6. **抓帧磨砂做不做**：它决定了这套东西是"淡淡的卡片"还是"真玻璃"（见 §2.5）。
   我建议做，先只接抽屉一个位置试水——但要接受它比纯色方案多一层 bitmap 缓存逻辑。

---

## 10. 验收标准

- [ ] Phase 0 后，"默认"效果下全 App 截图与改动前**逐像素一致**（零视觉回归）。
- [ ] 切到玻璃后，§5 清单里每个 ✅ 页面都能截出"无突兀实色块"的整页图。
- [ ] 正文/次要文字对比度**实测** ≥ 4.5:1（取最坏背景像素）。
- [ ] 抽屉滚动 1000 项，`gfxinfo` jank 增幅 ≤ 5%。
- [ ] 切回默认后，外观恢复原样（无不透明残留、无背景层残留）。
- [ ] 新增第二个效果时**不需要修改任何页面代码**。
- [ ] `design-system.md` 增补「效果层」一节，说明 alpha 地板、发丝高光、嵌套规则。

---

## 附录 A · 为什么不用 RenderScript 做实时模糊`ScriptIntrinsicBlur` 在 API 29 上确实能跑，但：

- 每次滚动都要重新取景 + 降采样 + 模糊 + 上传纹理，S660 上必然掉帧；
- API 31 起弃用，未来必然要重写；
- 视觉收益（"内容在玻璃后流动"）在这个 app 的信息密度下反而干扰阅读。

所以只在**构建期**用，运行时不碰。

## 附录 B · 与既有文档的关系

- `design-system.md`：定义 token 与组件；本文是在其上加**第三个维度**（日夜 × 效果）。
- `editor-drawer-bottomsheet-plan.md`：编辑器抽屉的结构改造；玻璃只影响它的**配色**，不改结构。
- 两者不冲突，但玻璃落地后需要回写 `design-system.md` 的 §2.1 颜色表（增加 alpha 说明）。

---

## 11. 真机实测记录（2026-12-12，v2.6.5 debug，Redmi Note 7 Pro / API 29）

### 11.1 这一版实际做了什么

只做了「能看见效果 + 能验证风险」的最小竖切，**没有**铺开到全部页面：

| 落地 | 内容 |
|---|---|
| 抽象骨架 | `EffectSpec` / `EffectRegistry` / `EffectManager` / `BaseEffectActivity`（`host-config`） |
| 背景层 | `effect_backdrop_glass.xml` + `drawable-night` 版 |
| 玻璃 token | `colors_effect.xml`（values / values-night 两套 alpha） |
| 主题覆盖 | `ThemeOverlay.Wuminpy.Effect.Glass` |
| 抓帧磨砂 | `EffectManager.frostBehind()` + `MainActivity` 抽屉监听 |
| 切换入口 | 抽屉 → 外观与通知 → 默认效果 / 玻璃效果（单选，重建生效） |
| 接入范围 | 仅 `MainActivity`（首页 + 抽屉 + 顶栏 + 底栏 + FAB） |
| 未接入 | 其余 14 个 Activity（编辑器、日志、设置页、关于…）仍是实底 |

### 11.2 参数：文档值 → 实测修正值

第一版严格按 §4.1a/§4.1b 的值实现，结果在真机上**几乎看不出来**，逐项改过：

| 项 | 文档初值 | 实测值 | 原因 |
|---|---|---|---|
| 背景色斑 | `#F3EEF9` 级别 | `#EADDFA` / `#D9E6F9` / `#F9E2D6` | 太淡时背景只从 247 变 244 |
| `colorSurface`（卡片/顶栏） | 白 62% | **白 53%** | 62% 在浅背景上仍显白（254→251） |
| 抓帧叠白 | 白 16% | **白 9%** | 16% 时背后内容被压没，只剩白板 |
| 抓帧提饱和 | ×1.45 | **×1.70** | 模糊洗色比预期重 |
| 抓帧模糊半径 | 4px（1/8 尺度） | **3px** | 4px 时卡片轮廓糊成一片 |
| 抓帧提亮 | ×1.08 | ×1.06 | 配合 1.70 饱和，再亮就发白 |

**结论**：文档里的 alpha 是被"稳妥"低估的。玻璃在浅色背景上天生吃亏，
必须先把背景做有色，再谈透明度。

### 11.3 实测数据

**零回归**（Phase 0 硬门槛）：

```
默认效果 vs 改动前截图
  bbox: (0, 32, 1080, 2340)
  差异 >6 的像素: 0.223%（全部是状态栏时钟/网速文字）
  顶栏区 y=100..380 平均差异: 0.00
  卡片区 y=700..1400 平均差异: 0.00
```

**抽屉开合性能**（各 5 次开合，`dumpsys gfxinfo`）：

| | 玻璃 | 默认（基线） |
|---|---|---|
| Janky frames | **10.89%** | 4.44% |
| p50 | 10ms | 6ms |
| p90 | 16ms | 14ms |
| p99 | **32ms** | 20ms |

代价集中在"抓帧那一刻"：整个 View 树被软件 Canvas 重绘一遍到 1/8 位图。
这刚好超过 §9 Q5 定的 +5% 红线，**需要一次优化才能定案**。

优化方向（按性价比排序，尚未实施）：

1. **关闭抽屉时预热缓存**：抽屉收起后（动画结束、无其他动画）抓一次并缓存，
   下次打开直接复用 → 只有冷启动后第一次打开付费。
2. 抓帧改到 `post {}` 的下一帧之外，与抽屉动画错开。
3. 局部抓帧：只抓抽屉覆盖区域（当前也是全宽，因为面板要铺满高度）。
4. 实在不行退回配方 A（不做抓帧），但那就不是"玻璃"了。

### 11.4 踩到的三个坑

1. **背景太淡，玻璃隐形**。第一次切过去，背景只从 (247,248,251) 变到 (244,240,250)，
   卡片从 254 变到 251——肉眼为零。这不是参数没调好，是 §2.2 那条判据在真机上的兑现：
   **背景不有色，玻璃就是白做**。
2. **`AppBarLayout` 上的 `android:theme` 会挡住效果覆盖层**。原布局里写了
   `android:theme="@style/Theme.Wuminpy"`，等于给整个 AppBar 子树重新套一层基主题，
   `ContextThemeWrapper` 用 `applyStyle(force=true)` 盖掉父级，我们的 overlay 进不去，
   顶栏永远是实底白条。移除该属性（Activity 主题本身就是 `Theme.Wuminpy.NoActionBar`，
   颜色属性一致）后，顶栏才跟着玻璃走。
   **推广结论**：布局里任何给子树指定 `android:theme` 的地方，都是效果的盲区，
   全量覆盖前要 grep 一遍。
3. **抓帧把抽屉自己也画进去**。`decorView` 直接抓会连面板一起拍，
   所以 `frostBehind()` 逐个子 View 绘制并跳过面板本身，这一点不能省。

### 11.5 还差什么（下一轮）

- [x] 顶部与状态栏之间的色带（见 §11.7）
- [ ] 抓帧缓存优化，把 jank 压回 5% 以内
- [ ] 其余 14 个 Activity 接 `BaseEffectActivity`（编辑器要先确认 WebView 区域不透）
- [ ] `@color/app_*` 约 40 处容器色迁到 `?attr/colorSurfaceContainer*`（Phase 0.2）
- [ ] 卡片加 1dp 发丝 + 顶部高光（现在只有阴影，玻璃的"存在感"不足）
- [ ] 深色玻璃的对比度实测（目前目测可读，未量化）
- [ ] 弹窗 / BottomSheet 的 scrim 加深

### 11.6 跨设备验证：OnePlus PKR110 / Android 16

同一份 APK（`debug`）装到一加 PKR110（Android 16 / API 36，1080×2376，密度 408，arm64）再跑一遍。

| 指标 | Redmi Note 7 Pro（API 29，S660） | OnePlus PKR110（API 36） |
|---|---|---|
| 抽屉开合 jank（玻璃） | **10.89%** | **0.50%** |
| 抽屉开合 jank（默认） | 4.44% | 0.74% |
| p99（玻璃 / 默认） | 32ms / 20ms | 11ms / 13ms |
| 视觉观感 | 淡，背景色需要加重 | 明显，渐变和半透明都读得出来 |

三条结论：

1. **抓帧磨砂的开销是"低端机问题"，不是"方案问题"**。
   同一段代码，老机器 +6.5pp、p99 翻到 32ms；新机器落进噪声区间（0.5% vs 0.74%，
   玻璃甚至更低）。所以不是要不要做抓帧，而是**要不要给低端机加一层缓存/降级**。
2. **`RenderEffect` 在 API 36 上可用，但这版没用它**。
   两条路线不会互相冲突：真模糊是"实时、贵、仅新机"，抓帧磨砂是"一次性、便宜、全机型"。
   当前实现选了后者，好处是两端观感一致——真机上看到的就是同一套东西。
3. **targetSdk 28 在 Android 16 上的老式行为有可见痕迹**：
   顶部多出一条状态栏留白带（未做 edge-to-edge）。这不是玻璃的问题，但铺开前要一并处理，
   否则玻璃背景层会被那条白带截断。

**验证方式**：`adb -s <serial> install -r` + 抽屉开合 5 次 + `dumpsys gfxinfo <pkg>`，
两台机同一脚本、同一操作顺序。截图见 `_archive/effect-mock/op-*.png`。

### 11.7 顶部那条色带是怎么修掉的

现象：玻璃效果下，状态栏那一条恒为 `#FEFCF8`（实测 y=0..110），与下面的渐变断开。

**三次假设，前两次都被实测推翻**：

1. *以为是 `DrawerLayout` 的 `fitsSystemWindows`*。删掉后 `activity_container` 仍从 `y=120` 开始——
   真正拦住的是**系统把内容区排除在状态栏之外**（`decorFitsSystemWindows` 默认 true）。
2. *以为让状态栏透明就行*。改完顶部露出一块浅紫，查询窗口属性发现 `fmt=TRANSLUCENT`——
   透明状态栏露出的是**壁纸**，比原来更糟。
3. *真因有两个，是叠加的*：
   - **内容区没延伸到系统栏**：必须 `WindowCompat.setDecorFitsSystemWindows(window, false)`，
     而且**两种模式都要**。只在玻璃模式做的话，默认模式下顶栏会被状态栏盖住（实测标题完全消失）——
     这是这一轮最容易踩的坑：`fitsSystemWindows` 一删，两种模式都会失去原来的内边距。
   - **磨砂白被叠了两次**：`AppBarLayout` 和 `MaterialToolbar` 都写了
     `android:background="?attr/colorSurface"`。不透明时看不出，玻璃下两层各叠一次半透明白，
     比状态栏那条（只叠一层）亮 13 级，于是接缝还在。删掉 toolbar 那一层后完全连续。

修复后的验证：

```
玻璃 + 浅色：y=0..280 恒为 (247,243,253)，无跳变
玻璃 + 深色：y=6..260 从 (54,45,77) 单调到 (57,49,86)，无跳变
默认模式：内容区 y=400..1900 与底栏 y=2150..2330 相对改造前差异均为 0.0
抽屉开合：jank 0.99%，p99 14ms（与修复前同档）
```

**经验**：给页面加"透"的能力之前，先确认两件事——内容区到底有没有延伸到系统栏，
以及同一个半透明色有没有被父子两层各画一遍。这两件事在实色主题下都看不出来。



### 11.8 抽象收口：第三个效果「高对比」作为验收

问题：第一版只有两个效果（默认 / 玻璃），但"加第三个"要改 4 处——
`DrawerMenuConfig` 里两条写死的 `switchItem`、`DrawerSwitchHandler` 里两条
`ACTIONS.put(ID_EFFECT_*)` 加一份列死 id 的 `updateEffectSwitchStates`、
`ids.xml` 里每个效果一个固定 id、以及 `MainActivity` 里那些只服务于抽屉的接线。

改造后的分工：

| 层 | 负责 | 不认识任何具体效果 |
|---|---|---|
| `EffectRegistry` | 效果清单、当前值、槽位反查 | —— 唯一知道效果名的地方 |
| `EffectSpec` | 一条效果的形状（封面资源/背景/磨砂配方/图标） | ✅ |
| `BaseEffectActivity` | 套 overlay、`decorFits=false`、insets 补边 | ✅ |
| `FrostDrawerBinder` | 抽屉抓帧磨砂接线（任意 DrawerLayout + 面板） | ✅ |
| `DrawerMenuConfig` | 按注册表**循环生成**菜单项，槽位 id 来自 `nav_effect_0..5` 池 | ✅ |
| `DrawerSwitchHandler` | 按**槽位**分发单选、写配置、重建 | ✅ |
| 页面（`MainActivity`） | 三行：`installBackdrop` / `applySystemBarInsets` / `FrostDrawerBinder.bind` | ✅ |

验收方式：**加「高对比」效果，看要动哪些文件**。

实际只改 `host-config`：`colors_effect.xml`（+5 色）、`values-night`（+5 色）、
`themes.xml`（+1 个 ThemeOverlay）、新增背景 drawable 与图标、`EffectRegistry` 加一条。
**`app` 模块一行没动**（改造 `app` 的那几处属于抽象收口本身，不属于新效果）。

效果表现（真机验证）：切到「高对比」后背景变纯白、无渐变、卡片不透明，
`effect_id` 落盘为 `high_contrast`；切回玻璃后 `effect_id=glass`，
抽屉开合 jank 1.24% / p99 15ms。

### 11.9 全部收口：一处定义，全局生效

上一版还有两处"要到处改"的地方，这一版都收掉了。

**① 颜色不再直连资源，全部走语义槽位。**

迁移前：布局/drawable 里有 40 处直连 `@color/app_surface_container*`、
`@color/app_outline_variant`、`@color/theme_outline*`——这些是资源引用，
`ThemeOverlay` 改不到，换效果时它们不动，界面就会"只变一半"。

做法：

1. 在 `Theme.Wuminpy` 里把槽位定义一次：
   `colorSurfaceContainer` / `colorSurfaceContainerHigh` / `colorOutlineVariant`
   → `@color/theme_surface_container*`（值 = 原来的 `app_*`，所以默认观感不变）。
2. 脚本把 21 个文件里的直连引用换成 `?attr/...`（布局 + drawable，`values/` 不动）。
3. `bg_frost_drawer` 的底色也从 `@color/theme_drawer_surface` 改成 `?attr/colorSurface`。

结果：`grep -r '@color/app_surface_container' res/` 为空；改效果只需要改 ThemeOverlay。

**② 背景层和系统栏不再由页面自己管。**

- 默认效果也给了 backdrop（= 原来的 `bg_frost_bg`），于是**所有效果都有背景层**，
  `activity_main` 里的 `android:background="@drawable/bg_frost_bg"` 删掉了。
- `BaseEffectActivity.onContentChanged()` 自动把背景铺到内容根容器。
- 系统栏内边距默认由基类统一补（整块内容下移，与改造前一致）；
  需要"顶栏铺到状态栏下面"的页面才调 `applySystemBarInsets(...)`。
- 13 个 `AppCompatActivity` 子类全部换成 `BaseEffectActivity`，
  编辑器 / 日志 / 设置 / 关于 / 插件 / AI 配置都跟着生效。

**验收（OnePlus / Android 16）**：

| 检查 | 结果 |
|---|---|
| 默认模式首页 vs 最初版本 | 顶栏 0.0、内容 0.03、底栏 0.29（整体 0.62，均为抗锯齿级） |
| 玻璃模式首页 | 状态栏到顶栏连续，无接缝 |
| 玻璃模式「更多设置」 | 背景渐变 + 半透明卡片 + 内边距正确 |
| 玻璃模式「编辑器」 | 代码区实底可读，顶栏/符号栏跟随效果 |
| 抽屉开合 jank | 0.00%，p99 11ms |

**剩下真正需要"改多处"的，只剩两类，都不是效果系统的问题**：

- 新增**页面**时要决定它有没有 app bar / 侧栏 / 底栏（调一次 `applySystemBarInsets`），
  这是页面结构信息，无法从效果层推断。
- `@color/app_nav_item_tint`（底部导航选中色）是 ColorStateList，属于品牌强调色，
  效果不改变强调色，所以刻意留着。

### 11.10 最后四个非 AppCompat 页面收进来

上一节留下 4 个 `extends Activity` / `ComponentActivity` 的页面。这一节把它们收进来：

| 页面 | 原基类 | 处理 |
|---|---|---|
| `BuildApkActivity` | `Activity` | 改继承 `BaseEffectActivity`（主题 `Theme.Wuminpy.NoActionBar`，AppCompat 兼容） |
| `RecordActivity` | `Activity` | 同上（主题 `Theme.Wuminpy`） |
| `TriggersActivity` | `Activity` | 同上 |
| `TerminalActivity` | `ComponentActivity`（Compose） | 改继承 `BaseEffectActivity`，`setContent` 不受影响 |

`merminal` 与 `automation` 两个模块此前不依赖基座，各补了一条
`implementation(project(":host-config"))`。

**顺带修掉一个玻璃的副作用**：弹出菜单（`PopupMenu` / 气泡）底板用的是
`?attr/colorSurface`，玻璃下变成半透明，菜单压在代码上文字完全读不了（真机复现）。
处理方式是在玻璃覆盖层里单独接管 `popupMenuBackground` →
`@drawable/effect_popup_solid`（97% 不透明底板 + 12dp 圆角）。
菜单这类"贴着内容浮起的小面"必须有自己的一条不透明槽位，不能直接复用页面表面的半透明值。

**验证情况**：

- `TerminalActivity`：真机截图通过（终端黑底、状态栏与内容不被遮挡、无崩溃）。
- `BuildApkActivity` / `RecordActivity` / `TriggersActivity`：用临时 `android:exported`
  直接 `am start` 启动，crash buffer 里 **0 条 FATAL**，随后已撤销该临时改动并重新出包；
  但验证时设备被其他应用占用，没有截到这三个页面的图，需要人工抽查一次。
