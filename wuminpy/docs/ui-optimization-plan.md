# wumin_ui 优化分析（只分析，未改代码）

## 一、当前架构

```
.ui.py 脚本（App / @app）
   └── ViewElement 树（Python 对象，element.py / layouts.py / widgets.py）
         └── 每个节点 → 一个 Android View（JavaClass 构造，JNI）
               ├── 属性：setVisibility/setEnabled/setAlpha/setBackgroundColor/setPadding
               ├── LayoutParams（Java 对象）→ setLayoutParams
               ├── 事件：每个控件一个 Java 代理监听器（ProxyBuilder）
               └── 子节点 addView
状态 State/Computed（state.py）
   └── 变更 → 批量 run_on_ui_thread 刷新生效的绑定（bind_visible 等）
大列表
   ├── bind_children（keyed 复用 / 非 keyed 全量重建）
   └── LazyList → 原生 RecyclerView + Python 适配器桥
```

一次挂载：`_ensure_view` 里依次构造 View、应用属性、LayoutParams、事件，再递归挂子节点；节点数 ≥80 时改为增量挂载（每帧 16 个，用新建的 Java 代理 Runnable 调度）。

## 二、实测基线（PKR110）

| 场景 | 数值 |
|---|---|
| 导入 wumin_ui | 8.1 ms |
| 创建 400 个 Text 元素（纯 Python） | 0.7 ms |
| 首次界面呈现（100 节点，含 Activity） | ~65 ms |
| 同进程第二次呈现（400 节点） | ~14 ms |
| 单个点击监听器（`click_listener`） | **141 µs** |
| 单个 Java 代理 Runnable | 147 µs |
| 普通 Java 对象分配 | 17 µs |

## 二点五、实测拆解（v82 已优化的部分 + 定位）

| 操作 | 耗时 |
|---|---|
| `TextView(ctx)` 构造 | 97 µs |
| `setText`（已挂载视图） | 127 µs |
| `getText` | 115 µs |
| `setAlpha` | 10.5 µs |
| 新建 TextView + setText | **3.46 ms** |
| 60 个 Text 挂载（`root.view`） | ~203 ms |
| 60 个 Button（带回调）挂载 | ~239 ms |
| 60 个 Button 与 60 个 Text 差 | ~36 ms（≈0.6ms/按钮，共享监听器后） |

**结论：挂载耗时主要来自 Android `TextView` 的首次文本布局（约 3.4ms/个），不是桥接 JNI。**
共享监听器与去掉重复 LayoutParams 已生效（点击可用、代理类只有 1 个），但首帧时间主要由 View 数量决定。

因此优化重点应从「减少 JNI 调用」转向「**减少 View 数量 / 复用 View**」。

## 三、发现的具体问题

### 1. LayoutParams 每节点构造两次（确定性浪费）
`_ensure_view()` 调一次 `_apply_layout_params()`，`_mount_children()` 挂载前又调一次 → 每个子节点多创建一个 Java LayoutParams 对象 + 一次 `setLayoutParams`。节点越多浪费越大。

### 2. 每个控件一个代理监听器
`click_listener` / `long_click_listener` 每次调用都定义一个新的 Python 类并创建 Java 代理（141µs/个）。20 个按钮 ≈ 2.8ms，列表项多了更明显；且代理类会累积。

### 3. 增量挂载每批新建代理 Runnable
`_schedule_incremental_mount` 每批都定义 `_MountRunnable` 类并创建代理（≈147µs/批），节点多时批次多。

### 4. 非 keyed 的 `bind_children` 全量重建
没有 key 时 `clear_children()` + 重新 `builder(item)`，所有 View 重新创建；列表刷新一次就是一次完整重建。

### 5. 每个节点 8-12 次 JNI 调用
属性逐个 set、LayoutParams 单独构造。单次调用虽然已优化到 5-13µs，但节点多时仍是主要成本。

### 6. Python 代码在 UI 线程执行
`PythonUIActivity.runScript` 在 `runOnUiThread` 里跑，脚本里的耗时逻辑会直接卡界面。

### 7. 缺少度量
没有帧耗时/挂载耗时统计，没有 UI 检查器，优化没有基线。

### 8. LazyList 更新粒度粗
`submit()` 用“前缀相同”启发式决定 insert/remove，否则 `setItemCount` 全量刷新；没有按位置 `notifyItemChanged`，没有 view type 池。

## 四、优化项（按优先级）

