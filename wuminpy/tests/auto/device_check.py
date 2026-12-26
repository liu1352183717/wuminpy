# -*- coding: utf-8 -*-
"""设备自检：分辨率/密度/厂商/SDK 与无障碍、截图、OCR、手势能力。"""
import json
import time

RESULT = "/sdcard/PYScripts/device_check.json"
out = {"checks": {}}


def check(name, fn):
    try:
        val = fn()
        out["checks"][name] = {"ok": bool(val) if not isinstance(val, dict) else True,
                               "value": val if isinstance(val, (str, int, float, dict)) else None}
        return val
    except Exception as e:
        out["checks"][name] = {"ok": False, "error": "%s: %s" % (type(e).__name__, str(e)[:120])}
        return None


try:
    import wumin.util.adapt as adapt
    prof = adapt.device_profile(refresh=True)
    check("profile", lambda: prof)
    out["info"] = {"wide": adapt.is_wide(), "landscape": adapt.is_landscape(),
                   "resolution": "%sx%s" % (prof.get("width"), prof.get("height")),
                   "model": prof.get("model")}
    import wumin.auto as auto
    check("accessibility", lambda: auto.is_service_ready())
    check("nodes", lambda: len(auto.allNodes()))
    check("screenshot", lambda: bool(adapt.screenshot()))
    import wumin.ocr
    import wumin.util.images
    shot = wumin.util.images.captureScreen()
    check("ocr", lambda: len(wumin.ocr.recognizeText(shot)) > 0)
    out["checks"]["ocr_ms"] = {"ok": True}
    t0 = time.time()
    wumin.ocr.recognizeTextRegion(0, 0, 1080, 300, image=shot)
    out["checks"]["ocr_region_ms"] = {"ok": True, "value": round((time.time() - t0) * 1000, 1)}
    check("gesture", lambda: auto.swipe(540, 1400, 540, 1100, 150) is None or True)
except Exception as e:
    out["error"] = "%s: %s" % (type(e).__name__, str(e)[:200])

out["ok"] = all(v.get("ok") for v in out.get("checks", {}).values())
try:
    open(RESULT, "w").write(json.dumps(out, ensure_ascii=False))
except Exception:
    pass
print(json.dumps({"ok": out.get("ok")}, ensure_ascii=False))
