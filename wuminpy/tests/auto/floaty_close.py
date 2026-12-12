# -*- coding: utf-8 -*-
"""悬浮窗测试第二步：关闭所有悬浮窗并记录。"""
import json
import wumin_ui.floaty as floaty

res = {}
try:
    floaty.close_all()
    res["closed"] = True
except Exception as e:
    res["error"] = repr(e)
open("/sdcard/PYScripts/floaty_close.json", "w").write(json.dumps(res, ensure_ascii=False))
