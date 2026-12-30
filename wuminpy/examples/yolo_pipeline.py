"""一键 YOLO 流水线：训练 → 导出 ONNX → 推理验证（全部在 App 内）。

用法：
  python3 /sdcard/PYScripts/示例/yolo_pipeline.py [--epochs 30] [--imgsz 128] [--skip-train]

默认数据集：/sdcard/Download/DSH-Go/yolo_dataset/data.yaml
默认测试图：数据集里的第一张验证图
"""
import argparse
import glob
import json
import os
import time
import urllib.request

TOKEN_FILES = (
    "/sdcard/Android/data/com.wumin.wuminpy/files/agent-token",
    "/sdcard/Download/DSH-Go/.agent-token",
)
BASE = "/sdcard/Download/DSH-Go"
DATA = BASE + "/yolo_dataset/data.yaml"
PRETRAINED = BASE + "/yolo/pretrained/yolov8n.pt"
RUN_DIR = BASE + "/yolo_runs/pipeline"
MODEL_DIR = BASE + "/models"


def rpc(tool, **args):
    token = ""
    for path in TOKEN_FILES:
        try:
            token = open(path).read().splitlines()[0].strip()
            if token:
                break
        except OSError:
            continue
    if not token:
        raise RuntimeError("找不到 MCP token: " + " / ".join(TOKEN_FILES))
    url = "http://127.0.0.1:8099/mcp?token=" + token
    body = {"jsonrpc": "2.0", "id": 1, "method": "tools/call",
            "params": {"name": tool, "arguments": args}}
    req = urllib.request.Request(url, data=json.dumps(body).encode(),
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=1800) as resp:
        res = json.loads(resp.read().decode())
    if "error" in res:
        raise RuntimeError(res["error"])
    return json.loads(res["result"]["content"][-1]["text"])


def train(epochs, imgsz):
    from ultralytics import YOLO
    os.environ.setdefault("YOLO_CONFIG_DIR", os.path.expanduser("~/.config/Ultralytics"))
    t = time.time()
    model = YOLO(PRETRAINED)
    model.train(data=DATA, epochs=epochs, imgsz=imgsz, batch=4, workers=0,
                device="cpu", plots=False, project=RUN_DIR, name="train", exist_ok=True)
    print("训练完成：%.0f 秒" % (time.time() - t))
    return os.path.join(RUN_DIR, "train", "weights", "best.pt")


def export(pt_path, imgsz):
    import torch
    from ultralytics import YOLO
    t = time.time()
    out = os.path.join(MODEL_DIR, "pipeline_" + str(imgsz) + ".onnx")
    os.makedirs(MODEL_DIR, exist_ok=True)
    m = YOLO(pt_path).model.eval()
    torch.onnx.export(m, torch.zeros(1, 3, imgsz, imgsz), out, opset_version=17,
                      dynamo=True, input_names=["images"], output_names=["output"])
    print("导出 ONNX：%.0f 秒 → %s" % (time.time() - t, out))
    names = {}
    section = None
    for line in open(DATA, encoding="utf-8"):
        if line.startswith("names:"):
            section = "names"
            continue
        if section == "names" and ":" in line:
            k, v = line.split(":", 1)
            k = k.strip()
            if k.isdigit():
                names[k] = v.strip().strip("'\"")
    sidecar = out.rsplit(".onnx", 1)[0] + ".json"
    with open(sidecar, "w", encoding="utf-8") as f:
        json.dump({"labels": [names[k] for k in sorted(names, key=int)],
                   "size": imgsz, "conf": 0.3, "iou": 0.45}, f, ensure_ascii=False)
    print("标签文件：", sidecar)
    return out


def detect(onnx_path, image, imgsz):
    import wumin.ml
    t = time.time()
    r = wumin.ml.detect_file(image, onnx_path, conf=0.25)
    print("推理：%.0f ms，检出 %d 个" % ((time.time() - t) * 1000, r.get("count", 0)))
    for b in (r.get("boxes") or [])[:5]:
        print("  %-10s %.2f" % (b["label"], b["score"]))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--epochs", type=int, default=30)
    ap.add_argument("--imgsz", type=int, default=128)
    ap.add_argument("--skip-train", action="store_true")
    ap.add_argument("--model", default="")
    ap.add_argument("--image", default="")
    a = ap.parse_args()

    if a.skip_train:
        pt = a.model or os.path.join(RUN_DIR, "train", "weights", "best.pt")
    else:
        pt = train(a.epochs, a.imgsz)
    onnx_path = export(pt, a.imgsz)

    image = a.image
    if not image:
        cands = sorted(glob.glob(BASE + "/yolo_dataset/images/val/*"))
        image = cands[0] if cands else BASE + "/test/bus.jpg"
    detect(onnx_path, image, a.imgsz)


if __name__ == "__main__":
    main()
