# 更新日志

> **记录缺口**：v2.3.0 ~ v2.6.4 期间没有逐条记录（该阶段改动集中在桥接性能、组件与插件体系）。
> 当前发布版本以 `app/build.gradle.kts` 的 `versionName` 为准；用户可见能力的历史汇总见
> [`docs/版本历史.md`](docs/版本历史.md)。下面从 v2.6.5 起恢复逐条记录。

## v3.1.0（2026-12-30）

累积更新，详见 [`release-notes-v3.1.0.md`](release-notes-v3.1.0.md)。

### 离线文档与学习指南
- App 内新增主题感知的离线文档中心，跟随主色、背景预设和日夜间模式。
- 新增 Wumin UI 十章与 Python 基础八章学习指南，包含可运行示例、动手修改和小练习，增加折叠参考答案。
- 优化文档首页与移动端阅读：宽表横向滚动、紧凑排版、主题预注入；修复返回/退出、代码行选择和复制反馈。

### 悬浮窗
- 新增统一入口 `wumin.floaty`（`Window/show/show_all/hide_all/windows`），普通脚本主体结束后自动处理事件，最后一窗关闭才退出；异常/取消时回收窗口。
- 界面页与 App 共用 UiHost/调度器，App 退出关闭所属窗口，路由切换默认保留、可 `scope=page.scope` 跟随页面；`FloatApp` 支持同步/分帧挂载。

### UI 框架
- 修复监听器、动画、路由、弹窗和生命周期观察器的释放/取消；`Computed`、`Show`、`For`、Lazy 在重入、失败回滚与销毁边界下保持一致。
- 批次合并属性/结构更新，同步读取仅提交相关队首，工作线程写入顺序与宿主关闭唤醒更稳；补齐控件归属、`with` 追加、`ViewStub`/`For` 重入和回滚保护。
- 优化启动链、批量创建、属性批次、For 列表、Styled Text 工厂、布尔可见性批量更新和分帧预算。

### 无障碍自动化
- 节点缓存改为有界副本并统一回收节点/窗口句柄；悬浮节点检查器启停改为主线程状态机并返回真实结果。
- IPC 未知命令/异常返回明确错误；客户端加锁与超时；`wait_for_query` 支持多任务隔离、长轮询和并发合并。
- 优化查询/树导出/事件缓冲/等待/诊断统计；修复常亮、按键、手势看门狗、分页和快照投影。

### 组件与桥接
- 完善预编译包安装、加载与清理（Pillow、NumPy、OpenCV、ONNX Runtime），支持暂停/继续、断点续传和卡片内进度。
- 修复 OpenCV 5.0 动态库加载与符号链接残留；桥接优化显式签名、批量调用点缓存和包装类返回转换，`batch_8` 约 27.8→10.5 µs。

### MCP、录制与界面
- 完善应用内控制、MediaProjection、录制、看门狗、shell 进程组回收和两阶段超时。
- 优化悬浮球玻璃 HUD、拖动/吸边/旋转；新增启动画面和 Android 12+ SplashScreen 衔接。

## v3.0.0（2026-12-26）

大版本更新，详见 [`release-notes-v3.0.0.md`](release-notes-v3.0.0.md)。

### Python UI
- `wumin.ui` 统一入口与新框架，移除 `wumin_ui2`；新增主题令牌、控件、Scaffold/导航、Lazy 系列、XML include/merge、共享转场、状态恢复和 UI2 迁移工具。
- 新增 UI 启动/帧调度/代理/懒加载性能优化与重建、框架测试；修复系统深浅色切换时主题令牌缓存不失效。

### 桥接与运行时
- 新增 `wumin.shared_buffer`、`wumin.jtypes`、显式签名绑定、原生句柄代理与 FastInvoke 免装箱快路径；`wumin.*` 包统一重组。
- 统一 Python 执行入口、DAP 调试接入与任务资源生命周期；新增 MCP `runtime_get_resources`、资源诊断与超时重试。
- App 内 DAP 会话/断点共享、Shizuku 终端代理、悬浮/虚拟屏 UI 调试、保活 JobScheduler 守护、可选默认语音助手与 MCP `ui_assist_dump`。

### 文档中心
- App 主工具栏文档入口升级为 Material for MkDocs 离线文档站：WuminPy 产品主页、能力与真机截图、桥接框架 API 六章；资源随 APK 打包，不依赖网络。
- 文档布局实时跟随 App 当前 Accent/Bg 预设与日夜模式；旧版 WebView 代码/选择按钮、返回历史和主题注入均做了兼容处理。
- 修复站内切换文档时先闪一下静态默认玫红再恢复 App 主题：HTML 响应在交给 WebView 前就写入当前 scheme、首帧 CSS 令牌并锁定 Material palette，加载后的脚本再用同一份主题快照校准。
- App 内文档改用更紧凑的手机阅读比例：正文约 14px、行高 1.72，文章导语与标题同步收小，首页主标题约 32px 并收紧两行间距离；蓝色顶栏的 21.6px 标题、48px 高度和图标点击区保持不变，行内代码与代码块单独兜底可读性。独立网页版不受影响。
- 收紧 App 内手机文章页的左右留白：「桥接框架」总览与 API 章节只保留 16px 手机边距，去掉内容容器额外叠加的一层缩进，标题、正文、提示块与表格边界和首页卡片对齐，表格可用宽度增加约 27px。
- 修正代理释放文档的过时诊断示例：当前原生引用持有者是 `_JniObject`，打印为 `live`/`released` 状态；已删除的 `OBJREF`/`PYREF` 字符串句柄不会被桥接识别，传 `str(...)` 或 `"OBJREF:NULL"` 给 `release_object` 不会释放对象，仍应直接传 `__proxy__.ref`。
- 补充继承 Java 类的构造器文档：位置参数先由桥接匹配并自动调用父类构造器，再执行 Python `__init__`；不能通过 `super().__init__` 手动重调父构造器，`_java_super` 只用于父类方法。明确关键字参数不参与 Java 匹配、无匹配时回退无参构造器，以及额外 Python 参数可能导致父构造器走无参回退。
- 文档中心交互修正：顶部原生大返回按钮直接退出文档中心，系统返回键/手势仍逐级回退 WebView 历史。代码块开启行锚点，行选择按钮改为实心主色+反白图标，进入模式后点击代码行可高亮完整整行；复制成功提示从黑底同色字的直角框改为跟随主题的圆角胶囊「✓ 已复制」，日/夜均清晰可读。
- 新增 Wumin UI 使用指南十章（总览与快速开始、布局/尺寸/样式、基础控件、状态/派生值与事件、条件/动态列表/组件、长列表与模板、App/路由/页面、主题与动画、对话框与导航控件、异步/资源/扩展），并接入离线文档中心十项导航与产品主页独立入口。文档以当前 `wumin.ui` 公开导出、实现、回归和 App 内置 56 个 UI 示例为准，新增 41 个可复制 Python 示例（当时全站 98 个 Python 代码块通过语法解析）与主题日/夜预览截图；校验器当时扩展到 649 项，覆盖十章齐全、导航顺序、页内链接与关键 API/行为契约。明确标注 `PasswordInput` 需显式掩码、`Show(mode="mount")` 保留状态、弹窗多值载荷为单个 tuple、`NativeView` 不自动桥接任意事件等边界，并对 `run_in_thread`、`LazyList(update=...)`、`LazyTextList` 等未独立回归入口保留实验性说明。
- 新增 Python 基础指南八章（运行第一段 Python、变量/数字/字符串/格式化、列表/元组/字典/集合、流程控制与函数、类/数据类/with、模块/异常/文件、异步与线程、从脚本到小项目的 JSON 记事本），放在离线文档中心 `Wumin UI` 之前，并把产品主页开发者区调整为四张响应式指南卡（宽屏四列、平板两列、手机单列）。按 WuminPy 当前 CPython 3.14.2 环境写明新建/运行/脚本日志、终端 `python3` 与 pip、后台脚本不可依赖 `input()`、`cwd=/` 与脚本路径定位、异常与文件权限、纯标准库项目可在终端和 App 共用数据等真实边界；手机窄屏表格的短 token 保持完整，长命令在空格处折行。新增 49 个 Python 示例（全站 147 个 Python 代码块语法通过，除故意错误示例外均在桌面或设备运行时执行验证）。校验器扩展到 857 项、26 个页面，更新离线资源（74 个文件）与日/夜预览；JSON 记事本经内置终端完成增删改查和错误分支，并由 App 后台运行读取同一数据文件复验。

### 悬浮窗
- 优化 App 内置悬浮球：可见内盘收至 44dp（48dp 触控域），五个扇形入口 48dp；改为玻璃底与霓虹描边的科幻 HUD 造型，玻璃/面板底色跟随当前主题背景表面与明暗（浅底浅色玻璃配深色图标、深底暗色玻璃配亮霓虹），主描边、高光与图标颜色从当前 Accent 主题色实时派生，五个入口使用主色近邻类似色，工具箱面板同步跟随背景与主题色，切换主色、背景预设或日夜间后自动刷新。尺寸/半径/动画由固定 px 改为 dp，阴影与间距统一。展开/收起改为单个时长 220ms 的 ValueAnimator，支持锚点、点击空白、返回键和动作完成后收起，取消旧动画不再残留延迟 Handler。
- 拖动使用系统 touch slop、按帧合并 WindowManager 更新、单动画贴边并适配系统栏/刘海；API 26-29 在窗口挂载后读取真实 WindowInsets，不再按横竖屏硬编码导航栏高度（手势导航隐藏导航条时，竖屏底部与横屏右侧可拖到屏幕边缘）。左右停靠时轻微向屏幕外侧嵌入 2dp（并申报系统手势排除区域，避免 MIUI 边缘返回手势抢走拖动），落位采用先滑到停靠点再向外嵌入并衰减回弹的轨迹。保存贴边侧与纵向比例，隐藏/重启后恢复。贴顶/贴底时扇形张角自动收窄并动态放大弧线半径（设窗口内上限），保持按钮间距且不出屏；旋转后在布局提交后校准实际窗口偏移并恢复。工具箱退出同步关闭持久化开关，贴边动画中断会立即落到停靠边，窗口挂载/移除用显式状态防止同帧竞态；展开菜单改为在常驻小球窗口上叠加透明扇形层，收起淡出后只移除扇形层，不再摘除/重加小球，避免大小窗交接闪动，同时隐藏入口并保持透明直到下次展开。
- 工具箱移除 UI 线程同步 `dumpsys`；根据无障碍连接状态明确显示前台包名或不可用原因，可用时复制包名并跟随主题排版，补齐 Toast 反馈与异常保护。

