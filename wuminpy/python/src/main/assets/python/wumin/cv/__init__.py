"""wumin.cv —— 找图 / 找色（OpenCV 实现，纯 Python 调用）。

坐标一律是传入图片的像素坐标；截屏场景下即屏幕坐标。
"""
import os

import numpy as np

DEFAULT_THRESHOLD = 0.8
_cv2_module = None


def _load_cv2():
    """加载 OpenCV；首次失败时用 wumin_cv2_hook 预加载组件库后重试。"""
    global _cv2_module
    if _cv2_module is not None:
        return _cv2_module
    try:
        import cv2
    except (ImportError, OSError):
        try:
            import wumin_cv2_hook
            wumin_cv2_hook.preload()
        except Exception:
            pass
        import cv2
    _cv2_module = cv2
    return _cv2_module


def _as_image(x):
    """接受文件路径或已解码的 ndarray。"""
    if isinstance(x, np.ndarray):
        return x
    return _imread(x)


def _imread_raw(path):
    """读图，保留 alpha 通道。"""
    cv2 = _load_cv2()
    img = cv2.imread(path, cv2.IMREAD_UNCHANGED)
    if img is None:
        from PIL import Image
        with Image.open(path) as im:
            arr = np.asarray(im.convert("RGBA"))
            img = arr[:, :, [2, 1, 0, 3]]
    return img


def _imread(path):
    cv2 = _load_cv2()
    img = cv2.imread(path, cv2.IMREAD_COLOR)
    if img is not None:
        return img
    from PIL import Image
    with Image.open(path) as im:
        return np.asarray(im.convert("RGB"))[:, :, ::-1].copy()


def _parse_region(region):
    """region: "x,y,w,h"；返回 (x, y, w, h) 或 None。"""
    if not region:
        return None
    parts = [int(float(v)) for v in str(region).replace(" ", "").split(",")]
    if len(parts) != 4:
        raise ValueError("region 需为 x,y,w,h")
    return tuple(parts)


def _crop(img, region):
    r = _parse_region(region)
    if not r:
        return img, 0, 0
    x, y, w, h = r
    ih, iw = img.shape[:2]
    x = max(0, min(x, iw - 1))
    y = max(0, min(y, ih - 1))
    w = max(1, min(w, iw - x))
    h = max(1, min(h, ih - y))
    return img[y:y + h, x:x + w], x, y


def _hex_to_bgr(color):
    c = color.strip().lstrip("#")
    if len(c) == 3:
        c = "".join(ch * 2 for ch in c)
    if len(c) != 6:
        raise ValueError("颜色需为 #RRGGBB 或 #RGB")
    r, g, b = int(c[0:2], 16), int(c[2:4], 16), int(c[4:6], 16)
    return np.array([b, g, r], np.uint8)


