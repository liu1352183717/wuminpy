"""wumin.ml —— 纯 Python 的 ONNX Runtime + YOLO（ctypes + numpy）。

    import wumin.ml as ml

    r = ml.detect_screen("/sdcard/Download/DSH-Go/models/yolov8n.onnx")
    print(ml.summary(r))              # 2 个目标 (person:0.72, ...)
    ml.click(r["boxes"][0])           # 点第一个目标中心（需 wumin.auto）

    sess = ml.Session("/sdcard/model.onnx")
    out = sess.run({sess.input_names[0]: arr})
"""
from .runtime import VERSION, OrtError, Session  # noqa: F401
from .yolo import (  # noqa: F401
    COCO_LABELS, annotate, detect_file, detect_image, detect_screen, model_info,
    read_image, read_png, summary, preprocess, nms, read_model_io,
)


def click(box, offset_x=0, offset_y=0):
    """点击检测框中心（复用 wumin.auto 的手势能力）。"""
    from wumin.auto import click as _click
    _click(int(box["cx"]) + offset_x, int(box["cy"]) + offset_y)


def click_label(result, label, min_score=0.0):
    """结果里若有指定类别就点它；返回是否点击。"""
    hits = [b for b in result.get("boxes", [])
            if b.get("label") == label and b.get("score", 0) >= min_score]
    if not hits:
        return False
    click(max(hits, key=lambda b: b["score"]))
    return True