### 启动画面
- 对齐桌面图标的深蓝 `#1A1D2E`、白色 W、蓝色下划线与黄色圆点，冷启动系统预览窗展示完整图标（深蓝圆角底 + 白 W + 蓝下划线 + 黄点）：Android 12+ 接入官方 SplashScreen API 的 `windowSplashScreenBackground` / `windowSplashScreenAnimatedIcon`，并按系统放大的图标尺寸衔接；旧系统用主题 `windowBackground` 预览窗。应用首帧后由 `SplashOverlayView` 无缝接管：大图标收缩为桌面图标样式圆角方块并露出当前主题背景（米白/深色/背景预设），网格、光晕/扩散圆环、下划线和字标后缀跟随当前 Accent 派生（下划线由品牌蓝过渡到主题色），`Wumin.Py` 字标与 `PYTHON · ANDROID · AUTOMATION` 副标题浮现，最后与首页交叉淡入；动画等窗口入场动画完成后起跑，支持点击跳过。启动期间延迟显示悬浮球，内置资源同步不再弹独立进度框而由启动画面底部显示呼吸状态；结束后原样恢复状态栏/导航栏颜色与图标明暗（浅色主题保持深色图标），旋转/换主题等重建不重播启动动画。

### Android 平台与发布
- `minSdk 26`、`targetSdk 36`；适配 Android 16 独立 APK 的共享存储、通知权限、前台服务权限与 edge-to-edge。
- 修复独立 APK cacert 重复条目与 LD_PRELOAD 子进程启动；恢复 mergeAssets 清理，移除重复打包的 Python 源码。
- 清理无用资源、lint 基线、冗余 SDK/Locale 分支；公开文档采用白名单，内部开发材料不进入公开树。

### 性能与可靠性
- 日志环形缓冲与增量渲染、文件浏览器单线程/去抖、属性/尺寸/颜色/主题/宿主指标缓存、AI 工具去冷却与参数序列化去重。
- Python/LSP 初始化进程级协调，修复 Activity 重建丢失初始化；文件浏览器/观察者竞态、termRead EOF 与更新器静默/下载并发问题修复。

## v2.6.6（2026-12-12）

紧急修复版，详见 [`release-notes-v2.6.6.md`](release-notes-v2.6.6.md)。

- 关闭正式包 R8，修复 Python 按类名反射调用的 AndroidX 类被裁剪后 `wumin.ui` 导入即崩的问题。
- 用户脚本界面固定在浅色基准，不再跟随宿主日/夜与背景档导致夜间深底深字。
- 正式包体积因关闭 R8 增至约 67 MB；补充页面外壳钩子与脚本浅色约定文档。

## v2.6.5（2026-12-12）

### Java ↔ Python 桥接性能

正向调用（Python → Java）从发布版 5.4~12 µs 降到 **0.84~3.9 µs**；Java → Python 回调从
8.87 µs 降到 **5.7~6.0 µs**。完整基线、测量方法与逐组件分析见
`docs/archive/bridge-architecture-report.md`。

| 用例 | 发布版 2.6.4 | 现在 |
|---|---|---|
| 空静态调用 | 5.40 µs | 1.24 µs |
| 静态带 2 个 int | 12.03 µs | 1.00 µs |
| 实例无参 | 9.17 µs | 1.51 µs |
| 静态字段读 | — | 0.84 µs |
| 返回 Java 对象 | — | 2.79 µs |
| 构造对象 | 6.90 µs | 3.20 µs |
| Java→Python 回调 | — | 5.7~6.0 µs |

- 静态字段描述符下沉到 C 类型，字段读取 1.78 → 0.84 µs。
- 对象构造合并为一次 C 调用；`JavaObject` 的 `ref` 改槽位存储，构造与返回对象再降 15~18%。
- 回调路径按调用点缓存 ref + 方法名、合并包装类判定，回调段 11.5 → 7.9 → 5.7 µs 逐轮下降。
- 方法级 GIL 白名单：`SystemClock` 等只读时钟降 40%；纯函数白名单持锁调用，省掉每次约 890 ns 的 GIL 往返。
- Python `str` 按内部表示直构 `jstring`，字符串参数降 8~9%。

### 修复

- 编辑器文件树改为「默认折叠 + 引导线」：
  - **默认折叠**。此前每个目录都 `isExpanded = true`，300dp 的抽屉里整棵树全展开，
    `__pycache__` 之类的目录瞬间把根级条目挤出屏幕。
  - **自动展开当前文件所在路径**（`expandPathToCurrentFile`），其余保持折叠。
  - **层级引导线**（`IndentGuideView`）：每层一条 1dp 竖线 + 本行一段横线，形成 `├─` 连接。
    只有缩进时，深层条目看起来只是"稍微偏右"，读不出父子关系。
  - **修掉深度多算一级**：合成的工作区根节点不显示，却仍被设成顶层节点的 `parent`，
    导致 `getDepth()` 把每个顶层项算成 depth 1，整棵树永远多缩进一级、每行左边多一条
    不该有的引导线。

- 编辑器文件树的层级读不出来：缩进用的是 `getDepth(node) * 20`，**20 是裸像素不是 dp**，
  在 440dpi 屏上每层只有 7.3dp，深一层看起来只是"稍微偏右"，且换到低密度屏又会变宽。
  改为 `@dimen/code_tree_indent`（12dp）。同时给文件夹加了展开/折叠箭头（文件用
  `INVISIBLE` 占位保持对齐），此前只能靠缩进判断层级、且无法一眼看出能否折叠。

- 编辑器文件抽屉在非 Git 目录下出现两个空壳卡片：顶部一条 22dp 空条、底部一张只有「Git 操作」
  标题、没有任何按钮的空卡。原因是只隐藏了卡片里的 7 个文字/按钮，没隐藏卡片本身，于是卡片
  保留 padding 继续占位，白占抽屉约 128dp（文件树少 1.7 行）。现在改为整卡隐藏，
  「工作区」标题上移 48dp、文件树多出约 94dp。方案与测量见
  `docs/archive/editor-drawer-bottomsheet-plan.md` Step 0。

- 编辑器白屏兜底：部分设备（MIUI + 旧 WebView）上 WebView 沙箱渲染进程启动失败时，页面不会报错、只会一直白屏，
  且 WebView 自身不会重试。现在 4s 未就绪先自动重载一次（偶发失败可自愈），再等 5s 仍未就绪才显示
  「编辑器引擎未启动」，提供重试与**纯文本查看**降级（等宽、只读、可复制），并立即显示文件名。
  根因与验证见 `docs/archive/design-system-history.md` 的 Wave 1 实施记录。

- 修掉两处「把 global ref 当 local ref 删除」导致的进程 abort。
- 代理回调异常按进程分流：脚本进程直接退出，主进程降级处理（此前被误判为引擎死锁）。
- `PythonRunner.stopNativeScript` 抛 `UnsatisfiedLinkError`，导致脚本池槽位永不归还、攒满 5 个后所有脚本任务卡死。
- `PythonScriptService` 的 `onActivate` / `onStartCommand` 竞态：`run_id` 有值但脚本永不执行。
- `ObjectRegistry` 淘汰从不生效（只淘汰 WEAK 条目而无人创建 WEAK），导致每次 `store` 全表扫描并刷错误日志。

### 构建

- `apk-builder-core` 不再把 `apksigner.jar` 的绝对路径写死。改为按
  `APKSIGNER_JAR` → `ANDROID_HOME`/`ANDROID_SDK_ROOT` → `local.properties` 的 `sdk.dir`
  依次解析，取 build-tools 中版本最高且非预览版的那一份；找不到时报明确错误而不是
  `IdentityTransform` 的路径不存在。
- `gradle.properties` 移除机器相关的 `android.aapt2FromMavenOverride`（原值指向 Linux
  绝对路径），并去掉重复定义的 `org.gradle.jvmargs`。需要覆盖的机器配置到本机
  `~/.gradle/gradle.properties` 或用 `-P` 传入。

### 文档

- 修正 `docs/` 下四个文件的乱码文件名（`使用手册.md`、`版本历史.md`、`性能基线.md`、
  `操作录制.md`），此前 `docs/README.md` 与 `tools/build_docs.py` 的链接与排序全部失配。
- 新增 `docs/archive/bridge-architecture-report.md`：桥接框架地图、逐组件成本、优化空间与改动影响面。
- 新增 `tests/bridge/verify.py` 统一验证入口（`--mode fast|full|bench`，替代 `tests/bridge/run_all.py`；全量测试总入口仍是 `tests/run_all.py`）。
- 新增 `docs/archive/effect-system-plan.md`：界面效果系统（玻璃 / 一键切换 / 可扩展抽象）设计方案，
  含真机实测数据与两套磨砂配方。

### 修复

- 编辑器「更多 → 打包单文件」此前没有接处理（`else -> {}`），点了没反应。
  现在通过 core-api 的 `ApkBuildNavigation`（`AppServiceInstaller` 注册）打开打包页并带上当前文件。
  跨模块调用沿用 `TerminalNavigation` 的既有做法，没有新增机制。
- `BuildApkActivity` 在拿不到脚本/工程参数时会直接 `finish()`，用户看到的是"点一下闪没了"。
  改为先 Toast 说明原因再关闭。

### 界面效果（玻璃，试做）

