"""wumin_yolo —— 纯 Python 的 YOLO 推理（ctypes + numpy，无 Java）。

用法：
    import wumin_yolo as yolo
    r = yolo.detect_file("/sdcard/DCIM/Camera/a.jpg", model="...onnx")
    for b in r["boxes"]:
        print(b["label"], b["score"], b["cx"], b["cy"])
    r = yolo.detect_screen(model="...")     # 自动截屏
"""
import os
import struct
import zlib

import numpy as np

from . import runtime as ort

COCO_LABELS = [
    "person", "bicycle", "car", "motorcycle", "airplane", "bus", "train", "truck", "boat",
    "traffic light", "fire hydrant", "stop sign", "parking meter", "bench", "bird", "cat",
    "dog", "horse", "sheep", "cow", "elephant", "bear", "zebra", "giraffe", "backpack",
    "umbrella", "handbag", "tie", "suitcase", "frisbee", "skis", "snowboard", "sports ball",
    "kite", "baseball bat", "baseball glove", "skateboard", "surfboard", "tennis racket",
    "bottle", "wine glass", "cup", "fork", "knife", "spoon", "bowl", "banana", "apple",
    "sandwich", "orange", "broccoli", "carrot", "hot dog", "pizza", "donut", "cake", "chair",
    "couch", "potted plant", "bed", "dining table", "toilet", "tv", "laptop", "mouse",
    "remote", "keyboard", "cell phone", "microwave", "oven", "toaster", "sink",
    "refrigerator", "book", "clock", "vase", "scissors", "teddy bear", "hair drier",
    "toothbrush",
]

_sessions = {}
_meta_cache = {}


def _session(model_path):
    s = _sessions.get(model_path)
    if s is None:
        s = ort.Session(model_path)
        _sessions[model_path] = s
    return s


# ---------- 直接解析 ONNX 头（不依赖 OrtApi 的 type-info 接口） ----------

def _varint(buf, i):
    value, shift = 0, 0
    while True:
        b = buf[i]
        i += 1
        value |= (b & 0x7F) << shift
        if not (b & 0x80):
            return value, i
        shift += 7


def _fields(buf):
    """返回 [(field_number, wire_type, value)]，value 为 int 或 bytes。"""
    i, out = 0, []
    while i < len(buf):
        try:
            key, i = _varint(buf, i)
        except IndexError:
            break
        fn, wt = key >> 3, key & 7
        if wt == 0:
            value, i = _varint(buf, i)
        elif wt == 2:
            length, i = _varint(buf, i)
            value = buf[i:i + length]
            i += length
        elif wt == 5:
            value = buf[i:i + 4]
            i += 4
        elif wt == 1:
            value = buf[i:i + 8]
            i += 8
        else:
            break
        out.append((fn, wt, value))
    return out


def _value_info(blob):
    name, shape = "", []
    for fn, wt, value in _fields(blob):
        if fn == 1 and wt == 2:
            name = value.decode("utf-8", "replace")
        elif fn == 2 and wt == 2:          # TypeProto
            for f2, w2, type_proto in _fields(value):
                if f2 == 1 and w2 == 2:    # tensor_type
                    for f3, w3, tensor in _fields(type_proto):
                        if f3 == 2 and w3 == 2:   # shape
                            for f4, w4, dim in _fields(tensor):
                                if f4 == 1 and w4 == 2:
                                    dv = 0
                                    dp = None
                                    for f5, w5, v5 in _fields(dim):
                                        if f5 == 1 and w5 == 0:
                                            dv = v5
                                        elif f5 == 2 and w5 == 2:
                                            dp = v5.decode("utf-8", "replace")
                                    if dp:
                                        shape.append(dp)
                                    else:
                                        shape.append(dv if dv else None)
    return {"name": name, "shape": shape}


def read_model_io(model_path):
    """解析 ONNX 文件的输入/输出名与形状。"""
    with open(model_path, "rb") as f:
        blob = f.read()
    graph = None
    for fn, wt, value in _fields(blob):
        if fn == 7 and wt == 2:
            graph = value
            break
    if graph is None:
        return {"inputs": [], "outputs": []}
    inputs, outputs = [], []
    for fn, wt, value in _fields(graph):
        if fn == 11 and wt == 2:
            inputs.append(_value_info(value))
        elif fn == 12 and wt == 2:
            outputs.append(_value_info(value))
    return {"inputs": inputs, "outputs": outputs}


def _read_sidecar(model_path):
    """读取同名 .json 元信息：{"labels": [...], "size": 128, "conf": 0.25}。"""
    import json
    base = os.path.splitext(model_path)[0]
    for candidate in (base + ".json", base + ".meta.json"):
        if os.path.isfile(candidate):
            try:
                with open(candidate, "r", encoding="utf-8") as f:
                    data = json.load(f)
                if isinstance(data, dict):
                    return data
            except Exception:
                continue
    return {}


