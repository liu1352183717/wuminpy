# -*- coding: utf-8 -*-
"""悬浮窗可靠性测试：show 同步返回、close_all 线程安全、错误可见。"""
import json
import time

import wumin_ui.floaty as floaty
from wumin_ui import LinearLayout, TextView

res = {}


def build(ctx):
    box = LinearLayout(ctx, "vertical")
    box.padding(24, 16)
    box.background_color(0xFF37474F)
    t = TextView(ctx, "LIFECYCLE_TEST")
    t.text_size(18)
    t.text_color(0xFFFFFFFF)
    box.add_child(t)
    return box


try:
    res["permission"] = floaty.check_permission()

    # 1) show 返回时应已真实显示，position 立刻可信（不 sleep）
    t0 = time.time()
    win = floaty.panel(build, title="生命周期", x=120, y=640)
    res["show_ms"] = int((time.time() - t0) * 1000)
    res["pos_immediate"] = win.position()
    res["exists"] = win.exists
    res["native_before"] = floaty.native_count()

    # 2) move 后位置准确
    win.move(260, 820)
    time.sleep(0.3)
    res["pos_moved"] = win.position()

    # 3) Python 线程直接 close_all（之前是跨线程 removeView）
    floaty.close_all()
    time.sleep(0.4)
    res["native_after_close_all"] = floaty.native_count()
    res["active_after"] = floaty.active()

    # 4) 错误可视化：content 返回 None 应抛错
    try:
        floaty.show(lambda ctx: None)
        res["error_visible"] = False
    except Exception as exc:
        res["error_visible"] = "None" in repr(exc) or "floaty" in repr(exc)

except Exception as exc:
    import traceback
    res["error"] = repr(exc)
    res["tb"] = traceback.format_exc()[-600:]

open("/sdcard/PYScripts/floaty_lifecycle.json", "w").write(
    json.dumps(res, ensure_ascii=False, indent=1))