- 新增效果抽象：`EffectSpec` / `EffectRegistry` / `EffectManager` / `BaseEffectActivity`（`host-config`），
  效果以 `ThemeOverlay` 叠加，页面代码不含任何 `if (glass)` 分支。
- 抽屉 → 外观与通知 新增「默认效果 / 玻璃效果」单选，切换即重建生效，持久化在 `wuminpy_settings`。
- 抽屉抓帧磨砂（配方 B）：开抽屉时抓一帧 → 1/8 → 模糊 → 提饱和 1.7× → 叠白 9%，只算一次。
- 首页卡片/顶栏/底栏改走 `?attr/colorSurface`，玻璃下自动半透明；`AppBarLayout` 上
  `android:theme="@style/Theme.Wuminpy"` 会重套基主题、挡住效果覆盖层，已移除。
- 实测：默认效果下与改动前逐像素对比 0 差异（顶栏/卡片区域平均差异 0.00）；
  玻璃下抽屉开合 jank 10.89% vs 基线 4.44%（p99 32ms vs 20ms），代价集中在抓帧那一刻。
- 修掉玻璃效果下状态栏那条断开的色带：内容区改为延伸到系统栏（`setDecorFitsSystemWindows(false)`，
  两种模式都做），并删掉 `MaterialToolbar` 上重复的 `?attr/colorSurface`（父子各叠一层半透明白会留接缝）。
  修复后顶部 y=0..280 无跳变，默认模式内容区与底栏相对改造前差异 0.0。
- 效果系统收口为注册表驱动：抽屉菜单项由 `EffectRegistry` 循环生成、开关按**槽位**分发、
  系统栏内边距与抽屉抓帧分别收敛到 `BaseEffectActivity` / `FrostDrawerBinder`，
  页面侧只剩三行接线；`app` 模块不再出现任何效果名或效果 id。
- 新增第三个效果「高对比」（纯色面 + 加深描边，去掉渐变与半透明），
  用于验收抽象：只改 `host-config`，`app` 模块零改动。
- 颜色引用全部收口到语义槽位：`Theme.Wuminpy` 里定义一次
  `colorSurfaceContainer / colorSurfaceContainerHigh / colorOutlineVariant`，
  21 个布局/drawable 文件里的直连 `@color/app_*`、`@color/theme_outline*` 换成 `?attr/...`，
  此后切换效果只需要改 ThemeOverlay，不再需要逐文件替换。
- 背景与系统栏统一到基类：默认效果也使用背景层，页面不再自带底色；
  `BaseEffectActivity` 自动铺背景、默认补齐系统栏内边距；13 个 `AppCompatActivity`
  子类（编辑器/日志/设置/关于/插件/AI 配置等）全部改为继承它，效果覆盖全应用。
- 最后 4 个非 AppCompat 页面（打包 / 操作录制 / 定时与事件 / 终端）改继承 `BaseEffectActivity`，
  `merminal` 与 `automation` 补上 `host-config` 依赖；效果至此覆盖全部页面。
- 修掉玻璃下弹出菜单透字：菜单底板改用独立的不透明槽位（`popupMenuBackground`），
  不再复用半透明的页面表面色。
- 验收：默认模式首页与改造前逐像素一致（顶栏 0.0）；玻璃模式「更多设置」「编辑器」「终端」正常；
  抽屉开合 jank 0.00%，p99 11ms。

## v2.2.3（2026-11-20）

- 应用切换录制改为「停留 1.2s 确认」，过滤系统中转页与界面重建造成的多次 launch。
- 长按改为仅记录系统真正上报的长按事件（部分界面会记成点击），文档写明限制；移除不可靠的触摸时长推断。

## v2.2.1（2026-11-20）

- 录制补齐：前台应用切换记录为 `auto.launch(...)`；长按按触摸时长识别并生成 `longClick`；应用切换去抖、布局刷新型滚动不再误录。
- 新增悬浮录制按钮（`RecordFloatyService`）：可拖动，蓝「录」/红「停」，一点开始再点结束并生成脚本；页面入口与 MCP `record_floaty` 均可开关。
- 修复录制页状态不及时刷新、录制中重复点「开始录制」会覆盖当前录制的问题。

## v2.0.1（2026-11-20）

- 录制页状态改为「录制中/空闲 · 已录 N 步」，不再显示原始 JSON；桥接测试补 3 项录制用例（33/33）。

## v2.0.0（2026-11-20）

- 新增操作录制：无障碍事件采集点击/长按/输入/滚动，去重后生成 `wumin.auto` 脚本（文字/描述/id 优先、坐标兜底、自动 sleep）。
- 入口：侧边栏「操作录制」；MCP `record_start/record_stop/record_status`；Python `wumin.util.record`。
- 真机验证：录 3 步 → 生成脚本 → 语法校验 → 回放成功进入目标页面；全量 8 组回归通过。

## v1.9.4（2026-11-20）

- 新增 App 内「定时任务」页面（侧边栏入口）：触发器列表、启用开关、立即执行、删除、新增（interval/daily/event）、清空、最近 20 条事件；真机验证新增→到点执行→上次/下次时间更新正常。

## v1.9.3（2026-11-20）

- 修复触发器：脚本改在主线程启动、interval 首次等待一个周期、前台服务幂等启动（不再递归重启）、进程内存活时每秒自查到期任务（摆脱非精确闹钟漂移）。
- 修复无障碍误报：启动时不再弹「无障碍未连接」toast（系统重绑延迟会误判），只写日志，真正用到时由 require_service 报错。
- `events_wait` 支持 `since_seq`，默认返回最近一条事件；新增 `trigger_test.py` 与 8 个 MCP 工具用例，8 组回归全绿。

## v1.9.0（2026-11-20）

- 新增事件总线：屏幕/充电/网络/通知/前台应用/触发器事件，支持 `wumin.util.events` 与 MCP `events_*`。
- 新增定时触发器：interval / daily / event 三种，AlarmManager 调度 + 开机恢复 + 前台服务保活，MCP `trigger_*` 与 `wumin.util.schedule` 管理。
- 新增自动化测试 `trigger_test.py`，桥接测试覆盖 8 个新工具。

## v1.8.2（2026-11-20）

- 性能：`wumin.util.images` 延迟加载 OpenCV 栈，只截图时导入从 ~49ms 降到 ~3.5ms。
- 性能可观测：App 启动耗时、UI 脚本首帧耗时写入 App 日志（可用 logs_read 查看）。

## v1.8.1（2026-11-20）

- 无障碍提示改为一次性 Toast，不再发常驻通知；设置里仍启用时不再误报“已断开”。
- 启动时清除历史版本遗留的无障碍通知。

## v1.8.0（2026-11-20）

- MCP 新增 4 个工具：`download`（二进制下载到手机）、`clipboard`（读写剪贴板）、`notify`（系统通知）、`apps_list`（可启动应用列表）。
- 新增 `wumin.util.notify` Python API（post/cancel），脚本一行即可发通知。
- 配方扩充到 10 个：剪贴板监听、屏幕 OCR 盯关键词、批量应用截图归档。
- 桥接测试覆盖上述 4 个新工具。

## v1.7.3（2026-11-20）

- 修复无障碍误报通知：启动后延迟 6 秒二次确认，服务连上自动撤销提醒。

## v1.7.2（2026-11-20）

- 无障碍服务与 IPC 增加生命周期日志（App 外部私有目录 auto_service.log），无 adb 也能定位断连。
- 测试总入口新增无障碍等待与提示，避免重装/重绑窗口期误判。

## v1.7.1（2026-11-20）

- 新增无障碍健康检查：设置里启用但服务未连接（进程被杀后常见）时发通知，点击直达无障碍设置。
- 实测背景：SIGKILL 进程后系统未自动重绑无障碍；普通后台不受影响（前台服务保持 MCP 可用）。

## v1.7.0（2026-11-20）

- 可靠性：floaty 全部 WindowManager 操作改到 UI 线程，close_all 不再跨线程 removeView。
- floaty.show() 同步等待真实显示（最多 0.6s），返回后 position() 立即准确；失败抛 RuntimeError 不再静默。
- 悬浮窗加入 App 生命周期：脚本启动/界面销毁时自动清理遗留窗口。
- MCP 常驻：新增前台服务 McpKeepAliveService，MCP 开启时保持进程存活，进程被杀后不再失联。
- 无障碍被系统关闭时发通知提醒，点击直达无障碍设置。
- 新增 floaty 生命周期测试与 floaty.pyi 类型存根。

## v1.6.0（2026-11-20）

- 新增自动化配方合集 example/08_recipes：等待后点击、表单自动填写、安全点击（包名白名单+危险词黑名单）、列表批量处理、OCR 全文扫描、悬浮窗控制台、通知栏关键词过滤。
- 每个配方自包含、默认 DRY_RUN，改顶部常量即可复用。

## v1.5.1（2026-11-20）

- 修复 floaty 悬浮窗不显示：show() 传给 Java 的是 ViewElement 而非 View，异常在 UI 线程被吞掉。
- 拖动/贴边/锁定实测：拖动位移正确、左右贴边 61px、draggable=False 不动、close_all 跨脚本清理。

## v1.5.0（2026-11-20）

- 新增悬浮窗模块 wumin.ui.floaty（类 AutoJS floaty）：check_permission / request_permission / show / panel / close_all。
- Java 侧 FloatyWindow：TYPE_APPLICATION_OVERLAY 添加/移除/移动，标题栏拖动、贴边、跨脚本 close_all。
- 新增示例 61_floaty_demo.py：可拖动悬浮面板 + 计数按钮。

## v1.4.7（2026-11-20）

- 新增多设备适配层 wumin.util.adapt：device_profile（分辨率/密度/厂商/SDK/宽屏）、set_design + scale/region 坐标缩放、find_any 多候选、tap_text/tap_any 控件→OCR 兜底点击。
- 设备自检脚本 device_check.py：无障碍/节点/截图/OCR/手势一次检查。
- 适配层测试 11/11 通过（缩放、区域、多候选、点击回调、OCR 兜底）。
- 新增示例 60_adapt_demo.py。

