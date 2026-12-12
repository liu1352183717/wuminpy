# UI 测试套件

在设备上运行（需要 App 里 MCP 服务已启动）：

```bash
python3 run_ui_all.py
```

| 套件 | 覆盖 |
|---|---|
| suite_ui_core.ui.py | 全控件属性回读、批量构建、局部回退、多页重渲染（24 项） |
| suite_ui_brutal.ui.py | 极端属性、500 次状态更新、300 节点、60 层嵌套、100 按钮点击、事件风暴、清空子树、20 次重渲染、300 项虚拟化（13 项） |
| suite_ui_lazy.ui.py | 空/1/500 条、20 次快速替换、滚动、移除（7 项） |

结果文件：`/sdcard/PYScripts/ui_suite_*.json`
