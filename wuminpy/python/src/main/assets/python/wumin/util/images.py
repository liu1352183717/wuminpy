# -*- coding: utf-8 -*-
"""AutoJS 风格 images 模块：截图、找图、找色、取色。

依赖 wumin.cv（OpenCV）与无障碍截图；用法：

    import wumin.util.images as images
    img = images.captureScreen()
    pos = images.findImage("/sdcard/tpl.png", threshold=0.85)
    color = images.pixel(540, 1200)
"""
import os
import time

_cv_mod = None


def _cv():
    """OpenCV 栈按需加载：只用截图时不付出 numpy/cv2 的导入开销。"""
    global _cv_mod
    if _cv_mod is None:
        import wumin.cv as _m
        _cv_mod = _m
    return _cv_mod

_last_image = {"path": None}


def captureScreen(path=None):
    """截屏并返回图片路径（默认 /sdcard/.wumin_screen.png）。"""
    if path is None:
        path = "/sdcard/.wumin_screen_%d.png" % int(time.time() * 1000)
    try:
        from wumin.auto.device import takeScreenshot
        got = takeScreenshot(path)
        if got:
            _last_image["path"] = got
            return got
    except Exception:
        pass
    raise RuntimeError("截图失败：需要开启无障碍服务或授权截屏")


def snapshot():
    """当前截图（没有就截一张）。"""
    path = _last_image["path"]
    if path and os.path.exists(path):
        return path
    return captureScreen()


def readImage(path):
    return path


def saveImage(path, dest):
    import shutil
    shutil.copyfile(path, dest)
    return dest


def findImage(template, threshold=0.8, region="", limit=1, image=None):
    """找图，返回 (x, y) 或 None；template 为模板图片路径。"""
    target = image or snapshot()
    res = _cv().find_image(target, template, threshold=threshold, region=region, max_results=limit)
    if not res:
        return None
    first = res[0] if isinstance(res, (list, tuple)) else res
    if isinstance(first, dict):
        return (int(first.get("x", first.get("left", 0))), int(first.get("y", first.get("top", 0))))
    return first


def findImageAll(template, threshold=0.8, region="", limit=10, image=None):
    target = image or snapshot()
    return _cv().find_image(target, template, threshold=threshold, region=region, max_results=limit)


def findColor(color, threshold=4, region="", image=None, limit=1):
    """找色，返回 (x, y) 或 None。"""
    target = image or snapshot()
    res = _cv().find_color(target, color, tolerance=threshold, region=region, limit=limit)
    if not res:
        return None
    first = res[0] if isinstance(res, (list, tuple)) else res
    if isinstance(first, dict):
        return (int(first.get("x", 0)), int(first.get("y", 0)))
    return first


def findColorAny(colors, threshold=4, region="", image=None):
    target = image or snapshot()
    return _cv().find_color_any(target, colors, tolerance=threshold, region=region)


def pixel(x, y, image=None):
    """取屏幕颜色，返回 "#RRGGBB"（AutoJS 语义）。"""
    target = image or snapshot()
    res = _cv().color_at(target, [(int(x), int(y))])
    try:
        if isinstance(res, dict):
            points = res.get("points") or res.get("colors") or []
            if points and isinstance(points[0], dict):
                return points[0].get("color")
        if isinstance(res, (list, tuple)) and res:
            first = res[0]
            return first.get("color") if isinstance(first, dict) else first
    except Exception:
        pass
    return res


def findShape(template, threshold=0.85, region="", image=None):
    target = image or snapshot()
    return _cv().find_shape(target, template, threshold=threshold, region=region)


def findFeature(template, method="SIFT", image=None):
    target = image or snapshot()
    return _cv().find_feature(target, template, method=method)


def findImages(templates, threshold=0.8, region="", image=None):
    target = image or snapshot()
    return _cv().find_images(target, templates, threshold=threshold, region=region)
