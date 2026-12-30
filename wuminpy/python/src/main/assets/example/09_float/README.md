# 09 悬浮窗例子

普通脚本和界面页都可以用同一个入口。

```python
from wumin import floaty
from wumin.ui import Button

win = floaty.Window(lambda: Button("关闭", on_click=win.close), draggable=True)
win.show()
```

把示例放在普通脚本顶层，或在已有 App 的事件回调里调用。`show()` 立即返回。
普通脚本的主体执行完后才开始处理点击和定时器，最后一个窗口关闭时脚本退出。
界面页沿用 App 的事件循环，App 退出时自动关闭所有所属窗口。仅切换路由时默认保留，
如需随页面销毁，创建窗口时传入 `scope=page.scope`。
`hide()` 仅隐藏，仍占用资源，调用 `show()` 可恢复。调用 `close()` 后请新建窗口。
需要登记 App 生命周期钩子时，仍可使用例 03、04 的 `FloatApp.run()`。

- `01_float_window.py`：**普通 `.py`**，直接运行就出现一个系统悬浮窗，没有界面页。
  拖标题行「悬浮窗 · 拖这里」移动窗口，输入框可输入，点「关闭悬浮窗」结束。
- `02_float_on_page.ui.py`：**`.ui.py` 界面页 + 悬浮窗**。页面里点「显示悬浮窗」在页面上方
  叠加一个可拖动、可输入的系统悬浮窗，两个界面共享同一个 State。
- `03_float_counter.py`：`FloatApp` + `State` 计数器（+1 / -1 / 重置），用 `app.drag(title)` 设置拖动柄。
- `04_float_clock.py`：`FloatApp` + `app.interval` 每秒刷新时间，演示悬浮窗里的定时器和 `on_create` 钩子。
- `05_float_notes.py`：多行输入框便签 + 字数统计 + 清空，演示悬浮窗输入法。
- `06_float_multi_on_page.ui.py`：页面里同时打开两个独立悬浮窗，每个可拖动、可单独关闭，「全部关闭」。
- `07_float_todo.py`：`Input` + `For` 动态列表的待办清单，悬浮窗里添加/删除条目。

所有例子都需要系统「显示在其他应用上层」权限：首次运行会跳到系统设置，允许后回来再运行一次。
`.py` 是普通脚本（直接出现悬浮窗）；`.ui.py` 是界面页脚本（页面 + 悬浮窗）。