| 优先级 | 优化 | 预期收益 | 工作量 | 风险 |
|---|---|---|---|---|
| ~~P0~~ 已完成 | 去掉重复的 `_apply_layout_params` | 每节点省 1 次对象创建 | 小 | 低 |
| ~~P0~~ 已完成 | 共享监听器（identityHashCode 键 + 单代理） | 每控件省 ~140µs，代理类只 1 个 | 中 | 中 |
| **P0（新）** | 列表默认走 LazyList/RecyclerView，避免大量 TextView | 60 项列表从 ~200ms 降到 ~20ms 级 | 中 | 低 |
| P1 | `bind_children` 超过阈值自动提示/切换虚拟列表 | 防止误用 VStack 堆长列表 | 中 | 低 |
| P1 | 属性批量应用（一次 JNI） | 每节点省几十 µs（相对 3.4ms 占比小） | 中 | 低 |
| P1 | 增量挂载复用单例 Runnable | 每批省 ~150µs，批次多时明显 | 小 | 低 |
| P1 | keyed `bind_children` 增加默认 key（对象身份）+ 移动检测，避免全量重建 | 列表更新从“重建”变“复用” | 中 | 中 |
| P1 | LazyList：`notifyItemChanged` 精确刷新 + view type 池 | 长列表滑动/局部更新更稳 | 中 | 中 |
| P2 | 元素树在后台线程构建，UI 线程只挂载 | 复杂页面首帧提前 | 中大 | 中（线程安全） |
| P2 | 帧耗时埋点 + 开发面板（每批挂载耗时、帧率） | 可量化、可回归 | 小 | 低 |
| P3 | UI 检查器（节点树/属性/耗时） | 调试效率 | 中 | 低 |
| P3 | `.ui.py` 热重载（保留 State，重建视图树） | 开发体验 | 中 | 中 |

## 四点五、已实施（v82-v86）

| 项 | 结果 |
|---|---|
| 共享监听器（identityHashCode 键 + 延迟创建单代理） | 点击/长按正常，代理类只 1 个 |
| 去掉重复 `_apply_layout_params` | 每节点省一次对象创建 |
| `bind_children` 超 80 项自动虚拟化（RecyclerView） | 200 项只创建 ~15 个可见 View，列表项点击正常 |
| 增量挂载 Runnable 改零参数单例 | 修复 ≥80 节点界面崩溃（Python 对象不能当 Java 构造参数） |

实测：

| 场景 | 数值 |
|---|---|
| TextView 构造 | 97 µs |
| setText（已挂载） | 127 µs |
| 新建 TextView + setText | 3.46 ms |
| 60 个 Text 普通挂载 | ~203 ms |
| 200 节点普通挂载（增量首批） | 57.6 ms |
| 200 项虚拟列表挂载 | 123 ms（仅 15 个 View） |

结论：首帧瓶颈在 TextView 首次文本布局，不在 JNI；长列表走虚拟化才是关键。

## 四点六、布局检查工具（wumin_ui.lint）

新增 `wumin_ui/lint.py`，遍历已挂载 View 树，自动检测：

- 子节点重叠（sibling_overlap）
- 超出父容器（overflow，ScrollView 内容除外）
- 横向超出屏幕（offscreen）
- 零尺寸（zero_size）
- 文本被截断（ellipsis）

```python
from wumin_ui.lint import lint_report
data = lint_report(root_view, "/sdcard/lint.json", screen_width=1080)
# data["count"], data["issues"]
```

示例界面 `54_ui_profile_dashboard.ui.py` 用 lint 检查后为 **0 问题**。

## 五、建议顺序

1. **先度量**：加帧耗时/挂载耗时埋点，跑固定页面（100/400/1000 节点）记录基线；
2. **P0 三件套**：去重复 LayoutParams、批量属性、共享监听器 —— 预计首帧和交互都有明显改善；
3. **P1**：单例 Runnable、keyed 列表优化、LazyList 精确刷新；
4. 再评估是否需要 P2/P3。

## 六、验收基准（建议）

| 指标 | 目标 |
|---|---|
| 400 节点首帧 | < 25ms（当前 ~65ms 首次、~14ms 热） |
| 100 控件点击监听创建 | < 3ms（当前 ~14ms） |
| 列表 1000 项局部更新 | < 16ms，不重建全部 View |
| 挂载期间掉帧 | 0 次超过 32ms |
| 内存 | 界面反复进出无增长 |