def find_image(image, template, threshold=DEFAULT_THRESHOLD, region="", max_results=5,
               scale_min=1.0, scale_max=1.0, scale_x_min=None, scale_x_max=None,
               scale_y_min=None, scale_y_max=None, steps=3,
               angle_min=0.0, angle_max=0.0, angle_steps=1):
    """模板匹配找图，返回 [{x, y, w, h, score}]。"""
    cv2 = _load_cv2()
    hay = _as_image(image)
    tpl_raw = _imread_raw(template) if not isinstance(template, np.ndarray) else template
    if tpl_raw is None:
        raise ValueError("模板读取失败: %s" % template)
    alpha = None
    if tpl_raw.ndim == 3 and tpl_raw.shape[2] == 4:
        alpha = tpl_raw[:, :, 3]
        tpl0 = tpl_raw[:, :, :3]
    else:
        tpl0 = tpl_raw
    hay, ox, oy = _crop(hay, region)
    th, tw = tpl0.shape[:2]
    hh, hw = hay.shape[:2]
    if tw > hw or th > hh:
        return {"ok": True, "count": 0, "matches": [], "note": "模板比搜索区域大"}

    sx_lo = scale_x_min if scale_x_min is not None else scale_min
    sx_hi = scale_x_max if scale_x_max is not None else scale_max
    sy_lo = scale_y_min if scale_y_min is not None else scale_min
    sy_hi = scale_y_max if scale_y_max is not None else scale_max
    n_steps = max(1, min(5, int(steps)))
    xs_ = np.linspace(sx_lo, sx_hi, n_steps) if sx_hi > sx_lo else np.array([sx_lo])
    ys_ = np.linspace(sy_lo, sy_hi, n_steps) if sy_hi > sy_lo else np.array([sy_lo])
    n_ang = max(1, min(5, int(angle_steps)))
    angs = np.linspace(float(angle_min), float(angle_max), n_ang) if angle_max > angle_min else np.array([float(angle_min)])
    combos = [(float(a), float(b), float(c)) for a in xs_ for b in ys_ for c in angs]
    if len(combos) > 25:  # 兜底：等距抽样，保持覆盖范围
        idx = np.linspace(0, len(combos) - 1, 25).astype(int)
        combos = [combos[i] for i in idx]

    if alpha is not None and float(alpha.min()) < 250 and sx_lo == sx_hi == 1.0 and sy_lo == sy_hi == 1.0:
        # 透明背景模板：只比较 alpha>0 的像素，用带掩码的平方差
        cv2 = _load_cv2()
        # 只用完全不透明的核心像素，避免半透明边缘被背景色拉低分数
        core = alpha >= 250
        if int(core.sum()) < 10:
            core = alpha > 0
        mask = np.where(core, 255, 0).astype(np.uint8)
        res = cv2.matchTemplate(hay, tpl0, cv2.TM_SQDIFF_NORMED, mask=mask)
        res = np.nan_to_num(res, nan=1.0, posinf=1.0, neginf=1.0)
        sim = 1.0 - res
        ys, xs = np.where(sim >= threshold)
        raw = []
        for y, x in zip(ys, xs):
            raw.append((float(sim[y, x]), int(x) + ox, int(y) + oy,
                        tpl0.shape[1], tpl0.shape[0], (1.0, 1.0)))
        raw.sort(key=lambda r: -r[0])
        out = []
        for score, x, y, w, h, sc in raw:
            if any(abs(x - m["x"]) < w * 0.5 and abs(y - m["y"]) < h * 0.5 for m in out):
                continue
            out.append({"x": x, "y": y, "w": w, "h": h,
                        "cx": x + w // 2, "cy": y + h // 2,
                        "score": round(score, 4), "scale": 1.0})
            if len(out) >= max_results:
                break
        return {"ok": True, "count": len(out), "matches": out, "alpha": True}

    # 大图用「半分辨率粗搜 + 全分辨率精修」，速度约 4 倍
    coarse = hw * hh > 1_200_000
    factor = 0.5 if coarse else 1.0
    hay_small = cv2.resize(hay, None, fx=factor, fy=factor,
                           interpolation=cv2.INTER_AREA) if coarse else hay

    raw = []
    for sc in combos:
        sx, sy, ang = sc
        tw_s = max(4, int(round(tw * sx)))
        th_s = max(4, int(round(th * sy)))
        tpl = tpl0 if (tw_s == tw and th_s == th) else cv2.resize(
            tpl0, (tw_s, th_s), interpolation=cv2.INTER_AREA)
        if abs(ang) > 1e-6:
            hh0, ww0 = tpl.shape[:2]
            diag = int(np.ceil(np.hypot(ww0, hh0)))
            M = cv2.getRotationMatrix2D((ww0 / 2.0, hh0 / 2.0), ang, 1.0)
            M[0, 2] += diag / 2.0 - ww0 / 2.0
            M[1, 2] += diag / 2.0 - hh0 / 2.0
            tpl = cv2.warpAffine(tpl, M, (diag, diag), borderMode=cv2.BORDER_REPLICATE)
        if tpl.shape[1] > hw or tpl.shape[0] > hh:
            continue
        if coarse:
            t_small = cv2.resize(tpl, None, fx=factor, fy=factor, interpolation=cv2.INTER_AREA)
            if t_small.shape[0] < 2 or t_small.shape[1] < 2:
                continue
            res_s = cv2.matchTemplate(hay_small, t_small, cv2.TM_CCOEFF_NORMED)
            res_s = np.nan_to_num(res_s, nan=-1.0)
            ys, xs = np.where(res_s >= max(0.4, threshold - 0.15))
            if len(xs) == 0:
                continue
            order = np.argsort(-res_s[ys, xs])[:4]
            margin = max(2, int(round(1.0 / factor)))
            for idx in order:
                coarse_score = float(res_s[ys[idx], xs[idx]])
                cx = int(round(xs[idx] / factor))
                cy = int(round(ys[idx] / factor))
                if coarse_score >= 0.95 and len(combos) == 1:
                    # 粗搜已经非常确定，位置误差 ±2px，直接返回
                    raw.append((min(1.0, coarse_score), cx + ox, cy + oy,
                                tpl.shape[1], tpl.shape[0], (sx, sy, ang)))
                    continue
                x0 = max(0, cx - margin); y0 = max(0, cy - margin)
                x1 = min(hw, cx + tw + margin); y1 = min(hh, cy + th + margin)
                win = hay[y0:y1, x0:x1]
                if win.shape[0] < th or win.shape[1] < tw:
                    continue
                r2 = cv2.matchTemplate(win, tpl, cv2.TM_CCOEFF_NORMED)
                r2 = np.nan_to_num(r2, nan=-1.0)
                y2, x2 = np.unravel_index(np.argmax(r2), r2.shape)
                score = float(r2[y2, x2])
                if score >= threshold:
                    raw.append((score, x0 + int(x2) + ox, y0 + int(y2) + oy,
                                tpl.shape[1], tpl.shape[0], (sx, sy, ang)))
            continue
        # 均匀色块用相关系数会退化（方差≈0），改为按颜色找连通块
        flat = float(tpl.reshape(-1, 3).std(axis=0).max()) < 1.0
        if flat:
            mean = tpl.reshape(-1, 3).mean(axis=0)
            dev = float(np.abs(tpl.reshape(-1, 3).astype(np.float32) - mean).max())
            tol = int(max(8, dev + 8))
            mask = cv2.inRange(hay, np.clip(mean - tol, 0, 255).astype(np.uint8),
                               np.clip(mean + tol, 0, 255).astype(np.uint8))
            cnts, _ = cv2.findContours(mask, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
            for c in cnts:
                x, y, w, h = cv2.boundingRect(c)
                if 0.5 <= (w * h) / float(max(1, tpl.shape[0] * tpl.shape[1])) <= 2.0:
                    raw.append((1.0, x + ox, y + oy, w, h, 1.0))
            flat_done = True
        else:
            flat_done = False
            res = cv2.matchTemplate(hay, tpl, cv2.TM_CCOEFF_NORMED)
            res = np.nan_to_num(res, nan=-1.0)
        if flat_done:
            continue
        ys, xs = np.where(res >= threshold)
        w, h = tpl.shape[1], tpl.shape[0]
        for y, x in zip(ys, xs):
            raw.append((float(res[y, x]), int(x) + ox, int(y) + oy, int(w), int(h), (sx, sy, ang)))

    raw.sort(key=lambda r: -r[0])
    out = []
    for score, x, y, w, h, sc in raw:
        if isinstance(sc, tuple):
            sx_v, sy_v = float(sc[0]), float(sc[1])
            ang_v = float(sc[2]) if len(sc) > 2 else 0.0
        else:
            sx_v = sy_v = float(sc)
            ang_v = 0.0
        sc_out = round(sx_v, 3) if abs(sx_v - sy_v) < 1e-6 else None
        dup = False
        for m in out:
            ix = max(0, min(x + w, m["x"] + m["w"]) - max(x, m["x"]))
            iy = max(0, min(y + h, m["y"] + m["h"]) - max(y, m["y"]))
            inter = ix * iy
            union = w * h + m["w"] * m["h"] - inter
            if union > 0 and inter / union > 0.3:
                dup = True
                break
        if dup:
            continue
        item = {"x": x, "y": y, "w": w, "h": h,
                "cx": x + w // 2, "cy": y + h // 2,
                "score": round(score, 4), "scale": sc_out,
                "angle": round(ang_v, 1)}
        if sc_out is None:
            item["scale_x"] = round(sx_v, 3)
            item["scale_y"] = round(sy_v, 3)
        out.append(item)
        if len(out) >= max_results:
            break
    return {"ok": True, "count": len(out), "matches": out}


def find_color(image, color, tolerance=10, region="", limit=10, mode="all"):
    """找色：返回匹配点。mode=first 返回第一个，all 返回最多 limit 个。"""
    cv2 = _load_cv2()
    img = _as_image(image)
    img, ox, oy = _crop(img, region)
    bgr = _hex_to_bgr(color).astype(np.int16)
    tol = int(max(0, tolerance))
    lower = np.clip(bgr - tol, 0, 255).astype(np.uint8)
    upper = np.clip(bgr + tol, 0, 255).astype(np.uint8)
    mask = cv2.inRange(img, lower, upper)
    ys, xs = np.where(mask > 0)
    total = len(xs)
    points = []
    for i in range(min(total, int(limit) if mode != "first" else 1)):
        points.append({"x": int(xs[i]) + ox, "y": int(ys[i]) + oy})
    result = {"ok": True, "count": total, "points": points}
    if total:
        result["bbox"] = {"x": int(xs.min()) + ox, "y": int(ys.min()) + oy,
                          "w": int(xs.max() - xs.min() + 1),
                          "h": int(ys.max() - ys.min() + 1)}
    return result


def parse_points(text):
    """解析 "0,0,#ff0000;10,5,#00ff00" 为 [(dx,dy,color), ...]。"""
    pts = []
    for item in str(text).split(";"):
        item = item.strip()
        if not item:
            continue
        parts = [x.strip() for x in item.split(",")]
        if len(parts) != 3:
            raise ValueError("每段格式应为 dx,dy,#rrggbb")
        pts.append((int(float(parts[0])), int(float(parts[1])), parts[2]))
    return pts


def _shift_mask(mask, dx, dy):
    return np.roll(np.roll(mask, -dy, axis=0), -dx, axis=1)


def find_multi_color(image, points, tolerance=10, region="", limit=10):
    """多点找色。points: [(dx, dy, "#rrggbb"), ...]，第一个点作为基准（通常 0,0）。"""
    img = _as_image(image)
    img, ox, oy = _crop(img, region)
    if not points:
        raise ValueError("points 不能为空")
    cv2 = _load_cv2()
    base_mask = None
    for dx, dy, color in points:
        bgr = _hex_to_bgr(color).astype(np.int16)
        tol = int(max(0, tolerance))
        mask = cv2.inRange(img, np.clip(bgr - tol, 0, 255).astype(np.uint8),
                           np.clip(bgr + tol, 0, 255).astype(np.uint8))
        mask = _shift_mask(mask, int(dx), int(dy))
        base_mask = mask if base_mask is None else cv2.bitwise_and(base_mask, mask)
    ys, xs = np.where(base_mask > 0)
    out = []
    seen = set()
    for x, y in zip(xs.tolist(), ys.tolist()):
        if (x, y) in seen:
            continue
        seen.add((x, y))
        out.append({"x": x + ox, "y": y + oy})
        if len(out) >= int(limit):
            break
    return {"ok": True, "count": int(len(xs)), "points": out}


def find_shape(image, template, threshold=0.85, region="", max_results=5,
               min_area_ratio=0.4, max_area_ratio=2.5):
    """轮廓形状匹配（Hu 矩）：对旋转、缩放不敏感，适合图标/按钮等明显形状。"""
    cv2 = _load_cv2()
    img = _as_image(image)
    img, ox, oy = _crop(img, region)
    tpl_raw = _imread_raw(template) if not isinstance(template, np.ndarray) else template
    tpl = tpl_raw[:, :, :3] if (tpl_raw.ndim == 3 and tpl_raw.shape[2] == 4) else tpl_raw

    def binarize(a):
        gray = cv2.cvtColor(a, cv2.COLOR_BGR2GRAY) if a.ndim == 3 else a
        gray = cv2.GaussianBlur(gray, (3, 3), 0)
        _, th = cv2.threshold(gray, 0, 255, cv2.THRESH_BINARY + cv2.THRESH_OTSU)
        return th

    t_th = binarize(tpl)
    t_cnts, _ = cv2.findContours(t_th, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
    if not t_cnts:
        return {"ok": True, "count": 0, "matches": [], "note": "模板没有可识别轮廓"}
    t_cnt = max(t_cnts, key=cv2.contourArea)
    t_area = cv2.contourArea(t_cnt)
    if t_area <= 1:
        return {"ok": True, "count": 0, "matches": [], "note": "模板轮廓太小"}

    th = binarize(img)
    cnts, _ = cv2.findContours(th, cv2.RETR_EXTERNAL, cv2.CHAIN_APPROX_SIMPLE)
    out = []
    for c in cnts:
        area = cv2.contourArea(c)
        if area <= 1:
            continue
        ratio = area / t_area
        if ratio < min_area_ratio or ratio > max_area_ratio:
            continue
        d = float(cv2.matchShapes(t_cnt, c, cv2.CONTOURS_MATCH_I1, 0.0))
        score = 1.0 / (1.0 + d)
        if score < threshold:
            continue
        x, y, w, h = cv2.boundingRect(c)
        out.append({"x": x + ox, "y": y + oy, "w": w, "h": h,
                    "cx": x + ox + w // 2, "cy": y + oy + h // 2,
                    "score": round(score, 4), "distance": round(d, 4),
                    "area_ratio": round(ratio, 3)})
    out.sort(key=lambda m: -m["score"])
    return {"ok": True, "count": len(out), "matches": out[:max_results]}


def find_feature(image, template, method="SIFT", ratio=0.75, min_matches=6,
                 region="", ransac=3.0):
    """特征点匹配（SIFT/ORB + 单应）：支持旋转、缩放、拉伸、透视变形。"""
    cv2 = _load_cv2()
    img = _as_image(image)
    img, ox, oy = _crop(img, region)
    tpl_raw = _imread_raw(template) if not isinstance(template, np.ndarray) else template
    tpl = tpl_raw[:, :, :3] if (tpl_raw.ndim == 3 and tpl_raw.shape[2] == 4) else tpl_raw

    g1 = cv2.cvtColor(img, cv2.COLOR_BGR2GRAY) if img.ndim == 3 else img
    g2 = cv2.cvtColor(tpl, cv2.COLOR_BGR2GRAY) if tpl.ndim == 3 else tpl

    name = str(method).upper()
    detector = cv2.SIFT_create() if name == "SIFT" else cv2.ORB_create(nfeatures=2000)
    norm = cv2.NORM_L2 if name == "SIFT" else cv2.NORM_HAMMING
    k1, d1 = detector.detectAndCompute(g1, None)
    k2, d2 = detector.detectAndCompute(g2, None)
    if d1 is None or d2 is None or len(k1) < 2 or len(k2) < 2:
        return {"ok": True, "count": 0, "matches": [], "note": "特征点不足", "method": name}

    bf = cv2.BFMatcher(norm)
    pairs = bf.knnMatch(d2, d1, k=2)   # 模板为 query，场景为 train
    good = []
    for pair in pairs:
        if len(pair) < 2:
            continue
        m, n = pair
        if m.distance < ratio * n.distance:
            good.append(m)

    result = {"ok": True, "count": 0, "matches": [], "method": name,
              "good_matches": len(good), "keypoints": [len(k2), len(k1)]}
    if len(good) < int(min_matches):
        return result

    src = np.float32([k2[m.queryIdx].pt for m in good]).reshape(-1, 1, 2)
    dst = np.float32([k1[m.trainIdx].pt for m in good]).reshape(-1, 1, 2)
    H, mask = cv2.findHomography(src, dst, cv2.RANSAC, float(ransac))
    if H is None:
        return result
    inliers = int(mask.sum()) if mask is not None else 0
    th, tw = tpl.shape[:2]
    corners = np.float32([[0, 0], [tw, 0], [tw, th], [0, th]]).reshape(-1, 1, 2)
    proj = cv2.perspectiveTransform(corners, H).reshape(-1, 2)
    xs, ys = proj[:, 0], proj[:, 1]
    x0, y0 = float(xs.min()), float(ys.min())
    x1, y1 = float(xs.max()), float(ys.max())
    score = inliers / float(max(1, len(good)))
    match = {
        "x": int(round(x0)) + ox, "y": int(round(y0)) + oy,
        "w": int(round(x1 - x0)), "h": int(round(y1 - y0)),
        "cx": int(round((x0 + x1) / 2)) + ox, "cy": int(round((y0 + y1) / 2)) + oy,
        "score": round(score, 4), "inliers": inliers,
        "corners": [[int(round(p[0])) + ox, int(round(p[1])) + oy] for p in proj],
    }
    result["matches"] = [match]
    result["count"] = 1
    return result


def _bgr_to_hex(bgr):
    b, g, r = int(bgr[0]), int(bgr[1]), int(bgr[2])
    return "#%02X%02X%02X" % (r, g, b)


def color_at(image, points, region=""):
    """取色：points 形如 "x,y;x2,y2" 或 [(x,y), ...]。"""
    img = _as_image(image)
    img, ox, oy = _crop(img, region)
    if isinstance(points, str):
        pts = []
        for item in points.replace(" ", "").split(";"):
            if not item:
                continue
            a, b = item.split(",")
            pts.append((int(float(a)), int(float(b))))
    else:
        pts = [(int(p[0]), int(p[1])) for p in points]
    out = []
    h, w = img.shape[:2]
    for x, y in pts:
        if 0 <= x < w and 0 <= y < h:
            out.append({"x": x + ox, "y": y + oy, "color": _bgr_to_hex(img[y, x])})
        else:
            out.append({"x": x + ox, "y": y + oy, "color": None, "error": "超出范围"})
    return {"ok": True, "count": len(out), "points": out}


def color_check(image, x, y, color, tolerance=10, region=""):
    """判断某点颜色是否接近目标色。"""
    img = _as_image(image)
    img, ox, oy = _crop(img, region)
    h, w = img.shape[:2]
    px, py = int(x) - ox, int(y) - oy
    if not (0 <= px < w and 0 <= py < h):
        return {"ok": False, "error": "坐标超出范围"}
    b, g, r = [int(v) for v in img[py, px]]
    actual = "#%02X%02X%02X" % (r, g, b)
    tgt = _hex_to_bgr(color)
    diff = max(abs(b - int(tgt[0])), abs(g - int(tgt[1])), abs(r - int(tgt[2])))
    return {"ok": True, "match": diff <= int(tolerance), "actual": actual,
            "target": color, "diff": diff, "tolerance": int(tolerance)}


def find_color_any(image, colors, tolerance=10, region="", limit=10):
    """多颜色匹配：同时找多种颜色，返回命中点及对应颜色。"""
    cv2 = _load_cv2()
    img = _as_image(image)
    img, ox, oy = _crop(img, region)
    if isinstance(colors, str):
        colors = [c.strip() for c in colors.split(",") if c.strip()]
    out = []
    total = 0
    for color in colors:
        bgr = _hex_to_bgr(color).astype(np.int16)
        tol = int(max(0, tolerance))
        mask = cv2.inRange(img, np.clip(bgr - tol, 0, 255).astype(np.uint8),
                           np.clip(bgr + tol, 0, 255).astype(np.uint8))
        ys, xs = np.where(mask > 0)
        total += len(xs)
        for i in range(min(len(xs), int(limit) - len(out))):
            out.append({"x": int(xs[i]) + ox, "y": int(ys[i]) + oy, "color": color})
        if len(out) >= int(limit):
            break
    return {"ok": True, "count": total, "points": out}


def find_color_regions(image, color, tolerance=10, region="", min_area=20, max_regions=10):
    """找色并聚类成连通区域（返回 bbox），适合找按钮/色块。"""
    cv2 = _load_cv2()
    img = _as_image(image)
    img, ox, oy = _crop(img, region)
    bgr = _hex_to_bgr(color).astype(np.int16)
    tol = int(max(0, tolerance))
    mask = cv2.inRange(img, np.clip(bgr - tol, 0, 255).astype(np.uint8),
                       np.clip(bgr + tol, 0, 255).astype(np.uint8))
    n, labels, stats, centroids = cv2.connectedComponentsWithStats(mask, connectivity=8)
    regions = []
    for i in range(1, n):
        x, y, w, h, area = [int(v) for v in stats[i]]
        if area < int(min_area):
            continue
        regions.append({"x": x + ox, "y": y + oy, "w": w, "h": h, "area": area,
                        "cx": int(centroids[i][0]) + ox, "cy": int(centroids[i][1]) + oy})
    regions.sort(key=lambda r: -r["area"])
    return {"ok": True, "count": len(regions), "regions": regions[:int(max_regions)]}


def find_images(image, templates, threshold=DEFAULT_THRESHOLD, region="", max_results=3):
    """多图查找：一次匹配多个模板，返回各自的命中结果。"""
    if isinstance(templates, str):
        paths = [t.strip() for t in templates.replace("\n", ";").replace(",", ";").split(";") if t.strip()]
    else:
        paths = list(templates)
    img = _as_image(image)
    found = []
    per = []
    for path in paths:
        try:
            r = find_image(img, path, threshold=threshold, region=region, max_results=max_results)
        except Exception as exc:
            per.append({"template": path, "error": str(exc), "count": 0})
            continue
        per.append({"template": path, "count": r["count"]})
        for m in r["matches"]:
            item = dict(m)
            item["template"] = path
            found.append(item)
    found.sort(key=lambda m: -m.get("score", 0))
    return {"ok": True, "count": len(found), "matches": found, "per_template": per}