# 更新日志

## v1.4.6（2026-11-20）

- 新增 allNodes() 全节点辅助；无障碍测试套件补齐多 App、按键/通知、性能用例。
- 性能实测（1570 节点页面）：精确查找 4.1ms、包含查找 3.7ms、全量遍历 58ms、waitFor 超时精度 ±2ms。
- 多 App 回归：B站/系统设置正常（节点 140/133），微信屏蔽无障碍树（OCR 兜底 29 条）。

# 更新日志

## v1.4.5（2026-11-20）

- 事件监听修复：首次启动不重放历史事件；新增 onKeyDown / onKeyUp。
- 按键实测通过：音量键按下被 onKeyDown 收到（keycode 25）。
- 按键/通知套件 5/5 通过。

# 更新日志

## v1.4.4（2026-11-20）

- OCR 区域识别：recognizeTextRegion / recognizeTextItemsRegion / findText / findAllText，区域识别约快 3.5 倍，支持方向矫正与模糊匹配。
- 修复 wumin.cv.find_image 的 scales 崩溃。
- keyCode 修复：常见键映射到全局动作，失败不再假报成功；onKeyEvent 加日志便于排查物理按键。
- 通知事件、全量无障碍事件实测通过。

# 更新日志

## v1.4.3（2026-11-19）

- 新增 AutoJS 风格视觉接口：`wumin.util.images`（captureScreen/readImage/findImage/findImageAll/findColor/findColorAny/pixel/findShape/findFeature）与 `wumin.ocr.recognizeText/recognizeTextItems`。
- 修复 `wumin.cv.find_image` 的 `scales` 未定义崩溃。
- OCR 默认 max_side 提到 1600，全屏识别准确率提升（AUTO_TARGET 可正确识别）。
- 真实 App 实测：抖音截图 OCR 成功识别中文界面文字。

# 更新日志

## v1.4.2（2026-11-19）

- 无障碍对标 AutoJS Pro：选择器新增 bounds/index/visibleToUser/filter/findOnce、子树查找；动作新增 copy/cut/selectAll/press/scrollUp/scrollDown/waitForActivity/waitForPackage/setScreenMetrics。
- 新增 events 事件监听（click/scroll/long_click/window_state_changed/notification/key），服务端事件环形缓冲 + Python 轮询分发。
- 修复 waitFor 与选择器 waitFor 的命名冲突（AutoJS 语义 waitFor(timeout) 生效）。
- 端到端测试：选择器/动作 25 项、事件 6 项全过。

# 更新日志

## v1.3.4（2026-11-19）

- 修复 RecyclerView 动态插入大量条目崩溃（ViewHolder 池复用已挂载视图）。
- 新增 UI 暴力测试套件：控件矩阵、极端布局、事件风暴、Lazy 边界（tests/ui）。

# 更新日志

## v1.3.3（2026-11-19）

- 新增复杂示例「任务看板」：标签页筛选、搜索、筛选 chip、汇总卡、可勾选任务列表（Lazy）、进度调节、收藏、底部导航、悬浮 FAB。
- 布局 lint 忽略 FAB 悬浮重叠（设计意图）。

# 更新日志

## v1.3.2（2026-11-19）

- 批量构建补齐控件：CheckBox、ImageView（资源/缩放）、FloatingActionButton、DrawerLayout。
- 局部回退：不支持的子树（Lazy 列表、Conditional、带 id/tag 的元素）只把那一块改用逐节点挂载，其余仍是批量构建。
- 混合控件页（图片/CheckBox/FAB/Conditional/30 项 Lazy）渲染正常，布局 lint 0 问题。

# 更新日志

## v1.3.0（2026-11-19）

- 新增 Java 侧批量 UI 构建（UiBatchBuilder）：Python 一次传入扁平 JSON，Java 一次性建完整棵 View 树，替代逐节点逐属性跨语言调用。
- 复杂界面首帧 238-250ms → 145-146ms（冷启动 195ms），布局 lint 0 问题。
- 不支持的类型自动回退到原逐节点挂载。

# 更新日志

## v1.2.2（2026-11-19）

- 修复桥接「每个新对象首次取方法」约 2ms 开销：成员列表按类名缓存，不再每次反射枚举全部方法/字段。

# 更新日志

## v1.2.1（2026-11-19）

- MCP 服务改为默认启动（release 包也生效），不再需要每次手动打开；设置里仍可关闭。

# 更新日志

## v1.2.0（2026-11-19）

- 启动优化：release 版约比 debug 快 35%（首帧 680→425ms）；增量挂载阈值降到 24 项、每批 24 个，首帧进一步降到 ~280ms。
- dp/sp 换算缓存 DisplayMetrics（原来每次调用约 0.3ms）。
- release 关闭 R8 裁剪，修复 Python 反射不到 `androidx.core.app.ActivityCompat` 导致 UI 起不来。
- 提供 release APK（体积更小、ART 优化，启动更快）。

# 更新日志

## v1.1.6（2026-11-18）

- 修复重跑后新界面被旧脚本残留回调误关：销毁/finish 时取消挂载回调；原生层空消息失败不再关闭界面。
- 示例界面底部操作栏改为固定，不随内容滚动（避免上滑惯性吞掉第一次点击）。

# 更新日志

## v1.1.5（2026-11-18）

- 运行按钮在「停止中」禁用（与其他按钮一致），并保留未停完忽略重跑的兜底。

# 更新日志

## v1.1.4（2026-11-18）

- 修复编辑器的运行/停止竞态：停止脚本尚未结束时不允许再次「运行」，避免两个脚本并发。
- 新界面启动时自动关闭上一次残留的界面（v1.1.3）。

# 更新日志

## v1.1.3（2026-11-18）

- 新界面启动时自动关闭上一次残留的界面，避免重跑后第一次点击落到已失效的旧界面。

# 更新日志

## v1.1.2（2026-11-18）

- 修复：界面结束后立刻重跑，点击回调报错。App 启动时重置共享监听器与挂载代理（旧 Java 代理已随上个脚本释放）。
- 示例界面根布局 fill，滑块满宽。

# 更新日志

## v1.1.1（2026-11-18）

- 修复示例界面：滑块绑定 State（拖动/刷新同步）、根布局 fill 修复宽度塌缩。
- 点击分发器兜底：内部异常记录 traceback，不再让 UI 崩溃退出。

# 更新日志

## v1.1.0（2026-11-18）

- 桥接：jmethodID 直调 + 参数免装箱 + 回调缓存，调用 5.3-16µs。
- Java↔Python：常驻会话、java_call、python_session、script_pool、报错优化。
- 找图找色：拉伸/旋转/形状/SIFT/ORB、取色判色、多颜色、多图。
- UI：共享监听、自动虚拟化、布局 lint、横向进度条、示例界面。
- 测试：tests/bridge 20/20（103 应用内 + MCP）。

# 变更记录

本文件记录自 `baseline`（1.0.5，2026-11-10）以来在手机端构建副本上做的优化。
每条都注明**验证方式**，方便回查；`⚠️` 表示只做到编译/静态验证，还需要真机回归。

## 2026-11-11

### 测试基建（Agent 桥）

- 新增 `app/.../agent/AgentServer.java`：debug 包启动时在 `127.0.0.1:8099` 起 NanoHTTPD，随机 token 写到 `/sdcard/Download/DSH-Go/.agent-token`，所有请求需带 token。
- 端点：`/health` `/device` `/fg` `/ui` `/text` `/shot` `/logs` `/tap` `/longpress` `/swipe` `/back` `/home` `/recents` `/clickNode` `/input` `/launch` `/waitFor` `/run` `/plugins` `/plugin/activate` `/plugin/deactivate`。
- 无障碍配置补 `android:canTakeScreenshot="true"`，`/shot` 可返回 1080×2376 PNG。
- 配套 CLI：`/root/workspace/agentctl`（19 个子命令）。
- 用途：无人值守的 UI 回归（拉起 App → 按文字点 → 截图 → 文本断言 → 拉日志）。
- 修复：内置插件与宿主签名不一致会被新加的签名校验误拦 → 私有 `files/plugins/` 目录下的内置插件按路径信任，外部导入仍走证书校验 + 弹窗。

### 终端与远程调试

- 新增 `/shell` 端点：在 App 的终端环境里执行命令（自动带 `usr/bin`、`HOME`），返回 rc 与输出，不依赖终端界面。
- 新增 `/terminal/start|stop`：启停终端 TCP 桥（127.0.0.1:8083），可外部读写终端会话。
- 远程连接入口确认：抽屉「电脑连接 (ADB)」打开后 8080/8082/8083 均在回环监听。
- 实测：`python3 -V` / `cmake` / `ninja` / `pip list` / 外网访问均正常；用设备上的 `android-ndk-r29`（prebuilt/linux-arm64）成功编译并运行 C 程序。
- 实测：`pip` + setuptools + NDK clang 能编译安装 Python C 扩展，轮子标签 `cp314-cp314-android_24_arm64_v8a`。

### 图片解码提速（Pillow）

- 在设备上从源码编译 Pillow 13.0.0 成功：`Image.open` 解码 1080×2376 PNG 约 **80 ms**（内置纯 Python 解码约 2600 ms）。
- 四个坑与解法（详见 `docs/archive/pillow-build.md`）：
  1. zlib 探测只认 `CPATH`/`LIBRARY_PATH`，不认 `CFLAGS -I`；
  2. jpeg 是源码编译硬依赖，需先编 libjpeg-turbo；
  3. 链接 `-lpython3.14` 需把 APK native 库目录加进 `LDFLAGS`；
  4. 嵌入式 Python 缺 `_multiprocessing`，需 `MAX_CONCURRENCY=1`。
- `.bashrc` 现在自动导出 `CPATH`/`LIBRARY_PATH`（指向 NDK sysroot），别人不再卡 zlib。
- `wumin.ml.read_image()` 优先用 Pillow，缺失时回退内置解码。
- 端到端：`detect_screen` 由 3.3 s 降到 **0.5 s**。

