"""wumin.vision —— ONNX 目标检测（YOLO 系）Python 接口。

用法：
    import wumin.vision as v

    # 对当前屏幕做检测
    r = v.detect(model="/sdcard/Download/yolov8n.onnx")
    for box in r["boxes"]:
        print(box["cls"], box["score"], box["cx"], box["cy"])
        v.click(box)          # 点一下目标中心

    # 对指定图片检测
    r = v.detect(image="/sdcard/Download/test.jpg", model="...")
"""
import json
import socket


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


def label_of(cls_id):
    """COCO 类别 id 转名字。"""
    if 0 <= int(cls_id) < len(COCO_LABELS):
        return COCO_LABELS[int(cls_id)]
    return "cls_%s" % cls_id

_SOCKET_NAME = "\0com.wumin.vision.ipc"
_DEFAULT_SHOT = "/sdcard/Download/DSH-Go/_vision_shot.png"


class VisionUnavailable(RuntimeError):
    pass


def _call(payload, timeout=60):
    sock = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
    sock.settimeout(timeout)
    try:
        try:
            sock.connect(_SOCKET_NAME)
        except Exception as exc:
            raise VisionUnavailable(
                "视觉服务未启动（需要 WuminPy 主程序在运行）") from exc
        sock.sendall((json.dumps(payload) + "\n").encode("utf-8"))
        buf = b""
        while not buf.endswith(b"\n"):
            chunk = sock.recv(65536)
            if not chunk:
                break
            buf += chunk
        if not buf:
            raise VisionUnavailable("视觉服务没有返回数据")
        return json.loads(buf.decode("utf-8"))
    finally:
        try:
            sock.close()
        except Exception:
            pass


def detect(image=None, model=None, conf=0.25, iou=0.45, shot_path=_DEFAULT_SHOT):
    """对图片（默认当前屏幕）做检测，返回 {width,height,count,boxes:[{x1,y1,x2,y2,cx,cy,score,cls}]}。"""
    if not model:
        raise ValueError("需要 model 参数：ONNX 模型路径")
    if image is None:
        from wumin.auto import takeScreenshot
        image = takeScreenshot(shot_path)
        if not image:
            raise VisionUnavailable("截图失败，无法检测屏幕")
    result = _call({"action": "detect", "image": image, "model": model,
                    "conf": float(conf), "iou": float(iou)})
    if result.get("status") != "ok":
        raise RuntimeError("检测失败: %s" % result.get("msg"))
    for box in result.get("boxes", []):
        box["label"] = label_of(box.get("cls", -1))
    return result


def detect_screen(model, conf=0.25, iou=0.45):
    """只截屏检测，不传图片路径。"""
    return detect(image=None, model=model, conf=conf, iou=iou)


def click(box, offset_x=0, offset_y=0):
    """点击检测框中心。"""
    from wumin.auto import click as _click
    _click(int(box["cx"]) + offset_x, int(box["cy"]) + offset_y)


def ping():
    return _call({"action": "ping"})


def find(result, label, min_score=0.0):
    """从 detect 结果里挑指定类别的框（默认取分数最高的）。"""
    candidates = [b for b in result.get("boxes", [])
                  if b.get("label") == label and b.get("score", 0) >= min_score]
    if not candidates:
        return None
    return max(candidates, key=lambda b: b.get("score", 0))


def click_label(result, label, min_score=0.0):
    """检测结果里如果有指定类别，就点它的中心；返回是否点击。"""
    box = find(result, label, min_score)
    if not box:
        return False
    click(box)
    return True


def summary(result):
    """一行摘要，便于日志输出。"""
    parts = ["%s:%.2f" % (b.get("label", b.get("cls")), b.get("score", 0))
             for b in result.get("boxes", [])]
    return "%d 个目标 (%s)" % (result.get("count", 0), ", ".join(parts))
