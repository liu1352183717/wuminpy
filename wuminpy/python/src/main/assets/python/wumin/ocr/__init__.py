"""wumin.ocr —— 纯 Python OCR（onnxruntime + OpenCV/numpy，无 torch/paddle）。

模型：dbnet（检测）+ angle_net（方向）+ crnn_lite_lstm（识别）+ keys.txt。
默认模型目录：/sdcard/脚本_/OCR/assets

用法：
    import wumin.ocr
    r = wumin.ocr.ocr_image("/sdcard/x.jpg")
    print(wumin.ocr.text_of(r))
"""
import os

import numpy as np

MODEL_DIR = "/sdcard/脚本_/OCR/assets"
DET_MODEL = os.path.join(MODEL_DIR, "dbnet.onnx")
REC_MODEL = os.path.join(MODEL_DIR, "crnn_lite_lstm.onnx")
ANGLE_MODEL = os.path.join(MODEL_DIR, "angle_net.onnx")
KEYS_FILE = os.path.join(MODEL_DIR, "keys.txt")

_sessions = {}
_keys = None


def _session(path):
    s = _sessions.get(path)
    if s is None:
        from wumin.ml import runtime as ort
        s = ort.Session(path)
        _sessions[path] = s
    return s


def keys():
    global _keys
    if _keys is None:
        with open(KEYS_FILE, "r", encoding="utf-8") as f:
            _keys = [line.rstrip("\n") for line in f]
    return _keys


def _run(model, arr):
    s = _session(model)
    out = s.run({s.input_names[0]: arr})
    return list(out.values())[0]


def _imread(path):
    try:
        from wumin.cv import _load_cv2
        cv2 = _load_cv2()
        img = cv2.imread(path, cv2.IMREAD_COLOR)
        if img is not None:
            return img
    except ImportError:
        pass
    from PIL import Image
    with Image.open(path) as im:
        return np.asarray(im.convert("RGB"))[:, :, ::-1].copy()


def _norm_det(img):
    x = img.astype(np.float32)
    x = (x / 255.0 - np.array([0.485, 0.456, 0.406], np.float32)) / np.array([0.229, 0.224, 0.225], np.float32)
    return np.ascontiguousarray(x.transpose(2, 0, 1)[None])


def _norm_rec(img):
    x = img.astype(np.float32)
    x = (x / 255.0 - 0.5) / 0.5
    return np.ascontiguousarray(x.transpose(2, 0, 1)[None])


def _resize_keep(img, h, max_w=None):
    ih, iw = img.shape[:2]
    if ih <= 0 or iw <= 0:
        return None
    w = max(2, int(round(iw * h / float(ih))))
    if max_w:
        w = min(w, max_w)
    from wumin.cv import _load_cv2
    cv2 = _load_cv2()
    return cv2.resize(img, (w, h), interpolation=cv2.INTER_LINEAR)


def _order_points(box):
    """把 4 个点排成 左上、右上、右下、左下（按坐标排序，避免镜像）。"""
    pts = np.asarray(box, np.float32).reshape(4, 2)
    by_x = sorted(pts.tolist(), key=lambda p: (p[0], p[1]))
    left = sorted(by_x[:2], key=lambda p: p[1])
    right = sorted(by_x[2:], key=lambda p: p[1])
    tl, bl = left[0], left[1]
    tr, br = right[0], right[1]
    return np.array([tl, tr, br, bl], np.float32)


def _crop_box(img, box):
    from wumin.cv import _load_cv2
    cv2 = _load_cv2()
    box = _order_points(box)
    w = int(max(np.linalg.norm(box[0] - box[1]), np.linalg.norm(box[2] - box[3])))
    h = int(max(np.linalg.norm(box[0] - box[3]), np.linalg.norm(box[1] - box[2])))
    dst = np.array([[0, 0], [w, 0], [w, h], [0, h]], np.float32)
    M = cv2.getPerspectiveTransform(box, dst)
    if w < 2 or h < 2:
        return None
    return cv2.warpPerspective(img, M, (w, h))


