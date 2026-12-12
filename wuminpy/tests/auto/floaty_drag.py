# -*- coding: utf-8 -*-
"""拖动 + 贴边 + 不可拖动 测试。"""
import json, time
import wumin_ui.floaty as floaty
import wumin_auto as auto
from wumin_ui import LinearLayout, TextView

res = {}

def build(ctx):
    box = LinearLayout(ctx, "vertical")
    box.padding(24, 16)
    box.background_color(0xFF1E88E5)
    t = TextView(ctx, "拖我标题栏 DRAG_ME")
    t.text_size(22)
    t.text_color(0xFFFFFFFF)
    box.add_child(t)
    return box

try:
    # 阶段 1：可拖动
    win = floaty.panel(build, title="拖动测试", x=100, y=600)
    time.sleep(1.0)
    res["p0"] = win.position()
    auto.swipe(140, 622, 500, 1000, duration=600)
    time.sleep(1.0)
    res["p1_after_drag"] = win.position()
    res["drag_moved"] = res["p1_after_drag"] != res["p0"] or res["p1_after_drag"][1] > 900

    # 阶段 2：拖到右边缘，松手贴边
    x, y = win.position()
    auto.swipe(x + 30, y + 22, 1050, y + 30, duration=600)
    time.sleep(1.0)
    res["p2_snap"] = win.position()
    win.close()
    time.sleep(0.5)

    # 阶段 3：draggable=False 不应移动
    win2 = floaty.show(build, x=100, y=800, draggable=False)
    time.sleep(0.8)
    res["p3_before"] = win2.position()
    auto.swipe(140, 822, 500, 1400, duration=600)
    time.sleep(1.0)
    res["p3_after"] = win2.position()
    res["locked"] = res["p3_after"] == res["p3_before"]
    win2.close()
except Exception as e:
    import traceback
    res["error"] = repr(e)
    res["tb"] = traceback.format_exc()
open("/sdcard/PYScripts/floaty_drag.json", "w").write(json.dumps(res, ensure_ascii=False, indent=1))
