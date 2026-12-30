# -*- coding: utf-8 -*-
"""悬浮窗测试第一步：授权检查 → 显示面板 → 移动 → 记录坐标（延迟自动关闭）。"""
import json
import time

from wumin import floaty
from wumin.ui import Text

res = {}
try:
    res["permission"] = floaty.check_permission()
    if not res["permission"]:
        floaty.request_permission()
        res["need_permission"] = True
    else:
        def build():
            return Text("FLOATY_TEST", padding="18dp", background="@surface")

        win = floaty.show(build, draggable=True, snap=True, x=80, y=500)
        time.sleep(0.8)
        res["pos_initial"] = win.position()
        win.move(300, 900)
        time.sleep(0.5)
        res["pos_after_move"] = win.position()
        res["exists"] = win.exists
        win.scope.delay(2, win.close)
except Exception as e:
    floaty.close_all()
    import traceback
    res["error"] = repr(e)
    res["tb"] = traceback.format_exc()
open("/sdcard/PYScripts/floaty_show.json", "w").write(json.dumps(res, ensure_ascii=False, indent=1))
