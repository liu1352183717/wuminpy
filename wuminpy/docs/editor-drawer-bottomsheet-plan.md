# 编辑器文件抽屉 → BottomSheet 改造方案 v1

> 状态：**方案，未实施**。
> 关联：[design-system.md](design-system.md) §3.3 ListRow、§3.8 BottomSheet。
> 证据截图：`_archive/ui-audit-20261211/15-editor-file-menu.png`（改造前审计）、
> `108-editor-drawer-now.png`（2026-12-11 复现）。

---

## 0. 一句话

把「Git 操作」从常驻的文件抽屉底部搬到**按需上滑的 BottomSheet**，并修掉"无 Git 仓库时
仍渲染空 Git 卡"的缺陷。文件树因此拿回 **46–130dp** 的垂直空间。

---

## 1. 现状（实测，不是推测）

### 结构

`code_layout_navigation_drawer.xml` 是 `DrawerLayout` 的侧边面板（`layout_gravity="start"`，
宽 **300dp**）。

**这个面板的入口是编辑器顶栏的「文件」图标**：

```kotlin
// EditorActivity.kt:242
findViewById<View>(R.id.btn_file).setOnClickListener {
    drawerLayout.openDrawer(GravityCompat.START)
}
```

也就是说，用户点「文件」→ 打开的就是这个面板；返回键与选中文件后的收起
（`:360` / `:375` / `:505`）也都作用在同一个 drawer 上。

**这一点决定了本方案的争议核心**：面板的对外语义是"文件"，但里面塞了 Git
（顶部状态卡 + 底部 5 个动作按钮），两个概念共用「文件」一个入口。
本方案倾向于把 Git 移出（见 §3 方案 B）；如果产品上认为"文件 + Git 属于同一个工作区"，
则只应做方案 A（修空壳），不要动面板构成。

面板内容是一个竖排 `LinearLayout`：

| 顺序 | 内容 | 高度来源 |
|---|---|---|
| 1 | Git 状态卡（分支名 + 未提交数） | wrap_content |
| 2 | 「工作区」小标题 | wrap_content |
| 3 | `rvFileTree` 文件树 | `0dp` + `weight=1`（吃掉剩余空间） |
| 4 | 「Git 操作」卡（标题 + 2 行 × 3 文字按钮） | wrap_content |

编辑器日志面板已经在用 `BottomSheetBehavior`（`BottomSheetLogManager.kt`，165 行），
本项目**已有成熟先例**，不需要引入新范式。

### 关键尺寸（440dpi，1dp = 2.75px，取自 `108` 截图逐像素测量）

| 区域 | 实测 |
|---|---|
| 抽屉宽度 | 300dp / 屏宽 393dp = **占屏宽 76%** |
| 空 Git 状态卡 | 填充 22dp + 上下外边距 24dp ≈ **46dp 死空间** |
| 「Git 操作」卡（无按钮状态） | **82dp** |
| 「Git 操作」卡（有 Git、两行按钮） | ≈ **130dp** |

### 缺陷（可复现，`EditorActivity.kt:482-489`）

没有 Git 仓库时，代码只隐藏了 7 个**子控件**，没有隐藏它们的**容器**：

```kotlin
// 没有 Git 仓库，直接使用当前文件目录
determineWorkspaceRoot()
loadFileTree()
findViewById<View>(R.id.tvCurrentBranch)?.visibility = View.GONE
findViewById<View>(R.id.tvUncommittedCount)?.visibility = View.GONE
findViewById<View>(R.id.btnGitCommit)?.visibility = View.GONE
// …另外 4 个按钮同样处理
```

结果（截图 `108` 实测）：

- 顶部卡退化成一条 **22dp 的空条**，没有文字
- 底部卡变成一个**只有「Git 操作」标题、没有任何按钮的空卡**（82dp）

也就是说，`/storage/emulated/0/PYScripts` 这种非 Git 目录下，抽屉**白占了约 128dp**
（46 + 82）却什么都没提供。按文件行 56–72dp 计，这是 **2 行的可视空间**。

审计截图 `15` 里看到的"Git 操作浮层压住一行文件名"，本质是这两件事的叠加：
空卡片占位把文件树挤到只剩一条缝，最后一行被列表自己的边界裁掉。

---

## 2. 目标 / 非目标

**目标**

- 文件树可见行数最大化（抽屉里只有文件树 + 必要状态）
- Git 动作仍然一键可达，但不常驻
- 非 Git 目录下不出现任何空壳 UI

**非目标（本次不做）**

