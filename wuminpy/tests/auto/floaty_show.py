# -*- coding: utf-8 -*-
"""悬浮窗测试第一步：授权检查 → 显示面板 → 移动 → 记录坐标（不关闭）。"""
import json
import time

import wumin_ui.floaty as floaty
from wumin_ui import LinearLayout, TextView

res = {}
try:
    res["permission"] = floaty.check_permission()
    if not res["permission"]:
        floaty.request_permission()
        res["need_permission"] = True
    else:
        def build(ctx):
            box = LinearLayout(ctx, "vertical")
            box.padding(24, 16)
            box.background_color(0xF01F2933)
            t = TextView(ctx, "悬浮窗测试 FLOATY_OK")
            t.text_size(16)
            t.text_color(0xFFFFFFFF)
            box.add_child(t)
            return box

        win = floaty.panel(build, title="悬浮窗测试", x=80, y=500)
        time.sleep(0.8)
        res["pos_initial"] = win.position()
        win.move(300, 900)
        time.sleep(0.5)
        res["pos_after_move"] = win.position()
        res["exists"] = win.exists
except Exception as e:
    import traceback
    res["error"] = repr(e)
    res["tb"] = traceback.format_exc()
open("/sdcard/PYScripts/floaty_show.json", "w").write(json.dumps(res, ensure_ascii=False, indent=1))
