# -*- coding: utf-8 -*-
import json, time
import wumin_ui.floaty as floaty
import wumin_auto as auto
from wumin_ui import LinearLayout, TextView

res = {}
def build(ctx):
    box = LinearLayout(ctx, "vertical")
    box.padding(24, 16)
    box.background_color(0xFF2E7D32)
    t = TextView(ctx, "SNAP_TEST")
    t.text_size(22)
    t.text_color(0xFFFFFFFF)
    box.add_child(t)
    return box

try:
    win = floaty.panel(build, title="贴边测试", x=100, y=700)
    time.sleep(1.0)
    res["start"] = win.position()
    # 拖到最左 → 应贴左边
    auto.swipe(200, 722, 5, 900, duration=700)
    time.sleep(1.0)
    res["left_snap"] = win.position()
    # 拖到最右 → 应贴右边
    x, y = win.position()
    auto.swipe(x + 100, y + 22, 1070, 1100, duration=700)
    time.sleep(1.0)
    res["right_snap"] = win.position()
    win.close()
except Exception as e:
    import traceback
    res["error"] = repr(e); res["tb"] = traceback.format_exc()
open("/sdcard/PYScripts/floaty_snap.json", "w").write(json.dumps(res, ensure_ascii=False, indent=1))
