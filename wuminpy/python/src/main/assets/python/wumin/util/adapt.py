# -*- coding: utf-8 -*-
"""多设备适配层：坐标缩放、区域换算、设备画像、多候选查找、OCR 兜底点击。

用法：
    import wumin.util.adapt as adapt
    adapt.set_design(1080, 2376)      # 设计稿尺寸
    adapt.click(540, 1200)            # 自动按屏幕比例换算
    adapt.tap_text("确定")             # 先找控件，找不到用 OCR 找字再点
    adapt.find_any(["确定", "好的", "确认"])
"""

import time

_DESIGN = {"w": None, "h": None}
_PROFILE = {}


def _auto():
    import wumin.auto as auto
    return auto


def device_profile(refresh=False):
    """分辨率 / 密度 / 厂商 / 型号 / SDK。"""
    if _PROFILE and not refresh:
        return dict(_PROFILE)
    p = {}
    # 优先用 Activity 的 DisplayMetrics（不依赖无障碍）
    try:
        from wumin.util.context import get_current_activity
        act = get_current_activity(required=False)
        if act is not None:
            dm = act.getResources().getDisplayMetrics()
            p["width"] = int(dm.widthPixels)
            p["height"] = int(dm.heightPixels)
            p["density"] = float(dm.density)
            p["density_dpi"] = int(dm.densityDpi)
    except Exception:
        pass
    if not p.get("width"):
        # 后台脚本没有 Activity：用 WindowManager + DisplayMetrics（不依赖无障碍）
        try:
            from wumin.util.context import get_application_context
            from wumin.bridge import JavaClass
            ctx = get_application_context()
            dm = JavaClass("android.util.DisplayMetrics")()
            wm = ctx.getSystemService("window")
            wm.getDefaultDisplay().getRealMetrics(dm)
            p["width"] = int(dm.widthPixels)
            p["height"] = int(dm.heightPixels)
            p["density"] = float(dm.density)
            p["density_dpi"] = int(dm.densityDpi)
        except Exception:
            pass
    if not p.get("width"):
        try:
            w, h = _auto().getDeviceSize()
            p["width"], p["height"] = int(w), int(h)
        except Exception:
            p["width"] = p["height"] = 0
    try:
        from wumin.bridge import JavaClass
        Build = JavaClass("android.os.Build")
        p["brand"] = str(Build.BRAND)
        p["manufacturer"] = str(Build.MANUFACTURER)
        p["model"] = str(Build.MODEL)
        try:
            p["sdk"] = int(JavaClass("android.os.Build$VERSION").SDK_INT)
        except Exception:
            pass
    except Exception:
        pass
    try:
        from wumin.util.context import get_current_activity
        act = get_current_activity(required=False)
        if act is not None:
            dm = act.getResources().getDisplayMetrics()
            p["density"] = float(dm.density)
            p["density_dpi"] = int(dm.densityDpi)
    except Exception:
        pass
    if "density" not in p:
        p["density"] = 1.0
    if p["width"] and p["height"]:
        p["base"] = "portrait" if p["height"] >= p["width"] else "landscape"
        dp_w = p["width"] / p["density"]
        p["wide"] = dp_w >= 600  # 平板/折叠屏展开
        p["aspect"] = round(p["width"] / p["height"], 3)
    _PROFILE.update(p)
    return dict(_PROFILE)


def set_design(width, height):
    """设置设计稿尺寸（脚本里写坐标的基准）。"""
    _DESIGN["w"] = int(width)
    _DESIGN["h"] = int(height)


def _base():
    p = device_profile()
    bw = _DESIGN["w"] or p.get("width") or 1080
    bh = _DESIGN["h"] or p.get("height") or 2376
    return bw, bh, p.get("width") or bw, p.get("height") or bh


def scale(x, y=None):
    """设计稿坐标 → 真机坐标。scale(x, y) 或 scale((x, y))。"""
    if y is None and isinstance(x, (tuple, list)):
        x, y = x[0], x[1]
    bw, bh, rw, rh = _base()
    sx = rw / float(bw) if bw else 1.0
    sy = rh / float(bh) if bh else 1.0
    if y is None:
        return int(round(x * sx))
    return (int(round(x * sx)), int(round(y * sy)))


def region(x, y, w, h):
    """设计稿区域 → 真机区域 (x, y, w, h)。"""
    bw, bh, rw, rh = _base()
    sx = rw / float(bw) if bw else 1.0
    sy = rh / float(bh) if bh else 1.0
    return (int(round(x * sx)), int(round(y * sy)),
            int(round(w * sx)), int(round(h * sy)))


def is_wide():
    return bool(device_profile().get("wide"))


def is_landscape():
    return device_profile().get("base") == "landscape"


def click(x, y=None, delay=0):
    """按设计稿坐标点击（自动缩放）。"""
    if y is None and isinstance(x, (tuple, list)):
        x, y = x[0], x[1]
    scaled = scale(x, y)
    return _auto().click(scaled[0], scaled[1], delay)


def swipe(x1, y1, x2, y2, duration=300):
    a = scale(x1, y1)
    b = scale(x2, y2)
    return _auto().swipe(a[0], a[1], b[0], b[1], duration)


def find_any(texts, timeout=0):
    """多候选查找：依次尝试 text 精确 → textContains → descContains。"""
    auto = _auto()
    if isinstance(texts, str):
        texts = [texts]
    deadline = time.monotonic() + max(0.0, float(timeout))
    finders = (auto.text, auto.textContains, auto.descContains)
    while True:
        for finder in finders:
            for t in texts:
                try:
                    node = finder(t).findOne(timeout=0)
                    if node is not None:
                        return node
                except Exception:
                    continue
        if time.monotonic() >= deadline:
            return None
        time.sleep(0.15)


def exists_any(texts):
    return find_any(texts) is not None


def ocr_find_text(text, region_=None):
    """OCR 找字，返回 (cx, cy) 或 None。"""
    import wumin.ocr
    import wumin.util.images
    shot = wumin.util.images.captureScreen()
    if region_:
        return wumin.ocr.findText(text, image=shot, region=region_)
    return wumin.ocr.findText(text, image=shot)


def tap_text(text, ocr=True, offset=(0, 0)):
    """先按控件点；找不到再用 OCR 找字点坐标。返回 True/False。"""
    node = find_any([text])
    if node is not None:
        try:
            if node.click():
                return True
        except Exception:
            pass
        c = node.center()
        if c:
            return _auto().click(c[0] + offset[0], c[1] + offset[1])
    if not ocr:
        return False
    pos = ocr_find_text(text)
    if not pos:
        return False
    return _auto().click(pos[0] + offset[0], pos[1] + offset[1])


def tap_any(texts, ocr=True):
    """多候选点击：控件优先，全部失败再用 OCR 逐个尝试。"""
    for t in (texts if not isinstance(texts, str) else [texts]):
        if tap_text(t, ocr=False):
            return True
    if ocr:
        for t in (texts if not isinstance(texts, str) else [texts]):
            pos = ocr_find_text(t)
            if pos:
                return _auto().click(pos[0], pos[1])
    return False


def screenshot():
    import wumin.util.images
    return wumin.util.images.captureScreen()


def safe_back(times=1):
    for _ in range(times):
        try:
            _auto().back()
        except Exception:
            pass