def detect(img, det_thresh=0.3, max_side=960, min_area=30):
    """返回文本框（4 点）列表。"""
    from wumin.cv import _load_cv2
    cv2 = _load_cv2()
    h, w = img.shape[:2]
    scale = min(1.0, max_side / float(max(h, w)))
    rw, rh = int(round(w * scale)), int(round(h * scale))
    rh = max(32, (rh // 32) * 32)
    rw = max(32, (rw // 32) * 32)
    resized = cv2.resize(img, (rw, rh))
    prob = _run(DET_MODEL, _norm_det(resized))
    prob = np.asarray(prob)
    if prob.ndim == 4:
        prob = prob[0, 0]
    elif prob.ndim == 3:
        prob = prob[0]
    # 输出网格可能和输入不同，按比例映射
    ph, pw = prob.shape[:2]
    mask = (prob > det_thresh).astype(np.uint8) * 255
    contours, _ = cv2.findContours(mask, cv2.RETR_LIST, cv2.CHAIN_APPROX_SIMPLE)
    boxes = []
    for c in contours:
        if cv2.contourArea(c) < min_area:
            continue
        rect = cv2.minAreaRect(c)
        (cx, cy), (bw, bh), ang = rect
        # unclip：按面积/周长扩展，避免只框到笔画中心
        area = max(1.0, bw * bh)
        perimeter = 2.0 * (bw + bh) + 1e-6
        dist = area * 2.5 / perimeter
        rect = ((cx, cy), (bw + 2 * dist, bh + 2 * dist), ang)
        box = cv2.boxPoints(rect)
        box[:, 0] = np.clip(box[:, 0] * (rw / float(pw)) / scale, 0, w - 1)
        box[:, 1] = np.clip(box[:, 1] * (rh / float(ph)) / scale, 0, h - 1)
        if max(bw, bh) < 8:
            continue
        boxes.append(box)
    # 按 y 再 x 排序
    boxes.sort(key=lambda b: (float(np.min(b[:, 1])), float(np.min(b[:, 0]))))
    return boxes


def _angle(crop):
    from wumin.cv import _load_cv2
    cv2 = _load_cv2()
    h, w = crop.shape[:2]
    if h < 2 or w < 2:
        return 0
    im = cv2.resize(crop, (192, 32))
    out = _run(ANGLE_MODEL, _norm_rec(im))
    out = np.asarray(out).reshape(-1)
    return 180 if int(out.argmax()) == 1 else 0


def _rec(crop, max_w=320):
    im = _resize_keep(crop, 32, max_w)
    if im is None or im.shape[1] < 2:
        return "", 0.0
    out = _run(REC_MODEL, _norm_rec(im))
    out = np.asarray(out)          # (T,1,C)
    if out.ndim == 2:
        out = out[:, None, :]
    idx = out.argmax(axis=2)[:, 0]
    logits = out[:, 0, :]
    logits = logits - logits.max(axis=1, keepdims=True)
    probs = np.exp(logits)
    probs = probs / probs.sum(axis=1, keepdims=True)
    conf = probs.max(axis=1)
    chars = keys()
    text, scores = [], []
    prev = -1
    for i, k in enumerate(idx):
        if k == prev or k == 0:
            prev = k
            continue
        prev = k
        # 模型 index 0 为 CTC blank，字符表从 1 开始对应
        if 0 < k <= len(chars):
            text.append(chars[k - 1])
            scores.append(float(conf[i]))
    return "".join(text), (sum(scores) / len(scores) if scores else 0.0)


def _prep_rec(crop, max_w=320):
    im = _resize_keep(crop, 32, max_w)
    if im is None or im.shape[1] < 2:
        return None
    return _norm_rec(im)[0]


def _decode_batch(out, count):
    """out: (T, B, C) -> 每个样本的 (text, score)。"""
    out = np.asarray(out)
    if out.ndim == 2:
        out = out[:, None, :]
    T, B, C = out.shape
    logits = out - out.max(axis=2, keepdims=True)
    probs = np.exp(logits)
    probs = probs / probs.sum(axis=2, keepdims=True)
    best = probs.argmax(axis=2)            # (T,B)
    conf = probs.max(axis=2)
    chars = keys()
    result = []
    for b in range(B):
        text, scores = [], []
        prev = -1
        for t in range(T):
            k = int(best[t, b])
            if k == prev or k == 0:
                prev = k
                continue
            prev = k
            if 0 < k <= len(chars):
                text.append(chars[k - 1])
                scores.append(float(conf[t, b]))
        result.append(("".join(text), (sum(scores) / len(scores) if scores else 0.0)))
    return result


def recognize_batch(crops, max_w=320, upright=False, batch_size=8):
    """批量识别多行文字（同一批走一次推理），返回 [(text, score)]。"""
    from wumin.cv import _load_cv2
    cv2 = _load_cv2()
    results = [("", 0.0)] * len(crops)
    prepared = [_prep_rec(c, max_w) for c in crops]
    order = [i for i, x in enumerate(prepared) if x is not None]
    sess = _session(REC_MODEL) if order else None

    for start in range(0, len(order), batch_size):
        chunk = order[start:start + batch_size]
        width = max(prepared[i].shape[2] for i in chunk)
        batch = np.zeros((len(chunk), 3, 32, width), np.float32)
        for j, i in enumerate(chunk):
            x = prepared[i]
            batch[j, :, :, :x.shape[2]] = x
        out = sess.run({sess.input_names[0]: batch})
        out = list(out.values())[0]
        for i, (text, score) in zip(chunk, _decode_batch(out, len(chunk))):
            results[i] = (text, score)

    # 低分的逐条尝试 180° / 镜像
    for i, (text, score) in enumerate(results):
        if upright or score >= 0.92 or prepared[i] is None:
            continue
        crop = crops[i]
        cand = [(text, score)]
        for variant in (cv2.rotate(crop, cv2.ROTATE_180), cv2.flip(crop, 1)):
            t2, s2 = _rec(variant, max_w)
            cand.append((t2, s2))
        results[i] = max(cand, key=lambda x: x[1])
    return results


def recognize(crop, max_w=320, upright=False):
    """识别一张文字行：正立/180° 各跑一次取高分，必要时再试镜像。

    upright=True 表示已知文字是正立的（如屏幕截图），跳过方向尝试。
    """
    from wumin.cv import _load_cv2
    cv2 = _load_cv2()
    text, score = _rec(crop, max_w)
    if upright:
        return text, score
    if score >= 0.92:          # 已足够可信，不再跑 180° 分支
        return text, score
    text2, score2 = _rec(cv2.rotate(crop, cv2.ROTATE_180), max_w)
    best = (text2, score2) if score2 > score else (text, score)
    if best[1] < 0.5:
        t3, s3 = _rec(cv2.flip(crop, 1), max_w)
        if s3 > best[1]:
            best = (t3, s3)
    return best


def ocr_image(path, det_thresh=0.3, max_side=960, min_score=0.0, upright=False):
    return ocr_array(_imread(path), det_thresh=det_thresh, max_side=max_side,
                     min_score=min_score, upright=upright)


def ocr_array(img, det_thresh=0.3, max_side=960, min_score=0.0, upright=False):
    boxes = detect(img, det_thresh, max_side)
    crops, keep_boxes = [], []
    for box in boxes:
        crop = _crop_box(img, box)
        if crop is None:
            continue
        h, w = crop.shape[:2]
        if h < 8 or w < 8:
            continue
        crops.append(crop)
        keep_boxes.append(box)
    try:
        recognitions = recognize_batch(crops, upright=upright)
    except Exception:
        recognitions = [("", 0.0)] * len(crops)

    items = []
    for box, (text, score) in zip(keep_boxes, recognitions):
        if not text:
            continue
        if score < min_score:
            continue
        items.append({
            "text": text,
            "score": round(score, 3),
            "cx": int(np.mean(box[:, 0])), "cy": int(np.mean(box[:, 1])),
            "box": [[int(x), int(y)] for x, y in box],
        })
    return {"width": img.shape[1], "height": img.shape[0], "count": len(items), "items": items}


def text_of(result, sep="\n"):
    return sep.join(i["text"] for i in result.get("items", []))


# ── AutoJS 风格接口 ──────────────────────────────────────

def recognizeText(image=None, max_side=1600):
    """识别整页文字，返回按行拼接的字符串。"""
    if image is None:
        try:
            import wumin.util.images as images
            image = images.captureScreen()
        except Exception as e:
            raise RuntimeError("需要传入图片路径（截图失败：%s）" % e)
    result = ocr_image(image, max_side=max_side)
    return text_of(result)


def recognizeTextItems(image=None, min_score=0.3, max_side=1600):
    """识别并返回 [{text, score, box}]。"""
    if image is None:
        import wumin.util.images as images
        image = images.captureScreen()
    result = ocr_image(image, min_score=min_score, max_side=max_side)
    items = []
    for line in result.get("items", []):
        items.append({
            "text": line.get("text", ""),
            "score": line.get("score", 0),
            "cx": line.get("cx", 0),
            "cy": line.get("cy", 0),
            "box": line.get("box"),
        })
    return items


# ── 区域识别 / 按文字找坐标 ─────────────────────────────

def _shot(image):
    if image is not None:
        return image
    import wumin.util.images as images
    return images.captureScreen()


def recognizeTextItemsRegion(x, y, w, h, image=None, min_score=0.0, max_side=1200,
                             upright=True):
    """只识别屏幕指定区域，返回条目（坐标已换算回全屏）。"""
    img = _imread(_shot(image))
    h_img, w_img = img.shape[:2]
    x = max(0, int(x)); y = max(0, int(y))
    w = max(1, min(int(w), w_img - x)); h = max(1, min(int(h), h_img - y))
    crop = img[y:y + h, x:x + w]
    result = ocr_array(crop, min_score=min_score, max_side=max_side, upright=upright)
    items = []
    for it in result.get("items", []):
        box = [[px + x, py + y] for px, py in it.get("box", [])]
        items.append({
            "text": it.get("text", ""),
            "score": it.get("score", 0),
            "cx": it.get("cx", 0) + x,
            "cy": it.get("cy", 0) + y,
            "box": box,
        })
    return items


def recognizeTextRegion(x, y, w, h, image=None, min_score=0.0, max_side=1200, sep="\n",
                        upright=True):
    items = recognizeTextItemsRegion(x, y, w, h, image=image,
                                     min_score=min_score, max_side=max_side,
                                     upright=upright)
    return sep.join(i["text"] for i in items)


def _norm_text(s):
    return (s or "").replace(" ", "").replace("\u3000", "").replace("\t", "")


def _fuzzy_ok(want, text, threshold=0.78):
    """OCR 易错字：允许少量编辑距离。"""
    if not want or not text:
        return False
    import difflib
    return difflib.SequenceMatcher(None, want, text).ratio() >= threshold


def _match_norm(s):
    """OCR 匹配用：忽略空白与常见分隔符（下划线/连字符）。"""
    return _norm_text(s).replace("_", "").replace("-", "")


def _group_lines(items, tol=26):
    """把同一行的 OCR 条目合并（用于跨框文字匹配）。"""
    groups = []
    for it in sorted(items, key=lambda i: (i.get("cy", 0), i.get("cx", 0))):
        placed = False
        for g in groups:
            if abs(g["cy"] - it.get("cy", 0)) <= tol:
                g["items"].append(it)
                g["cy"] = (g["cy"] * (len(g["items"]) - 1) + it.get("cy", 0)) // len(g["items"])
                placed = True
                break
        if not placed:
            groups.append({"cy": it.get("cy", 0), "items": [it]})
    out = []
    for g in groups:
        parts = sorted(g["items"], key=lambda i: i.get("cx", 0))
        text = "".join(p.get("text", "") for p in parts)
        cx = sum(p.get("cx", 0) for p in parts) // len(parts)
        out.append({"text": text, "cx": cx, "cy": g["cy"]})
    return out


def findText(target, image=None, region=None, contains=True, min_score=0.3):
    """OCR 找文字并返回 (cx, cy)，找不到返回 None。

    region 传 (x, y, w, h) 时只识别该区域，速度更快。
    """
    if region:
        x, y, w, h = region
        items = recognizeTextItemsRegion(x, y, w, h, image=image, min_score=min_score)
    else:
        shot = _shot(image)
        items = recognizeTextItems(shot, min_score=min_score)
    want = _match_norm(target)
    fuzzy = bool(getattr(findText, "_fuzzy", True))
    for it in items:
        text = _match_norm(it.get("text", ""))
        hit = (want in text) if contains else (text == want)
        if hit:
            return (it["cx"], it["cy"])
    # 同一行被拆成多个框时，合并后再匹配
    for line in _group_lines(items):
        text = _match_norm(line["text"])
        hit = (want in text) if contains else (text == want)
        if hit:
            return (line["cx"], line["cy"])
    for it in items:
        if fuzzy and _fuzzy_ok(want, _match_norm(it.get("text", ""))):
            return (it["cx"], it["cy"])
    for line in _group_lines(items):
        if fuzzy and _fuzzy_ok(want, _match_norm(line["text"])):
            return (line["cx"], line["cy"])
    return None


def findAllText(target, image=None, region=None, contains=True, min_score=0.3):
    if region:
        x, y, w, h = region
        items = recognizeTextItemsRegion(x, y, w, h, image=image, min_score=min_score)
    else:
        items = recognizeTextItems(_shot(image), min_score=min_score)
    out = []
    want = _match_norm(target)
    for it in items:
        text = _match_norm(it.get("text", ""))
        if (want in text) if contains else (text == want):
            out.append({"text": text, "cx": it["cx"], "cy": it["cy"],
                        "score": it.get("score", 0), "box": it.get("box")})
    return out