def model_info(model_path):
    """返回模型的输入尺寸、类别数、类别名（从输出形状与 sidecar 推断）。"""
    cached = _meta_cache.get(model_path)
    if cached is not None:
        return cached
    io = read_model_io(model_path)
    shape = list(io["inputs"][0]["shape"]) if io["inputs"] else []
    # NCHW: [1,3,H,W]；动态维度记 None
    size = None
    if len(shape) == 4:
        h, w = shape[2], shape[3]
        if isinstance(h, int) and isinstance(w, int) and h == w and h > 0:
            size = h
    nc = None
    out_shape = list(io["outputs"][0]["shape"]) if io["outputs"] else []
    if len(out_shape) == 3:
        n = out_shape[1]
        if isinstance(n, int) and n > 4:
            nc = n - 4
    sidecar = _read_sidecar(model_path)
    labels = sidecar.get("labels")
    if isinstance(labels, list) and labels:
        nc = len(labels)
    info = {
        "path": model_path,
        "input_shape": shape,
        "output_shape": out_shape,
        "size": sidecar.get("size") or size or 640,
        "nc": nc if nc is not None else (len(labels) if labels else 80),
        "labels": labels,
        "conf": sidecar.get("conf"),
        "iou": sidecar.get("iou"),
    }
    _meta_cache[model_path] = info
    return info


def _resolve_labels(model_path, labels, nc):
    if labels:
        return list(labels)
    sidecar = _read_sidecar(model_path)
    names = sidecar.get("labels")
    if isinstance(names, list) and names:
        return list(names)
    if nc == 80:
        return COCO_LABELS
    return ["cls_%d" % i for i in range(nc)]


# ---------- 图片解码（不依赖 PIL：支持 PNG 与非渐进 JPEG 的基础解码） ----------

def read_png(path):
    """读 8bit RGB/RGBA PNG，返回 (H,W,3) uint8。用 numpy 向量化反滤波。"""
    import struct
    import zlib

    with open(path, "rb") as f:
        data = f.read()
    if data[:8] != b"\x89PNG\r\n\x1a\n":
        raise ValueError("不是 PNG")
    pos = 8
    width = height = bit_depth = color_type = None
    idat = bytearray()
    while pos < len(data):
        length = struct.unpack(">I", data[pos:pos + 4])[0]
        ctype = data[pos + 4:pos + 8]
        body = data[pos + 8:pos + 8 + length]
        pos += 12 + length
        if ctype == b"IHDR":
            width, height, bit_depth, color_type = struct.unpack(">IIBB", body[:10])
            if bit_depth != 8 or color_type not in (2, 6):
                raise ValueError("只支持 8bit RGB/RGBA PNG")
        elif ctype == b"IDAT":
            idat += body
        elif ctype == b"IEND":
            break

    channels = 4 if color_type == 6 else 3
    stride = width * channels
    raw = zlib.decompress(bytes(idat))
    rows = np.frombuffer(raw, dtype=np.uint8).reshape(height, stride + 1)
    filters = rows[:, 0]
    payload = rows[:, 1:]
    out = np.empty((height, stride), dtype=np.uint8)

    prev = np.zeros(stride, dtype=np.uint8)
    for y in range(height):
        f = filters[y]
        line = payload[y]
        if f == 0:
            cur = line
        elif f == 1:  # Sub：每个通道独立累加
            cur = line.reshape(width, channels).cumsum(axis=0, dtype=np.uint32).astype(np.uint8).reshape(stride)
        elif f == 2:  # Up
            cur = (line.astype(np.uint16) + prev.astype(np.uint16)).astype(np.uint8)
        elif f == 3:  # Average
            cur = line.copy()
            for x in range(channels, stride):
                left = int(cur[x - channels])
                cur[x] = (int(cur[x]) + ((left + int(prev[x])) >> 1)) & 0xFF
        elif f == 4:  # Paeth
            cur = line.copy()
            for x in range(channels, stride):
                a = int(cur[x - channels]); b = int(prev[x]); c = int(prev[x - channels])
                p = a + b - c
                pa, pb, pc = abs(p - a), abs(p - b), abs(p - c)
                pr = a if (pa <= pb and pa <= pc) else (b if pb <= pc else c)
                cur[x] = (int(cur[x]) + pr) & 0xFF
        else:
            raise ValueError("未知 PNG 滤波 %d" % f)
        out[y] = cur
        prev = cur

    img = out.reshape(height, width, channels)
    return img[:, :, :3]


def _pil_image(path, target_size):
    from PIL import Image
    with Image.open(path) as im:
        if target_size and getattr(im, "format", "") == "JPEG":
            try:
                im.draft("RGB", (int(target_size), int(target_size)))
            except Exception:
                pass
        return np.asarray(im.convert("RGB"))