### App 内 MCP 开关（v23）

- 「更多设置」新增 **MCP 服务** 区块：
  - 启用/停用 MCP 服务（停用后端口不监听，App 启动时也遵守开关）；
  - 允许局域网访问（切换即重启，token 不变）；
  - 显示本机/局域网地址与 Token，一键复制 Token。
- `AgentServer` 增加 `isEnabled/setEnabled/stopServer/localIpsPublic`。

### 常驻内嵌 Python 会话（v34）

- 新增 `InlinePythonSession`：脚本服务只启动一次，通过本地 socket 收发代码。
- `python_eval engine=app` 与 `java_call` 自动走常驻会话（失败回退一次性脚本）。
- 会话保留命名空间状态；新增工具 `python_session`（status / start / stop）。
- 实测：首次 890ms（启动会话），之后 **4-7ms/次**（原 630ms），命名空间状态保持（变量跨调用可读）。

### UI：布局 lint + 示例界面（v47）

- 新增 `wumin.ui.lint`：遍历 View 树检查重叠/溢出/截断/零尺寸。
- `ProgressBar` 支持 `horizontal=True`（横向进度条）。
- 布局修复：权重子控件宽度为 0、HStack 需 fill_width 才能分配权重。
- 新增示例 `54_ui_profile_dashboard.ui.py`（个人主页 + 看板），lint 0 问题。

### UI：自动虚拟化 + 增量挂载修复（v46）

- `bind_children` 超过 80 项自动改用 RecyclerView（LazyColumn），200 项只创建可见项。
- 修复 ≥80 节点界面崩溃：增量挂载 Runnable 改为零参数单例（Python 对象不能作为 Java 构造参数）。
- 修复点击失效：监听器键改用 `System.identityHashCode`（ref 字符串每次转换都会变）。
- 200 节点普通挂载 57.6ms 不再崩；桥接 20/20 回归通过。

### UI P0：共享监听器 + 布局参数去重（v45）

- 修复点击失效：Java 对象转 Python 的 ref 字符串不稳定，监听器回调改用 `System.identityHashCode` 做键。
- 共享点击/长按代理（延迟创建，避免模块导入期 Activity 未就绪）；控件移除时解绑。
- 去掉挂载阶段重复的 `_apply_layout_params`。
- 实测：60 Text 挂载 ~203ms，瓶颈是 TextView 首次文本布局（3.4ms/个），不是 JNI；后续优化应转向减少 View 数量/复用。

### 报错信息优化（v44）

- 修复 `Class.getName` 取法错误（之前显示 `failed to get getName method`）。
- Java 异常改为 `JavaError: [类名] 消息 + 前 6 行栈`，去掉重复内容。
- 方法/构造不匹配的报错带参数类型，如 `for args (String, Integer)`。
- 20/20 测试通过。

### 脚本进程池账目修复（v43）

- 新增 `reapStale()`：分配/查询时校验占槽脚本是否还活着，失效槽位自动回收。
- 修复「真实进程 1 个但池记录 3 个」的账目泄漏，避免累积到池满。
- 20/20 测试通过，槽位在脚本结束后正确归还。

### 桥接测试套件入库（v42）

- 新增 `tests/bridge/`：4 个套件 + MCP 层 runner，共 103 + 15 项检查。
- 修复测试脚本自身的两处错误（String 返回值上调用 Java 方法）。
- 一键运行：`python3 tests/bridge/run_all.py`。

### 桥接稳定性修复（v41）

- 修复 `registerMethod` 在 GIL 释放期间调用 Python C-API 导致的死锁。
- 修复拆箱用 `Long.longValue` 调 `Integer` 对象导致的 long 参数卡死（改用 `Number` 方法）。
- 新增 `script_pool`（status/reset）脚本进程池管理，卡死可一键恢复。
- 最终测试：32 + 18 + 15 全通过；性能 5.3-16µs。

### 代理修复：身份映射 + 异常传播（v40）

- 代理表从 `ConcurrentHashMap`（按 equals）改为 `IdentityHashMap`：修复空 List 等值对象被误判成代理。
- 覆盖方法中的 Python 异常改为抛回 Java 调用方，不再静默返回默认值。
- 验证：接口/继承/super/抽象类/多接口 8 项全过，44 项桥接测试全绿。

### 原生调用优化 3：回调缓存（v39）

- Java→Python 回调：`get_python_object` 只取一次；按 `(类型, 方法名)` 缓存未绑定函数，省掉每次 getattr。
- 实测回调 20.8→15.1µs；其余调用不变（空调用 5.2µs、带参 12.3µs、实例 9.4µs、构造 6.9µs、add 12.8µs）。
- 18/18 暴力测试、32/32 功能回归通过。

### 原生调用优化 2：参数免装箱（v38）

- 命中缓存后 Python 参数直接按签名构造 `jvalue`，跳过 `jobjectArray` 装箱/拆箱。
- 实测：空调用 8.5→5.4µs、带参 14.7→12µs、构造 8.0→6.9µs、add 13.3→12.9µs。
- 18/18 暴力测试、32/32 功能回归通过。

### 原生调用优化：jmethodID 直调（v37）

- 新增 `fast_invoke.cpp`：首次解析后缓存 `jmethodID`，用 `Call<Type>MethodA` 直调，跳过反射 `Method.invoke`。
- 参数按签名拆箱成 `jvalue`；varargs/异常场景回退反射路径。
- 实测：空调用 19→8.5µs、带参 41→14.7µs、实例 22→9µs、add 35→13.3µs、回调 25→20.8µs。
- 修复构造/实例快速路径因 `getReturnType` 残留异常导致的卡死。
- 会话启动/停止改主线程（修复 Toast Looper 崩溃）。

### 原生类型窄化 + 判重载修复（v36）

- 原生 `libwuminpy.so` 重编：支持 `int/long → short/byte`、`String(长度1) → char`。
- 修复 `String.valueOf("abc")` 被误选为 `valueOf(char)` 的重载歧义。
- 暴力测试 18/18、Python→Java 32/32、Java→Python 12/12 全绿。

### 桥接全量测试（v35）

- Python→Java 32 项、Java→Python 12 项全部通过（含代理回调、1MB byte[]、并发、超时恢复）。
- 新增 `docs/java-py-bridge.md`：用法、性能数据、已知坑。
- 修复代理用法认知：必须继承 Java 接口类作为基类。

### 内嵌执行轮询提速（v33）

- `python_eval engine=app` / `java_call` 的结果轮询从 50ms 改为 10ms，单次少约 40ms。
- 实测：`java_call` 热态 56ms 起，冷态仍受脚本服务启动影响。

### java_call：MCP 直调 Java（v32）

- 新工具 **`java_call`**：给出类名 + 方法/字段/构造函数，直接经 javabridge 调用 Java。
- 支持静态方法、静态字段、构造对象；返回基础类型或 `{ref, repr}`。
- 嵌套类用 `$`（如 `android.os.Build$VERSION`）。

### MCP 内嵌 Python 执行（v31）

- `python_eval` 新增 `engine` 参数：`app` 走 App 内嵌 CPython（JNI 桥），可 `import android`/`javabridge`；
  默认 `shell` 仍是外部进程（隔离性好）。
- 内嵌执行通过临时脚本 + 结果文件回传，支持超时停止。
- 实测内嵌环境 Java 静态调用约 **6.8µs/次**，外部进程调用约 110ms（含启动）。

### 找色与多图补全（v30）

- 新增 **`color_at`**（取色：坐标 → #RRGGBB）、**`color_check`**（单点判色 + 差值）、
  **`color_find_any`**（多颜色匹配）、**`color_find_regions`**（找色并聚类成色块/按钮 bbox）。
- 新增 **`image_find_multi`**（多图查找：一次匹配多个模板，返回各自命中）。
- 实测：取色/判色/多颜色/色块/多图全部正确（多图 2/2 命中，score 1.0）。

### OpenCV 重编：SIFT/ORB + 特征匹配（v29）

- 重编 OpenCV 5.0.0（771 个目标），新增 **features / calib / objdetect / stereo** 模块，`cv2` 现有 `SIFT_create`、`ORB_create`、`SimpleBlobDetector`、`findHomography`。
- 新工具 **`feature_find`**：SIFT/ORB 特征点 + 单应，支持旋转、等比/非等比缩放、**透视变形**。
- 实测：35° 旋转命中（0.44）、透视命中（0.71）、1.3×0.8 拉伸在唯一纹理下 SIFT 1.0 / ORB 0.875。
- OpenCV 组件更新为 8.5MB（含新增库）。

### 找图找色：变形匹配（v28）

- `image_find` 新增 **独立 x/y 缩放网格**（`scale_x_min/max`、`scale_y_min/max`、`steps`）→ 支持拉伸变形。
- 新增 **旋转搜索**（`angle_min/max/steps`）：按角度旋转模板再匹配，适合旋转过的图标。
- 新增工具 **`shape_find`**：Hu 矩轮廓匹配，旋转/缩放不敏感（适合形状明确的图标/按钮）。
- 实测：1.3 倍缩放命中（score 0.956）、1.3×0.85 拉伸命中（0.866）、30° 旋转在角度采样到位时命中（0.79）。

### 找图找色：透明模板与准确率（v27）

- **透明背景模板**（RGBA PNG）：只比较 alpha>0 的像素，用带掩码的平方差匹配。
- 准确率实测：
  - 透明图标在灰/蓝/深色三种背景上均命中 (500,300) score 1.0；
  - 同一图标出现 3 处 → 准确返回 3 个位置；
  - 真实截图：同图查找精确命中 (540,1306) score 1.0，异图模板 0 误报；
  - 找色容差按通道 ±：偏差 1 时 tolerance 0 不命中、tolerance 2 命中全部 10000 像素；
  - 多点找色：红块+绿块偏移 150,100 → 命中 3721 个锚点。
- 修复：CV worker 缓存模板时丢掉 alpha 导致透明模板失效（改 `IMREAD_UNCHANGED` + 核心像素掩码）。
- 透明模板实测：灰/蓝/深色底均 score 1.0。