- 不改 Git 功能本身（提交/差异/历史的实现不动）
- 不改编辑器顶栏 10 个动作
- 不重做文件树的交互（长按菜单、拖拽）——那是另一个议题
- 不动 `BaseFileBrowserFragment` / 主界面文件列表

---

## 3. 方案对比

| 方案 | 做法 | 收益 | 成本 | 结论 |
|---|---|---|---|---|
| **A. 只修空壳** | 隐藏容器而非子控件 | 拿回 46dp；非 Git 时不再有死 UI | ~10 行 | **做，作为第 0 步** |
| **B. Git 操作移入 BottomSheet** | 抽屉只留状态 + 文件树；Git 动作按需上滑 | 再拿回 82–130dp，且动作区可用宽度从 300dp 变成全屏 | 0.5 天 | **推荐** |
| C. 整个文件抽屉改 BottomSheet | 文件树也放进 sheet | — | 大 | 否决：文件树需要常驻，"边看代码边翻文件"会变成反复开合 |

**推荐 A + B**：A 是 B 的前置修复（没有 A，B 改完仍会残留空卡逻辑）。

> ⚠️ **B 是否成立，取决于一个产品判断**：`/文件` 图标打开的这个面板，
> 究竟只该装文件，还是"文件 + Git"本身就是同一个工作区？
>
> - 认为 **Git 属于当前项目的操作、不该占文件面板** → 选 A + B
> - 认为 **文件与 Git 应共处一个面板**（点「文件」就该同时看到分支状态和提交入口）
>   → **只做 A**，面板构成不动
>
> 注意：无论选哪个，`btn_file → openDrawer(START)` 这个关联**都不改**。
> B 改的是面板里装什么，不是哪个图标打开哪个面板。

---

## 4. 方案 B 详细设计

### 4.1 抽屉（改造后）

```
DrawerLayout (300dp)
└─ LinearLayout (vertical)
   ├─ Git 状态卡          仅「有 Git 仓库」时可见；右上角一个 Git 图标按钮（48dp 热区）
   ├─ 「工作区」小标题
   └─ RecyclerView rvFileTree   weight=1  ← 吃掉全部剩余高度
```

底部「Git 操作」卡从布局中删除。

### 4.2 BottomSheet

复用 `BottomSheetLogManager` 的同款范式（`CoordinatorLayout` + `FrameLayout` +
`BottomSheetBehavior`），新类 `BottomSheetGitManager`，对外 API 与日志面板保持一致：

```kotlin
class BottomSheetGitManager(activity: EditorActivity, sheet: View) {
    fun show()          // STATE_EXPANDED
    fun hide()          // STATE_HIDDEN
    fun isShowing(): Boolean
}
```

新布局 `code_layout_bottom_git.xml`：

- 顶部：4dp 拖柄 + 标题「Git 操作」+ 关闭按钮
- 第一组「常用」：提交 / 差异 / 历史
- 第二组「管理」：分支 / 配置
- 每行 **48dp 高**（现在是 44dp、12sp 文字挤在 300dp 里），图标 + 文字，
  形态对齐 `design-system.md` §3.3 的 `action` 变体
- 内容区可滚动；**底部不留固定动作条**，避免 §3.8 说的"浮层压内容"重演

### 4.3 互斥

日志 sheet 与 Git sheet 在同一个 `CoordinatorLayout` 里，**必须保证同一时刻只有一个展开**。

现有 `BottomSheetLogManager` 有一段"调试中强制 EXPANDED"的逻辑
（`debugLockCallback`，被拖到 COLLAPSED/HIDDEN 就弹回 EXPANDED）。
优先级定为：**调试态 > Git sheet** —— 断点进行中，点 Git 入口要么先收起日志再展开，
要么直接提示不可用。这一条要显式实现，不能靠"碰巧不冲突"。

### 4.4 入口与可见性

在 `EditorActivity` 里，Git 入口的可见性与现有的 Git 初始化分支**同一处**更新
（`gitIntegration?.setupUI()` 那条路径之后），避免出现"卡片隐藏了但入口还在"的第三种状态。

---

## 5. 分步实施（每步独立提交、可回滚）

