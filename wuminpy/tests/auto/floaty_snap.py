# -*- coding: utf-8 -*-
import json, time
from wumin import floaty
import wumin.auto as auto
from wumin.ui import Text

res = {}
def build():
    return Text("FLOATY_TEST", padding="18dp", background="@surface")

try:
    win = floaty.show(build, draggable=True, snap=True, x=100, y=700)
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
    floaty.close_all()
    import traceback
    res["error"] = repr(e); res["tb"] = traceback.format_exc()
open("/sdcard/PYScripts/floaty_snap.json", "w").write(json.dumps(res, ensure_ascii=False, indent=1))
