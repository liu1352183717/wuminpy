# -*- coding: utf-8 -*-
"""多设备适配示例：按设计稿坐标操作、多候选查找、OCR 兜底点击。"""
import wumin.util.adapt as adapt

# 1) 设备画像（分辨率/密度/厂商/SDK/是否宽屏）
print(adapt.device_profile(refresh=True))

# 2) 设计稿坐标 → 真机坐标（换手机不用改脚本）
adapt.set_design(1080, 2376)
print("中心点:", adapt.scale(540, 1188))
print("顶部区域:", adapt.region(0, 0, 1080, 300))

# 3) 多候选查找：不同版本按钮文案不同也能找到
node = adapt.find_any(["确定", "好的", "确认"])
print("多候选:", node)

# 4) 控件找不到时用 OCR 找字兜底，再点坐标
print("OCR 找字:", adapt.ocr_find_text("设置"))

# 5) 一键点击（控件优先，OCR 兜底）
# print("点击结果:", adapt.tap_text("WLAN"))