| 步骤 | 内容 | 验证 |
|---|---|---|
| **0 ✅** | 修空壳：改为隐藏两个卡片的**容器** | 已完成，见 §5.1 |
| **1** | 新增 `code_layout_bottom_git.xml` + `BottomSheetGitManager`，抽屉内加 Git 图标入口；旧卡片先保留但默认 `gone` | 点图标能上滑、5 个动作都能触发原有逻辑 |
| **2** | 无 Git 时隐藏状态卡与入口 | 非 Git 目录下入口消失 |
| **3** | 与日志 sheet 的互斥 + 调试态优先级 | 两个 sheet 交替开合不重叠、不死锁 |
| **4** | 删除抽屉内旧 Git 卡、清理 `EditorActivity` 里的 7 行 hide 代码 | 全量回归 |

第 1 步保留旧卡片、第 4 步才删，是为了中间任何一步出问题都能单独回滚。

### 5.1 Step 0 实施记录（2026-12-11，已完成）

改动（2 个文件）：

1. `code_layout_navigation_drawer.xml`：给两张卡加 id（`gitStatusCard` / `gitActionsCard`），
   各加一行注释说明"整卡控制可见性"的原因。
2. `EditorActivity.kt` `initGit()` 的 else 分支：把原来 7 行 `findViewById(...).visibility = GONE`
   换成 2 行整卡隐藏。

没有加"在 Git 分支里把卡片重新设为 VISIBLE"的防御代码：`initGit()` 只在 `onCreate`
调用一次（`EditorActivity.kt:231`，无其它调用点），不存在同一实例内先无 Git 后有 Git 的路径；
Activity 重建会重新 inflate 布局，默认就是 VISIBLE。

实测（440dpi，1dp = 2.75px，截图 `108` 改前 / `109` 改后）：

| 指标 | 改前 | 改后 | 变化 |
|---|---|---|---|
| 「工作区」标题顶部 y | 80dp | 32dp | **上移 48dp** |
| 底部「Git 操作」卡占用 | 81.8dp + 12dp 外边距 | 无 | 文件树（`weight=1`）吸收 **≈94dp** |
| 顶部空状态卡 | 22dp 填充 + 24dp 外边距 | 无 | 同上 |

文件树可用高度增加约 94dp，按眼前文件行高（约 54dp/行）算是 **1.7 行**。

**未验证**：有 Git 仓库时的表现。这台设备上没有 `git` 可执行文件
（`which git` → 无），无法构造真实仓库；而本次改动**没有触碰 Git 分支的代码**，
卡片默认可见，属"未改动"而非"已验证"。等有真机 git 环境时补一次截图。

---

## 6. 验证清单

必须全部真机通过才算完成：

- [ ] **非 Git 目录**（当前 `/storage/emulated/0/PYScripts`）：抽屉无空卡；实测文件树高度
      增加 ≥ 46dp（用截图逐像素量，不用目测）
- [ ] **Git 目录**（临时 `git init` 一个目录）：状态卡显示分支与未提交数；Git 入口可见
- [ ] 点入口 → sheet 上滑 → 提交/差异/历史/分支/配置 五个动作都能打开各自原有界面
- [ ] sheet 打开时文件树仍可滚动（抽屉与 sheet 不互相遮挡）
- [ ] 与日志 sheet 交替开合 3 次，不出现两个同时展开
- [ ] 调试断点状态下点 Git 入口有明确行为（收起日志或提示），不卡死
- [ ] 浅色 + 深色各一遍
- [ ] 窄屏 393dp 下 sheet 内容不横向溢出

---

## 7. 风险

| 风险 | 应对 |
|---|---|
| 两个 BottomSheet 共存导致重叠 | 同一时刻只允许一个 EXPANDED；第 3 步专门做这一条并实测 |
| Git 初始化是异步的（`determineWorkspaceRoot` 之后才回调），入口可见性可能闪一次 | 入口默认 `gone`，只在确认有 Git 后置为可见，不做"先显示再隐藏" |
| 抽取布局时漏掉原有 id，导致 `GitIntegration.kt` 里 `findViewById` 返回 null | 保留原有 5 个按钮 id 不变（`btnGitCommit` 等），只换容器 |
| 改动触及 `EditorActivity.kt`（含编辑器白屏兜底逻辑，Wave 1 的成果） | 只增不删，白屏相关代码路径不动 |

---

## 8. 工作量

约 **0.5 天**，4 个提交（Step 0–4）。其中 Step 0 可立即独立交付。

---

## 9. 明确不做

- 文件行拖拽排序、长按菜单（"trailing 只允许一个"这条规范依赖它，另立议题）
- Git 功能增强（stash / cherry-pick / 冲突解决 UI）
- 抽屉宽度自适应（300dp 在 393dp 屏占 76%，但收窄会影响文件名可读性，需独立评估）
