# -*- coding: utf-8 -*-
"""视觉套件：截图、OCR、找图、找色、取色（AutoJS images/ocr 语义）。"""
import json
import time

RESULT = "/sdcard/PYScripts/auto_suite_vision.json"
passed, failed = [], []


def check(name, fn):
    try:
        ok = fn()
        (passed if ok else failed).append(name if ok else {"name": name, "err": "false"})
    except Exception as e:
        failed.append({"name": name, "err": "%s: %s" % (type(e).__name__, str(e)[:120])})


out = {}
try:
    import wumin.util.images as images
    import wumin.ocr

    shot = images.captureScreen()
    check("capture.screen", lambda: isinstance(shot, str) and shot.endswith(".png"))

    text = wumin.ocr.recognizeText(shot)
    out["ocr_sample"] = text[:200]
    check("ocr.has_target", lambda: "AUTOTARGET" in text.replace(" ", ""))

    items = wumin.ocr.recognizeTextItems(shot, min_score=0.3)
    out["items"] = len(items)
    check("ocr.items", lambda: len(items) >= 3)
    check("ocr.items_shape",
          lambda: all("text" in i and "box" in i for i in items))

    # 找图：用左上角区域当模板，应该能在同一屏找到
    import cv2
    img = cv2.imread(shot)
    cv2.imwrite("/sdcard/tpl_vision.png", img[0:100, 0:260])
    pos = images.findImage("/sdcard/tpl_vision.png", threshold=0.9)
    out["find_image"] = pos
    check("image.find", lambda: pos is not None)
    check("image.find_near_origin",
          lambda: pos is not None and pos[0] < 20 and pos[1] < 20)

    allm = images.findImageAll("/sdcard/tpl_vision.png", threshold=0.5, limit=3)
    check("image.find_all", lambda: allm.get("count", 0) >= 1)

    color = images.pixel(540, 500)
    out["pixel"] = color
    check("color.pixel_format",
          lambda: isinstance(color, str) and color.startswith("#") and len(color) == 7)

    cpos = images.findColor("#FFFFFF", threshold=12)
    out["find_color"] = cpos
    check("color.find", lambda: cpos is not None)

    # 区域 OCR + 按文字找坐标
    import time as _t
    t0 = _t.time()
    region_text = wumin.ocr.recognizeTextRegion(0, 0, 1080, 320, image=shot)
    region_ms = (_t.time() - t0) * 1000
    out["region_ms"] = round(region_ms, 1)
    check("ocr.region_faster", lambda: region_ms < 900)
    check("ocr.region_has_target",
          lambda: wumin.ocr.findText("AUTO_TARGET", image=shot, region=(0, 0, 1080, 320)) is not None)
    check("ocr.region_excludes_bottom", lambda: "尾部文本" not in region_text)

    pos = wumin.ocr.findText("AUTO_TARGET", image=shot)
    out["find_text"] = pos
    check("ocr.find_text", lambda: pos is not None and 0 <= pos[0] <= 1080)
    check("ocr.find_text_in_region",
          lambda: wumin.ocr.findText("AUTO_TARGET", image=shot, region=(0, 0, 1080, 320)) is not None)
    check("ocr.find_text_missing_in_region",
          lambda: wumin.ocr.findText("尾部文本", image=shot, region=(0, 0, 1080, 320)) is None)
except Exception as e:
    failed.append({"name": "fatal", "err": "%s: %s" % (type(e).__name__, str(e)[:150])})

data = {"total": len(passed) + len(failed), "passed": passed,
        "failed": failed, "info": out}
try:
    open(RESULT, "w").write(json.dumps(data, ensure_ascii=False))
except Exception:
    pass
print(json.dumps({"passed": len(passed), "failed": len(failed)}))
