# 自动化配方（08_recipes）

把常见手机自动化流程拆成可直接跑的脚本，改顶部常量即可复用。

| 文件 | 场景 | 关键点 |
|---|---|---|
| 10_wait_then_click.py | 等文字出现再点 | 轮询代替 sleep，避免抢跑 |
| 11_form_autofill.py | 表单按顺序填写 | 找 editable 节点 → setText |
| 12_safe_click.py | 安全点击 | 包名白名单 + 危险词黑名单 |
| 13_list_batch_click.py | 列表批量点开再返回 | 默认 DRY_RUN，只统计不点 |
| 14_ocr_scan.py | 截屏 OCR 全文 + 关键词定位 | 控件树读不到时的兜底 |
| 15_floaty_console.py | 悬浮窗控制台 | 开始/停止后台循环任务 |
| 16_notification_pipeline.py | 通知栏读取与关键词过滤 | 展开通知 → 读文本 → 收起 |
| 17_clipboard_watch.py | 盯剪贴板，变化即落盘并提示 | 需要 App 在前台（Android 10+ 剪贴板限制） |
| 18_screen_watch_ocr.py | 定时截屏 OCR 盯关键词 | 命中即存档截图 + Toast 提示 |
| 19_app_archive.py | 批量拉起应用并截图归档 | 巡检/素材采集 |

## 使用建议

- 先跑默认配置（多数脚本 `DRY_RUN = True`），确认输出符合预期再改 False。
- 涉及支付、删除、发送等操作，用 `12_safe_click.py` 里的白名单/黑名单思路包一层。
- 需要跨设备跑的坐标，配合 `wumin.util.adapt` 缩放。
- 想要“跑完提醒我”，用 `from wumin.util import android; android.toast("提示文字")`；应用内通知会由统一的服务通知中心聚合，不提供脚本级独立通知。
- 剪贴板读取受系统限制：App 不在前台时读不到内容（17 号配方需保持前台/悬浮窗）。
