# -*- coding: utf-8 -*-
"""适配层测试：坐标缩放、区域换算、多候选、OCR 兜底点击。"""
import json
import os
import time

RESULT = "/sdcard/PYScripts/adapt_test.json"
MARK = "/sdcard/PYScripts/auto_click_ok.txt"
passed, failed = [], []


def check(name, fn):
    try:
        ok = fn()
        (passed if ok else failed).append(name if ok else {"name": name, "err": "false"})
    except Exception as e:
        failed.append({"name": name, "err": "%s: %s" % (type(e).__name__, str(e)[:120])})


out = {}
try:
    import wumin.util.adapt as adapt
    import wumin.auto as auto

    prof = adapt.device_profile(refresh=True)
    out["profile"] = prof
    check("profile.width", lambda: prof.get("width", 0) > 0)
    check("profile.sdk", lambda: prof.get("sdk", 0) >= 30)

    adapt.set_design(1080, 2376)
    real_w, real_h = auto.getDeviceSize()
    out["scale_center"] = adapt.scale(540, (1080 + 2376) and 1188)
    check("scale.center_x", lambda: abs(adapt.scale(540, 1188)[0] - real_w // 2) <= 2)
    check("scale.region", lambda: adapt.region(0, 0, 1080, 300)[2] == real_w)

    check("find_any", lambda: adapt.find_any(["不存在XYZ", "CLICK_ME"]) is not None)
    check("exists_any", lambda: adapt.exists_any(["副标题行", "AUTO_TARGET"]))

    try:
        if os.path.exists(MARK):
            os.remove(MARK)
    except Exception:
        pass
    clicked = adapt.tap_text("CLICK_ME", ocr=False)
    time.sleep(0.6)
    out["clicked"] = clicked
    check("tap_text.control", lambda: clicked is True)
    check("tap_text.callback",
          lambda: os.path.exists(MARK) and open(MARK).read().count("clicked") >= 1)

    pos = adapt.ocr_find_text("AUTO_TARGET")
    out["ocr_pos"] = pos
    check("ocr_find", lambda: pos is not None)
    check("tap_text.ocr_fallback",
          lambda: adapt.tap_text("尾部文本", ocr=True) is True)

    prof2 = adapt.device_profile()
    check("profile.cache", lambda: prof2.get("width") == prof.get("width"))
except Exception as e:
    failed.append({"name": "fatal", "err": "%s: %s" % (type(e).__name__, str(e)[:150])})

data = {"total": len(passed) + len(failed), "passed": passed,
        "failed": failed, "info": out}
try:
    open(RESULT, "w").write(json.dumps(data, ensure_ascii=False))
except Exception:
    pass
print(json.dumps({"passed": len(passed), "failed": len(failed)}, ensure_ascii=False))
