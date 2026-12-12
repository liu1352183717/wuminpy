# -*- coding: utf-8 -*-
"""悬浮窗示例：在其他应用之上显示一个可拖动的小面板。"""
import time

import wumin_ui.floaty as floaty
from wumin_ui import LinearLayout, TextView

if not floaty.check_permission():
    print("需要「显示在其他应用上层」权限，正在打开设置…")
    floaty.request_permission()
    raise SystemExit("授权后重新运行本脚本")

counter = {"n": 0}


def build(ctx):
    box = LinearLayout(ctx, "vertical")
    box.padding(24, 16)
    box.background_color(0xF01F2933)

    label = TextView(ctx, "已点击 0 次")
    label.text_size(15)
    label.text_color(0xFFFFFFFF)
    box.add_child(label)

    btn = TextView(ctx, "点我")
    btn.text_size(15)
    btn.text_color(0xFF64B5F6)
    btn.padding(0, 12)

    def on_click():
        counter["n"] += 1
        label.text("已点击 %d 次" % counter["n"])
        if counter["n"] >= 3:
            win.close()

    btn.on_click(on_click)
    box.add_child(btn)
    return box


win = floaty.panel(build, title="悬浮窗示例", x=80, y=400)
print("悬浮窗已显示，位置:", win.position())

time.sleep(20)
print("最终位置:", win.position())
win.close()
print("已关闭")
