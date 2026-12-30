# -*- coding: utf-8 -*-
"""关闭本脚本创建的悬浮窗并记录。"""
import json
from wumin import floaty

res = {}
try:
    from wumin.ui import Text
    win = floaty.show(Text('close'))
    floaty.close_all()
    assert win.closed and not floaty.active()
    res["closed"] = True
except Exception as e:
    res["error"] = repr(e)
open("/sdcard/PYScripts/floaty_close.json", "w").write(json.dumps(res, ensure_ascii=False))
