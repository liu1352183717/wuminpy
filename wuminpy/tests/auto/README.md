# 无障碍 / 视觉测试

```bash
python3 run_auto_all.py
```

- suite_auto_core.py：选择器、点击、输入、等待、手势（25 项）
- suite_auto_events.py：click / scroll / window_state / off（6 项）
- suite_auto_vision.py：截图、OCR、找图、找色、取色（9 项）

前置：App 无障碍服务已开启；MCP 服务运行中。
结果：/sdcard/PYScripts/auto_suite_*.json

## 适配层 / 设备自检

```bash
python3 device_check.py   # 输出 /sdcard/PYScripts/device_check.json
python3 adapt_test.py     # 需先打开 target_ui.ui.py
```
