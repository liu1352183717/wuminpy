# -*- coding: utf-8 -*-
"""视觉套件（依赖感知）：截图常驻；OCR/OpenCV 依赖可用时运行完整断言，缺失时记 skipped。"""
import json
import os
import time

RESULT = "/sdcard/PYScripts/auto_suite_vision.json"
passed, failed, skipped = [], [], []


def check(name, fn):
    try:
        ok = fn()
        (passed if ok else failed).append(name if ok else {"name": name, "err": "false"})
    except Exception as e:
        failed.append({"name": name, "err": "%s: %s" % (type(e).__name__, str(e)[:120])})


def skip(name, reason):
    skipped.append({"name": name, "reason": reason})


OCR_CASES = (
    "ocr.has_target", "ocr.items", "ocr.items_shape",
    "ocr.region_faster", "ocr.region_has_target", "ocr.region_excludes_bottom",
    "ocr.find_text", "ocr.find_text_in_region", "ocr.find_text_missing_in_region",
)
VISION_CASES = (
    "image.find", "image.find_near_origin", "image.find_all",
    "color.pixel_format", "color.find",
)

out = {}
try:
    import wumin.util.images as images

    shot = None
    cap_err = None
    try:
        shot = images.captureScreen()
    except Exception as e:
        cap_err = "screen capture unavailable: %s: %s" % (
            type(e).__name__, str(e)[:100])
    out["shot"] = shot
    if cap_err:
        out["capture_error"] = cap_err

    def capture_screen():
        if not isinstance(shot, str) or not shot.endswith(".png"):
            raise AssertionError("bad screenshot path %r" % (shot,))
        if not os.path.exists(shot):
            raise AssertionError("screenshot file missing: %r" % (shot,))
        return True

    if cap_err:
        skip("capture.screen", cap_err)
    else:
        check("capture.screen", capture_screen)

    deps = {"numpy": False, "cv2": False, "ocr": False}
    reasons = {}
    try:
        import numpy  # noqa: F401
        deps["numpy"] = True
    except Exception as e:
        reasons["numpy"] = "%s: %s" % (type(e).__name__, str(e)[:80])
    try:
        import cv2  # noqa: F401
        deps["cv2"] = True
    except Exception as e:
        reasons["cv2"] = "%s: %s" % (type(e).__name__, str(e)[:80])
    ocr_mod = None
    try:
        import wumin.ocr as ocr_mod
    except Exception as e:
        reasons["ocr"] = "%s: %s" % (type(e).__name__, str(e)[:80])
        ocr_mod = None

    out["deps"] = deps
    out["dep_errors"] = reasons

    missing_cv = [name for name in ("numpy", "cv2") if not deps[name]]
    visual_reason = ("missing " + "/".join(missing_cv)) if missing_cv else None
    if missing_cv:
        ocr_reason = "missing " + "/".join(missing_cv)
    elif ocr_mod is None:
        ocr_reason = "wumin.ocr unavailable: %s" % reasons.get("ocr", "import failed")
    else:
        deps["ocr"] = True
        ocr_reason = None

    if shot is not None and ocr_mod is not None and ocr_reason is None:
        text = ocr_mod.recognizeText(shot)
        out["ocr_sample"] = text[:200]
        check("ocr.has_target",
              lambda: "AUTOTARGET" in text.replace(" ", ""))
        items = ocr_mod.recognizeTextItems(shot, min_score=0.3)
        out["items"] = len(items)
        check("ocr.items", lambda: len(items) >= 3)
        check("ocr.items_shape",
              lambda: all("text" in i and "box" in i for i in items))
        t0 = time.time()
        region_text = ocr_mod.recognizeTextRegion(0, 0, 1080, 320, image=shot)
        region_ms = (time.time() - t0) * 1000
        out["region_ms"] = round(region_ms, 1)
        check("ocr.region_faster", lambda: region_ms < 900)
        check("ocr.region_has_target",
              lambda: ocr_mod.findText("AUTO_TARGET", image=shot,
                                       region=(0, 0, 1080, 320)) is not None)
        check("ocr.region_excludes_bottom",
              lambda: "尾部文本" not in region_text)
        pos = ocr_mod.findText("AUTO_TARGET", image=shot)
        out["find_text"] = pos
        check("ocr.find_text",
              lambda: pos is not None and 0 <= pos[0] <= 1080)
        check("ocr.find_text_in_region",
              lambda: ocr_mod.findText("AUTO_TARGET", image=shot,
                                       region=(0, 0, 1080, 320)) is not None)
        check("ocr.find_text_missing_in_region",
              lambda: ocr_mod.findText("尾部文本", image=shot,
                                       region=(0, 0, 1080, 320)) is None)
    else:
        for name in OCR_CASES:
            skip(name, cap_err if shot is None else
                 (ocr_reason or "wumin.ocr unavailable"))

    if shot is not None and visual_reason is None:
        import cv2
        img = cv2.imread(shot)
        if img is None:
            raise RuntimeError("cv2 failed to read screenshot: %r" % (shot,))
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
              lambda: isinstance(color, str) and color.startswith("#")
              and len(color) == 7)
        cpos = images.findColor("#FFFFFF", threshold=12)
        out["find_color"] = cpos
        check("color.find", lambda: cpos is not None)
    else:
        for name in VISION_CASES:
            skip(name, cap_err if shot is None else visual_reason)
except Exception as e:
    failed.append({"name": "fatal", "err": "%s: %s" % (type(e).__name__, str(e)[:150])})

data = {"total": len(passed) + len(failed) + len(skipped),
        "passed": passed, "failed": failed, "skipped": skipped, "info": out}
try:
    with open(RESULT, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False)
except Exception:
    pass
print(json.dumps({"passed": len(passed), "failed": len(failed),
                  "skipped": len(skipped)}, ensure_ascii=False))