### 找图找色（v26）

- 新增 `wumin.cv` 模块（OpenCV）：`find_image` 模板匹配、`find_color` 找色、`find_multi_color` 多点找色。
- 新增 MCP 工具：`image_find`、`color_find`、`color_find_multi`（`image` 省略时自动截屏）。
- 实心模板自动改为颜色连通块匹配；纹理模板走 `TM_CCOEFF_NORMED`，带阈值/区域/多结果/多尺度。
- 实测：真实截图模板命中 score 1.0；找色返回点数与 bbox；多点找色可用。
- 性能优化：大图改「半分辨率粗搜 + 全分辨率精修」，多尺度搜索 2141ms → 699ms；单次 find_image 441→295ms。
- MCP 实测（一次性进程）：image_find 511ms、截屏+找图 395ms、color_find 207ms。
- 新增**常驻 CV worker**（`wumin/cv/worker.py`）：缓存解码图像，暖机后 find_image **125ms**、find_color **51ms**（含 IPC）。
- 粗搜候选 30→10→4；粗搜分数 ≥0.95 时跳过精修（位置误差 ±2px，点击足够）。
- 最终实测（MCP 往返）：**find_image 126ms**、**find_color 46ms**、截屏+找图约 300ms。

### onnx 组件化与自动环境（v25）

- 新增组件 **`onnx-bionic`**（14MB）：onnx/onnxscript/onnx_ir/ml_dtypes/filelock/networkx + protobuf/abseil 运行库（`usr/lib/onnxlibs`）。
- MCP 环境自动带 `lib/onnxlibs` 与 `LD_PRELOAD=libpython3.14.so`，`import onnx` 开箱可用。
- `yolo_export` 不再依赖 `$HOME/pbprefix`。
- 实测：从 GitHub 删除→重装组件（14MB，1 秒）、`import onnx` 1.19.1、`yolo_export` 9 秒，全部通过。

### App 内 ONNX 导出打通（v24）

- 为 bionic 源码编译出 **onnx 1.19.1 wheel**（16MB）+ protobuf/abseil/pybind11 依赖链。
- 新导出器路径：`torch.export` + `torch.onnx.export(dynamo=True)`，绕开 Python 3.14 上失效的 TorchScript 导出器。
- 需要 `LD_PRELOAD=libpython3.14.so`（补 Python 符号）、`ml_dtypes`、`onnxscript`、`filelock`、`networkx`。
- 实测：`best.pt`（128px）→ ONNX 442KB + 12MB 权重，onnxruntime 检测结果与 `.pt` 一致（0.91/0.90）。
- 新 MCP 工具 **`yolo_export`**：App 内完成 `.pt → .onnx`。

### MCP 对外完善（v22）

- 协议：支持 2025-06-18 / 2025-03-26 / 2024-11-05 / 2024-10-07 协商；补齐 resources/list、prompts/list、logging/setLevel。
- 传输：支持 `Accept: text/event-stream` 的 SSE 返回；CORS + OPTIONS 预检。
- 访问：新增 `mcp_server` 工具（status / lan_on / lan_off），开启后绑定 0.0.0.0，其余设备用 token 接入。
- /api 返回协议版本、端口、端点清单；/health 增加 lan 状态。
- 文档：`docs/mcp.md`（curl / Python / 局域网 / 安全说明）。

### .pt 推理与 ONNX 导出结论（v21）

- `vision_detect` 现在支持 `.pt` 模型（App 内训练产物直接推理，无需导出）。
- App 内 torch 的 ONNX 导出器不可用（TorchScript 属性绑定缺陷，简单模型也失败）。
- 已用 proot 把 App 训练的 `best.pt` 导出为 `app_best_128.onnx` 并验证检测正常。

### App 内 YOLO 训练（v20）

- **在 App 的 bionic Python 里跑通 ultralytics 训练**：torch 2.15.0 + torchvision 0.29.2 + ultralytics 8.4.215。
- 来源 Termux 的 bionic deb（清华镜像完整包），补 `_multiprocessing`/`_posixshmem` shim、`libandroid-support`、`libz.so.1`。
- 修了 4 处 ultralytics 兼容问题：cv2.imshow、Android 平台判断、ThreadPool(sem_open)、polars 依赖。
- 实测：150 张 64px 图 2 轮 10.6 秒，mAP50 0.393；完整 30 轮（128px）**367 秒**，best mAP50 **0.594**（epoch 19）。
- `LD_LIBRARY_PATH` 已固化到 App 和终端环境；文档 `docs/archive/yolo-in-app.md`。

### matplotlib（v19）

- 在 App 的 bionic Python 3.14 里**源码编译成功 matplotlib 3.11.2**（9.0MB wheel），Agg 后端出图正常。
- 关键修复：GNU patch（不覆盖 busybox）、预置 5 个 meson 子项目、pkg-config 替身、批量修 shebang、cppy 构建依赖。
- 依赖 contourpy 1.4.0 / kiwisolver 1.5.1 同样源码编译。
- 过程记录：`docs/archive/matplotlib-build.md`；示例：`/sdcard/PYScripts/示例/mpl_test.py`。

### OCR 常驻进程与批量识别（v18）

- 新增 `wumin/ocr/worker.py`：stdin/stdout JSON 行协议的常驻进程，模型只加载一次。
- Java 侧管理 worker（超时/崩溃自动重启，失败回退一次性进程）。
- 识别改为**批量推理**（按宽度分桶 padding，batch=8 最优）。
- 实测：worker 暖机后 3 行 **167ms**（原先 ~900ms）；`ocr_screen` 端到端 ~627ms（34 行）。

### 截图提速与 OCR 优化（v17）

- 修掉截图里**两次编码**的问题：原来 `ScreenCapture` 先压 PNG，`capture()` 再解码重编码。
- 新增 `captureJpeg()`：位图直接压 JPEG（q92），不再经过 PNG。
- 无裁剪/缩放时直接落盘，零解码零重编码。
- `ocr_screen` 内部改用 JPEG 截图。
- 实测：`screen_capture` 2449ms → **715ms**（PNG）/ **67ms**（JPEG）；`ocr_screen` 3183ms → **~900ms**。
- `vt` 工具新增 `format` 参数（png/jpg）。

### OCR（v16）

- 新增 `wumin.ocr`：纯 Python OCR（onnxruntime + OpenCV，无 torch/paddle）。
  - 复用 `/sdcard/脚本_/OCR/assets/` 的 dbnet / crnn_lite_lstm / angle_net / keys.txt。
  - 检测：DBNet 概率图 → 轮廓 → minAreaRect → unclip 扩展 → 透视裁剪。
  - 识别：CRNN + CTC；方向用"正立/180° 各识别一次取高分"，避免方向分类器误判。
  - 实测：900×360 合成图 3 行文字全对（中文 1.00 / 英文 0.98），耗时 226ms。
- 新增 MCP 工具 `ocr_image` / `ocr_screen`（可选 `text_only`）。
- 示例脚本：`/sdcard/PYScripts/示例/ocr_test.py`。

### 检测性能调优（v15）

- 解码改为"混合策略"：普通图用 OpenCV（快 10 倍），超大图（≥4 倍目标）用 Pillow draft 降采样解码。
- 实测流水线：解码 10.6ms / 预处理 9.8ms / 推理 86.7ms / 后处理 13ms —— 瓶颈在推理。
- 新增 320 输入模型 `yolov8n_320.onnx`：37ms（640 版 156ms），约 4 倍加速，精度略降。
- int8 量化不可用（ORT Android 缺 ConvInteger 实现，需 XNNPACK EP）。

### App 内真 OpenCV（v14）

- 用 CMake + NDK 在 App 的 bionic Python 3.14 里**成功编译 OpenCV 5.0.0**（core/imgproc/imgcodecs/flann/geometry + python3 绑定）。
- `import cv2` 可用，imread/resize/cvtColor/Canny/threshold/绘图/imwrite 实测通过；resize 10 次 17ms。
- 移除上一版纯 Python 的 `cv2` 兼容层（它会遮蔽真 cv2）。
- 完整构建方法与踩坑记录见 `docs/archive/yolo-training.md`。

### cv2 兼容层（v13）

- 新增顶层模块 `cv2`（PIL + numpy 实现），App 内可直接 `import cv2`：
  `imread/imwrite/imshow/resize/cvtColor/threshold/flip/copyMakeBorder/hconcat/vconcat/split/merge/rectangle/circle/line/putText/GaussianBlur/medianBlur/erode/dilate/inRange/getRotationMatrix2D/warpAffine/Canny`。
- 常量与 OpenCV 数值一致（COLOR_*、INTER_*、THRESH_*、BORDER_*、MORPH_*、FONT_*）。
- 说明：这是兼容层，不是完整 OpenCV；完整 OpenCV 里 `cv2` 可用（proot，pip 5.0.0）。

### 检测性能与大图（v12）

- **JPEG draft 解码**：按目标尺寸边解码边降采样，大图不用解全尺寸。
- **坐标回填**：draft 缩小解码后，检测框坐标自动换算回原图尺寸（并返回 `decode_size`）。
- 实测：810×1080 图 0.63s → **0.19s**；3840×5120 图 5.43s → **0.14s**，检测结果一致。

### 模型检测完善（v11）

- **自动读模型规格**：直接解析 ONNX 文件头拿输入尺寸与类别数（不再依赖 OrtApi type-info，避免索引错位段错误）。
- **sidecar 元信息**：`<模型>.json` 可写 `labels / size / conf / iou`，检测时自动生效。
- **按类别 NMS**（`class_aware`，默认开），不同类别不再互相压制。
- **标注图输出**：`annotate_path` 保存画框图。
- `model_info()` / `read_model_io()` 公开；`mumin_ml` 导出。
- MCP `vision_detect` 新增 `iou / size / labels / annotate / annotate_path / class_aware`；新增 `models_list`。
- 修复 `class_aware=true` 被当 Python 字面量的问题（改为 `True/False`）。

### 手机端模型训练（v10）