def _cv2_image(path, target_size):
    from wumin.cv import _load_cv2
    cv2 = _load_cv2()
    flag = cv2.IMREAD_COLOR
    if target_size:
        try:
            from PIL import Image as _Img
            with _Img.open(path) as _im:
                _w, _h = _im.size
        except Exception:
            _w = _h = 0
        longest = max(_w, _h)
        target = int(target_size)
        factor = min(4, max(1, longest // target if target else 1))
        factor = 4 if factor >= 4 else (2 if factor >= 2 else 1)
        flag = {1: cv2.IMREAD_COLOR,
                2: cv2.IMREAD_REDUCED_COLOR_2,
                4: cv2.IMREAD_REDUCED_COLOR_4}[factor]
    img = cv2.imread(path, flag)
    if img is None:
        return None
    return cv2.cvtColor(img, cv2.COLOR_BGR2RGB)


def read_image(path, target_size=None):
    """读图片为 (H,W,3) uint8（RGB）。

    解码策略：普通尺寸用 OpenCV（快）；超大图（>=4 倍目标）用 Pillow draft
    （JPEG 按 1/4、1/8 解码，省去全尺寸解码）。两者都会退回对方。
    """
    # 先取原图尺寸决定策略（只读文件头，开销很小）
    longest = 0
    try:
        from PIL import Image as _Header
        with _Header.open(path) as _h:
            longest = max(_h.size)
    except Exception:
        longest = 0

    big = bool(target_size) and longest >= int(target_size) * 4
    order = (_pil_image, _cv2_image) if big else (_cv2_image, _pil_image)
    for fn in order:
        try:
            img = fn(path, target_size)
        except Exception:
            img = None
        if img is not None:
            return img
    raise ValueError("解不开图片: %s（需要 Pillow 或 OpenCV）" % path)


def letterbox(img, size=640, color=114):
    h, w = img.shape[:2]
    scale = min(size / w, size / h)
    nw, nh = int(round(w * scale)), int(round(h * scale))
    # 最近邻缩放（够用且快）
    ys = (np.arange(nh) / scale).astype(np.int32).clip(0, h - 1)
    xs = (np.arange(nw) / scale).astype(np.int32).clip(0, w - 1)
    resized = img[ys][:, xs]
    canvas = np.full((size, size, 3), color, dtype=np.uint8)
    pad_x, pad_y = (size - nw) // 2, (size - nh) // 2
    canvas[pad_y:pad_y + nh, pad_x:pad_x + nw] = resized
    return canvas, scale, pad_x, pad_y


def preprocess(img, size=640):
    canvas, scale, pad_x, pad_y = letterbox(img, size)
    x = canvas.astype(np.float32).transpose(2, 0, 1) / 255.0
    return np.ascontiguousarray(x[None]), scale, pad_x, pad_y


def nms(boxes, scores, classes, iou_thres=0.45, class_aware=True):
    """按置信度排序做 NMS。class_aware=True 时只压同类框。"""
    keep = []
    order = scores.argsort()[::-1]
    boxes = boxes[order]
    scores = scores[order]
    classes = classes[order]
    while order.size > 0:
        i = 0
        keep.append(order[i])
        if order.size == 1:
            break
        xx1 = np.maximum(boxes[i, 0], boxes[1:, 0])
        yy1 = np.maximum(boxes[i, 1], boxes[1:, 1])
        xx2 = np.minimum(boxes[i, 2], boxes[1:, 2])
        yy2 = np.minimum(boxes[i, 3], boxes[1:, 3])
        inter = np.maximum(0, xx2 - xx1) * np.maximum(0, yy2 - yy1)
        area_i = (boxes[i, 2] - boxes[i, 0]) * (boxes[i, 3] - boxes[i, 1])
        area = (boxes[1:, 2] - boxes[1:, 0]) * (boxes[1:, 3] - boxes[1:, 1])
        union = area_i + area + 1e-9
        iou = inter / union
        if class_aware:
            iou = iou * (classes[1:] == classes[i]).astype(iou.dtype)
        same = classes[1:] == classes[i]
        remain = np.where((iou <= iou_thres) | (~same))[0] + 1
        order = order[remain]
        boxes = boxes[remain]
        scores = scores[remain]
        classes = classes[remain]
    return keep


def detect_image(img, model, conf=0.25, iou=0.45, size=None, labels=None,
                 annotate_path=None, class_aware=True):
    """对 (H,W,3) uint8 图像做检测。

    size=None 时自动读模型输入尺寸；labels=None 时用 sidecar/COCO/cls_i。
    annotate_path 非空时保存标注图。
    """
    info = model_info(model)
    if size is None:
        size = info["size"]
    if conf is None:
        conf = info.get("conf") or 0.25
    if iou is None:
        iou = info.get("iou") or 0.45
    h, w = img.shape[:2]
    x, scale, pad_x, pad_y = preprocess(img, size)
    sess = _session(model)
    out = sess.run({sess.input_names[0]: x})
    pred = list(out.values())[0][0]           # (84, 8400)
    if pred.shape[0] > pred.shape[1]:         # 兼容 (8400,84)
        pred = pred.T
    boxes_raw = pred[:4].T                    # cx,cy,w,h
    scores_all = pred[4:].T                   # 类别分数
    cls = scores_all.argmax(axis=1)
    scores = scores_all[np.arange(len(cls)), cls]
    mask = scores >= conf
    if not mask.any():
        return {"width": w, "height": h, "count": 0, "boxes": []}

    b = boxes_raw[mask]
    s = scores[mask]
    c = cls[mask]
    cx, cy, bw, bh = b[:, 0], b[:, 1], b[:, 2], b[:, 3]
    x1 = (cx - bw / 2 - pad_x) / scale
    y1 = (cy - bh / 2 - pad_y) / scale
    x2 = (cx + bw / 2 - pad_x) / scale
    y2 = (cy + bh / 2 - pad_y) / scale
    boxes = np.stack([x1, y1, x2, y2], axis=1)
    boxes[:, [0, 2]] = boxes[:, [0, 2]].clip(0, w)
    boxes[:, [1, 3]] = boxes[:, [1, 3]].clip(0, h)

    keep = nms(boxes, s, c, iou, class_aware)
    names = _resolve_labels(model, labels, int(pred.shape[0] - 4))
    result = []
    for i in keep:
        label = names[int(c[i])] if int(c[i]) < len(names) else "cls_%d" % c[i]
        result.append({
            "x1": int(boxes[i, 0]), "y1": int(boxes[i, 1]),
            "x2": int(boxes[i, 2]), "y2": int(boxes[i, 3]),
            "cx": int((boxes[i, 0] + boxes[i, 2]) / 2),
            "cy": int((boxes[i, 1] + boxes[i, 3]) / 2),
            "score": round(float(s[i]), 3),
            "cls": int(c[i]),
            "label": label,
        })
    out = {"width": w, "height": h, "count": len(result), "boxes": result,
           "model": info, "size": size}
    if annotate_path:
        out["annotated"] = annotate(img, out, annotate_path, names)
    return out


def detect_file(path, model, conf=0.25, iou=0.45, size=None, labels=None,
                annotate_path=None, class_aware=True):
    info = model_info(model)
    target = size or info.get("size")
    original = None
    try:
        from PIL import Image as _Image
        with _Image.open(path) as _im:
            original = (_im.width, _im.height)
    except Exception:
        original = None
    img = read_image(path, target)
    result = detect_image(img, model, conf, iou, size, labels,
                          annotate_path, class_aware)
    # draft 解码可能缩小了图片，把坐标换算回原图尺寸
    if original and (img.shape[1], img.shape[0]) != original:
        sx = original[0] / float(img.shape[1])
        sy = original[1] / float(img.shape[0])
        for b in result.get("boxes", []):
            for k in ("x1", "x2", "cx"):
                b[k] = int(round(b[k] * sx))
            for k in ("y1", "y2", "cy"):
                b[k] = int(round(b[k] * sy))
        result["width"], result["height"] = original
        result["decode_size"] = [img.shape[1], img.shape[0]]
    return result


def detect_screen(model, conf=0.25, iou=0.45, shot_path="/sdcard/Download/DSH-Go/_yolo_shot.png",
                  size=None, labels=None, annotate_path=None):
    from wumin.auto import takeScreenshot
    path = takeScreenshot(shot_path)
    if not path:
        raise RuntimeError("截图失败")
    return detect_file(path, model, conf, iou, size, labels, annotate_path)


def annotate(img, result, path, labels=None):
    """把检测框画到图片上并保存，返回文件路径。"""
    try:
        from PIL import Image, ImageDraw
    except ImportError:
        return None
    im = Image.fromarray(img)
    draw = ImageDraw.Draw(im)
    for b in result.get("boxes", []):
        color = (255, 59, 48)
        draw.rectangle([b["x1"], b["y1"], b["x2"], b["y2"]], outline=color, width=3)
        caption = "%s %.2f" % (b["label"], b["score"])
        draw.text((b["x1"] + 2, max(0, b["y1"] - 12)), caption, fill=color)
    im.save(path)
    return path


def summary(result):
    return "%d 个目标 (%s)" % (
        result["count"],
        ", ".join("%s:%.2f" % (b["label"], b["score"]) for b in result["boxes"]),
    )