- 新增训练工具（随包分发到内部 `home/tools`，缺失时自动复制）：
  - `ml_train`：纯 numpy 训练小型图像分类器（MLP，32×32、128 隐藏），含输入标准化、动量 SGD、梯度裁剪、NaN 保护。
  - `ml_predict` / `ml_eval`：单图预测、数据集评估。
  - `make_dataset.py`：合成数据集生成示例。
- 实测：120 张合成三分类图，30 轮训练 **4.8 秒**，训练/验证准确率 **100%**，预测全对。
- 修复：自定义工具 runner 现在能序列化 numpy 标量/数组，并把 NaN/Inf 转成 null（之前训练结果会因 `float32 not serializable` 整体失败）。
- 能力边界：YOLO 训练放电脑，手机端负责 ONNX 推理（`vision_detect`）。

### P2 体验与构建优化（v9）

- **组件安装进度通知**：下载/解压过程在通知栏显示进度与阶段，离开组件页也能看到；完成/失败各自提示。
- **自定义工具增强**：stderr 单独返回（不再混进结果）、超时可按注册表 `timeout_ms` 配置（默认 60s，上限 300s）。
- **`logs_clear` 工具**：按分类清空日志（crash 日志保留）。
- **构建提速**：`template.apk` 改为「缺失时才生成」，并移出版本控制——之前每次构建都会重编 `standalone-template` 并改动 5.8MB 二进制。
- 修正：`navigation_drawer.xml` 虽然不用于渲染，但被 `DrawerMenuConfig` 当作 ID 源，删除会导致编译失败（已恢复）。

### 质量加固 P1（v8）

- **补单元测试**：抽出纯函数 `ArchiveGuard`（归档路径安全）与 `PathPolicy`（文件工具路径白名单），新增 8 个用例；当前共 25 个测试全部通过。
- **环境自检扩展**：启动时检查 `usr/bin/python3`、`bash`、`busybox` 及 bin 目录条目数，缺失/过少自动重新解压并重建 busybox 链接。
- **清理死代码**：删除 `TerminalSetupHelper` 中已无调用的 4 个旧 NDK 配置函数（`updateNdkConfigInBashrc` 等，约 120 行）。

### 安全加固 P0（v7）

- **组件解压防穿越**：解压前用 `tar -t` 列出条目，拒绝绝对路径与 `../`（zip 分支原本已有逐条校验）。
- **组件 sha256 强制**：清单缺少 sha256 直接拒绝安装；补齐 NDK 包的 sha256。
- **MCP 请求体上限 1MB**：超限返回 413，防本机恶意进程打爆内存。
- 文件工具路径校验改为 canonical 前缀白名单（原 `contains("/files/")` 可被绕过）。
- Python 端组件管理器同步强制 sha256。

### 工具执行环境独立化（v6）

- 工具不再依赖 `.bashrc`：`shell_exec`、`term_*`、`job_*`、`python_eval`、自定义 Python 工具统一用内置构造的环境（PATH/HOME/TMPDIR/PYTHONPATH/LD_LIBRARY_PATH/CC/CPATH/LIBRARY_PATH/pip 镜像），并以 `--noprofile --norc` 启动 bash。
- 解决 **App 更新后 `.bashrc` 里 native 库路径过期** 导致所有命令 `libpython3.14.so not found` 的问题。
- 顺带去掉启动横幅依赖。

### 免重装的工具扩展（v5）

- 新增 `wumin.agent` Python 包：`runner.py` 按 `module.function` 调用用户工具，参数/结果走 JSON。
- `AgentTools` 支持读取 `/sdcard/PYLibs/wumin_tools.json` 注册表，把自定义工具合并进 `tools/list` 并直接分发。
- **新增工具不再需要重编安装包**：放 `.py` + 写一行注册表即可，热加载（按文件修改时间缓存）。
- 自定义工具目录改为 App 内部 `files/home/tools`（不再用 /sdcard/PYLibs，旧路径保留兼容）。
- 示例：`/sdcard/PYLibs/wumin_tool_demo.py` + `wumin_tools.json`（`demo_echo`）。

### 工具逐项细化（v4）

- `ui_find`：默认点**可点击祖先**（文字节点本身常不可点），支持 `index`、`prefer_clickable`。
- `ui_dump` / `ui_text`：新增 `package` 过滤（默认前台包），去掉状态栏/输入法噪音。
- `ui_scroll`：新增 `until_text` + `max_times`，可自动滚到目标出现。
- `ui_input`：新增 `clear`、`submit`（回车）、`node_text`（按文字找输入框）。
- `ui_key`：新增 notifications / quick_settings。
- `screen_capture`：新增 `region` 裁剪、`scale` 缩放（省 token）。
- `component_remove`：新增组件删除（共享目录按清单清理）。
- `job_start`：支持 `timeout_ms`，超时杀进程组；任务列表自动清理。
- `http_fetch`：支持自定义 `headers`。
- `files_list`：`limit` + 目录优先排序；`file_read` 二进制自动转 base64。
- `logs_read`：crash 日志附堆栈。
- 工具总数 38 → 39；`docs/agent-api.md` 增加"已知限制/建议新增"。

### 终端工具细化（v3）

- `shell_exec` 增强：支持 `cwd`、`env`、`clean`（默认去掉 .bashrc 启动横幅，输出不再被污染）、`async`。
- 新增持久终端会话：`term_start` / `term_write` / `term_read` / `term_close` / `term_list`。
  - 解决一次性 shell 不保留 `cd`/`export` 的问题，也支持写入 stdin；
  - 会话上限 4 个，闲置 15 分钟自动回收；输出按增量读取（`wait_ms` 可等待）。
- 工具总数 33 → 38。

### MCP 工具接口 v2（合规 + 防卡死 + 新工具）

- 工具从 19 个扩到 **30 个**：新增 `debug_info`、`ui_wait_stable`、`ui_node_at`、`ui_scroll`、`vision_detect`、`python_eval`、`job_start/job_status/job_list/job_cancel`、`files_list/file_read/file_write`、`http_fetch`；`logs_read` 支持分类/时间/tag/只看错误。
- 协议合规修复：**批量请求**（JSON-RPC 数组）、`-32700/-32601/-32602/-32603` 错误码、`initialize` 版本协商、`screen_capture` 支持图像内容（`as_image`）。
- 防卡死：`shell_exec` 同步上限 30s（可 `async`）；`component_install` 默认异步返回 jobId；`ui_find/ui_wait` 上限 60s；长任务可 `job_status` 轮询、`job_cancel` 取消。
- 去重：旧 REST 端点全部转发到同一套 `AgentTools` 实现，删除重复逻辑。
- 文档：`docs/agent-api.md` 重写（协议合规表、风险控制表、30 工具清单）。

### MCP 工具接口（给别的 AI 用）

- 新增 `AgentTools`：把手机操控、界面读取、截图、脚本、终端、组件等能力整理成 **19 个 MCP 工具**（`app_status`、`app_launch`、`ui_dump/ui_text/ui_find/ui_wait`、`ui_tap/ui_longpress/ui_swipe/ui_key/ui_input`、`screen_capture`、`python_run`、`shell_exec`、`logs_read`、`plugins_list/plugin_toggle`、`components_list/component_install`）。
- 新增 `POST /mcp`：标准 MCP（JSON-RPC 2.0）端点，支持 `initialize` / `tools/list` / `tools/call` / `ping`。
- 新增 `GET /api`：工具清单与 JSON Schema 发现接口，非 MCP 客户端也能用。
- 工具层优化：`ui_dump` 支持 `interactive` 精简模式（去掉空节点、控制节点数）；`ui_find` 支持服务端等待与直接点击，省掉客户端轮询。
- `agentctl` 新增 `tools` / `call` 子命令；文档 `docs/agent-api.md`。

### 组件管理（按需下载，缩小安装包）

- 组件清单现有：`ndk-r29`（NDK 工具链）、`cmake-ninja`（构建工具）、`onnxruntime`（推理引擎）、`numpy-cp314`（免编译 numpy）。
- APK：77MB → **57.7MB**（移出 cmake 30MB + ninja 1.7MB + cmake share 24MB + onnxruntime .so）。
- 实测：`/component/install` 端点触发 Java 下载安装，numpy 组件 **5 秒完成**；安装后 `import numpy` 正常、`wumin.ml` 推理正常。
- 新增 `/component/install?id=` 端点（后台线程 + 状态回传），便于脚本化安装与自动化验证。
- 下载策略：直连优先，失败转 ghfast/ghproxy；连接 15s、读 30s 超时。
- 实战经验：手机端编译大包（如 numpy，约 10 分钟）必须用 `setsid` 起独立进程，否则 App 进程变动会中断构建。


- 新增 `ComponentManager`（Java）：清单三层合并（内置 `assets/components.json` → 远程 URL → 本地 `~/.wumin/components.json`），支持下载（GitHub 走 ghproxy/ghfast 加速）、大小与 sha256 校验、tar.gz/tar.xz（调用自带 tar）/zip 解压、安装/删除。
- 新增 `组件管理` 界面（抽屉入口）：列出组件、大小、安装状态、下载进度、安装/删除、远程清单 URL。
- 新增纯 Python 版 `wumin.components`（`python3 -m wumin.components list|install|remove`），供终端与脚本使用。
- CMake + Ninja + cmake share 目录改为组件（`cmake-ninja`，11MB tar.gz），**APK 77MB → 64.6MB**。
- 安全修复：共享目录（`files/usr`、`files/home`）禁止整目录删除，只按清单 `files` 清理——此前删除该类组件会毁掉整个运行环境。
- 修复：组件解压后按 `exec` 字段补执行位（打包时丢失 `+x` 会导致 `Permission denied`）。
- 资源版本提升到 13，安装新包会强制完整重解压。

### App 作为 Python 运行环境（给用户）

- 终端 `.bashrc` 自动探测 `~/ndk/*/toolchains/llvm/prebuilt/linux-arm64`，自动设置 `CC`/`CXX`/`AR`/`RANLIB`/`STRIP`/`SYSROOT` 并把工具链加入 `PATH`。
  - 注意：探测用 `[ -e ]` 而非 `[ -x ]`——busybox 的 `test -x` 在本环境恒为假，而 clang 实际可执行。
- `~/.pip/pip.conf` 与 `PIP_INDEX_URL` 默认指向清华镜像（`npmmirror` 的 `/pypi/web/simple` 已 404）。
- 新增用户库目录：`/sdcard/PYLibs` 通过 `.pth` 注入 `site-packages`，放 `.py` 即生效，无需重打包。
- 实测（别人装上后同样适用）：
  - `pip install markupsafe` → 直接命中 Android 轮子 `cp314-cp314-android_24_arm64_v8a`；
  - `pip install msgpack` → 无轮子时自动用 NDK clang 从源码编译成功；
  - `import wumin.ml` → 纯 Python ONNX/YOLO 可用。

### 设备端 Python 原生扩展

- 实测：用设备上的 `android-ndk-r29`（prebuilt/linux-arm64，clang 21）在 App 终端环境编译并安装 Python 3.14 C 扩展，轮子标签 `cp314-cp314-android_24_arm64_v8a`。
- 实测：`pip install numpy --no-binary numpy --no-build-isolation --config-settings=setup-args=-Dallow-noblas=true` 在手机上完成 902 个构建目标，成功安装 **numpy 2.5.4**（1M 元素运算约 5ms）。
- 结论：此前"手机上不能 pip 装二进制包"的判断不成立——缺的不是编译器，而是把 numpy 指向源码构建（PyPI 无 Android 轮子）。

### 纯 Python 视觉推理（wumin.ml）

- 新增 `wumin.ml` 包：`ctypes` 直连 `libonnxruntime.so` + `numpy`，**不经过 Java**。
  - `ml.Session(model)`：`run({输入名: ndarray})`，接口对齐 `onnxruntime.InferenceSession`。
  - `ml.detect_image/detect_file/detect_screen`：YOLOv8/v11 前后处理（letterbox + NMS）全在 numpy 里完成。
  - `ml.click(box)` / `ml.click_label(result, label)`：检测结果直接点坐标。
- `OrtApi` 虚表由 `onnxruntime_c_api.h` 自动生成（310 个函数），不手抄顺序。
- 移除原 Java 版 `vision` 模块（`OnnxDetector`/`VisionServer`），APK 只保留 `libonnxruntime.so` 供 Python 加载。
- 实测：yolov8n 推理 94ms（8 线程）、预处理 6ms；截图 PNG 解码仍是瓶颈（纯 Python 反滤波，约 2.6s）。

### 视觉推理（ONNX / YOLO）

- 新增 `vision` 模块：ONNX Runtime 1.20.0 Android 版，`OnnxDetector` 支持 YOLOv8/v11 输出（[1,84,8400] 与 [1,8400,84] 两种）+ letterbox + 按类 NMS。
- 新增 `VisionServer`：本机 LocalSocket（只允许同 uid），JSON 协议跑推理。
- 新增 Python 包 `wumin.vision`：`detect()` / `detect_screen()` / `find()` / `click_label()` / `summary()`，内置 COCO 80 类名。
- 示例脚本：`/sdcard/PYScripts/yolo_demo.py`。
- 实测：`yolov8n.onnx` 对实拍照片识别出 `person:0.36`、`elephant:0.32`；`find/click_label` 正常，缺失类别安全返回 False。

### 安全

- **调试服务收紧**（`172c6c4`）
  - `WuminFileServer`：`/download` 增加 canonical 路径校验（挡 `../` 与符号链接逃逸）；`/download_abs` 在非本机请求时要求 `token`；ADB 模式只监听 `127.0.0.1`。
  - `TerminalTcpBridge`(8083)、`H264StreamServer`(8081)：ADB 模式只绑回环，仅 LAN 模式监听全网卡。
  - 验证：装机运行，Python 脚本正常。
- **无障碍 IPC 校验对端 uid**（`334c71e`）
  - `IpcServerThread` 用 `LocalSocket.getPeerCredentials()` 比对 `myUid()`，非同应用直接断开。
  - 验证：装机运行正常。
- **插件签名校验**（`8555d1a`）
  - 新增 `PluginSignatureVerifier`（证书 SHA-256 比对，兼容 API 26/28+）与 `PluginTrust`（本次进程放行集合）。
  - 进程内 `DexClassLoader` 加载前校验；证书不一致时由插件页弹窗询问"仍要加载"。
  - 验证：真机激活同证书插件正常；反例弹窗未实测。
- **插件日志解耦 + 不再合并宿主 Service**（`e2949b4`、`de7df33`）
  - `IPluginCallback` 新增 `log()`；`plugin-sdk` 去掉 `runtime-shared` 依赖，日志优先回调宿主、否则落 Logcat；5 个插件模块用 `tools:node="remove"` 去掉合并进来的 `LogService`。
  - `LogManager.pendingLogs` 封顶 200 条，未初始化时同步写 Logcat。
  - 验证：全模块构建 + 28 个单测通过；插件 APK 13KB。⚠️ 真机日志面板未回归。

### 稳定性

- **Python 初始化失败不再闪退**（`172c6c4`）
  - `initPythonAndLsp()` 包 try/catch，失败弹"重建运行环境"（清 `environment_state` 后 recreate）。
  - 验证：装机启动正常。
- **Python 对象注册表封顶**（`334c71e`）
  - `object_registry.cpp`：重复插入时释放多余 global ref；超限持续淘汰而非只淘汰一个。
  - 验证：装机运行 UI 脚本正常。
- **脚本停止超时 2s → 5s**（`1a16a86`）
  - 减少脚本收尾写文件时被强杀导致的数据丢失。

### 性能与体积

- **启动路径减负**（`5ba8cbe`、`d97858a7`）
  - `PluginManager.init` 的"拷贝内置插件 + 扫描插件"移到后台线程，不再压 `Application.onCreate`。
  - `MainActivity` 的 `createBashConfig` 磁盘写入移到后台。
  - debug 包的资源刷新从"每次冷启动"改为"仅重新安装后第一次启动"（按 `lastUpdateTime` 判断），开发时冷启动不再重解压 4000+ 文件。

- **release 开启 R8 + 资源压缩**（`fee98ae`）：77MB → **48MB**。
- **移除无效依赖**（`80f9f1b`）：`apk-builder-core` 删掉无用的 `:python`（只用到 `:python-bridge`）；移除 `material-icons-extended`（34MB，实际只用 4 个箭头图标）。debug 77MB → **70MB**。
- **打包改流式**（`3230b5b`）
  - `TemplateInflater` 不再把模板条目整包读进内存，改登记位置、写盘时逐条从 zip 流式拷贝；对齐规则不变。
  - 验证：App 内实打 36MB APK，CRC 全过、1452 条、9 个 `.so` 全部 4K 对齐、签名有效。

### 重构

| 文件 | 原始 | 现在 | 抽出 |
|---|---|---|---|
| `BuildApkActivity` | 913 | 690 | `PermissionTexts`、`ApkInstaller`、`BuildReport` |
| `FloatingWindowService` | 747 | 678 | `FloatingToolbox`、`SectorMenuGeometry`、`FloatingEdgeSnap` |
| `AIToolsFragment` | 710 | 447 | `ToolCatalog` |
| `MainActivity` | 648 | 512 | `EnvironmentBootstrapper`、`DrawerController` |

- 行为等价性用离线比对保证：扇形几何 140 组、贴边计算 5780 组，均 0 差异。
- 真机验证：抽屉、AI 工具页、打包页、权限弹窗、Python 脚本运行均正常。
- `apk-builder-core` 新增 `ZipAlignment`，两个写入方法共用同一套对齐规则。

### 测试

- 新增 28 个单元测试（`app` / `apk-builder-core` / `plugin-runtime`）：
  - `SectorMenuGeometryTest`(7)、`FloatingEdgeSnapTest`(4)、`ToolCatalogTest`(5)、`ZipAlignmentTest`(8)、`PluginTrustTest`(3)，加上原有 1 个。
- 跑法：
  ```bash
  ./gradlew :app:testDebugUnitTest :apk-builder-core:testDebugUnitTest :plugin-runtime:testDebugUnitTest
  ```
- 测试发现并修复：工具搜索框输入大写（`CREATE_FILE`）搜不到——`ToolCatalog.filter` 未把关键词转小写。

### 依赖与配置

- `core-ktx` 1.10.1 → 1.17.0（与 `core` 对齐，此前同族三版本并存）；`navigation` 2.6.0 → 2.7.7（`57aad09`）。真机回归：首页/抽屉/AI工具/插件页正常。
- `settings.gradle.kts` 重复仓库声明去重（17 → 10 条）。
- `backup_rules.xml` / `data_extraction_rules.xml`：`ai_config.xml`、`git_config.xml` 不再进云备份与换机迁移。
- `docs/archive/development-guide.md`：前置条件从「Windows + PowerShell」改为跨平台，补充 Linux/arm64 构建说明。

## 已知不做

| 项 | 原因 |
|---|---|
| 权限清单精简（336 条） | 作者决定保留：不上架，为兼容各类脚本场景 |
| targetSdk 28 → 更高 | Android 10 起禁止从数据目录 `exec()`，`python3`/`bash`/`getprop` 会全部失效（Termux 同样停在 28） |
| 签名口令外置 | 作者认为不影响 |
| Compose 栈升级（Kotlin 2 + 新 BOM） | 独立立项，牵动 23 个模块 |
| `file_paths.xml` 的根路径映射 | 是 FileProvider 兜底，删除需逐条回归"分享任意文件" |
| jgit / bouncycastle / commons-compress 升级 | 直接作用于 git 与 APK 签名，风险大于收益 |

## 手机端构建说明

这台设备上 NDK 只有 x86_64 主机工具，原生库改用设备端 clang 编译：

```bash
/root/workspace/build-wuminpy.sh
```

详见 `README-android-build.md`。
