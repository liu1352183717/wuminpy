"""用 yolov8n.pt 预训练权重做增量训练（手机 CPU）。

流程：加载官方权重 → 换成自己的类别头 → 冻结主干 → 在自定义数据集上微调 → 导出 ONNX。
不依赖 ultralytics / opencv。
"""
import os
import pickle
import time

import numpy as np
import torch
import torch.nn.functional as F
from PIL import Image

from yolov8n_arch import YOLOv8n


# ---------- 读取 ultralytics .pt（无需安装 ultralytics） ----------
def load_pretrained(path, nc=80):
    _stub = {}

    def make(module, name):
        key = (module, name)
        if key not in _stub:
            _stub[key] = type(name, (torch.nn.Module,), {"__module__": module})
        return _stub[key]

    class Unpickler(pickle.Unpickler):
        def find_class(self, module, name):
            try:
                return super().find_class(module, name)
            except Exception:
                return make(module, name)

    class PickleModule:
        @staticmethod
        def load(f, **kw):
            return Unpickler(f, **kw).load()

    PickleModule.Unpickler = Unpickler

    ckpt = torch.load(path, map_location="cpu", pickle_module=PickleModule, weights_only=False)
    model = YOLOv8n(nc=nc)
    state = {}
    for k, v in ckpt["model"].state_dict().items():
        state["detect." + k[len("model.22."):] if k.startswith("model.22.") else k] = v
    model.load_state_dict(state)
    return model


def build_finetune_model(pretrained_path, nc, freeze_backbone_layers=10):
    model = load_pretrained(pretrained_path, nc=80)
    # 换类别头（保留 cv2 框回归，重置 cv3 分类）
    from yolov8n_arch import Conv
    c3 = max(model.detect.cv2[0][0].conv.in_channels // 4, nc, 16)
    model.detect.cv3 = torch.nn.ModuleList(
        torch.nn.Sequential(Conv(x, c3, 3), Conv(c3, c3, 3), torch.nn.Conv2d(c3, nc, 1))
        for x in (64, 128, 256))
    model.detect.nc = nc
    for i, layer in enumerate(model.model):
        if i < freeze_backbone_layers:
            for p in layer.parameters():
                p.requires_grad = False
    return model


# ---------- 数据 ----------
class DetDataset(torch.utils.data.Dataset):
    def __init__(self, root, split="train", size=128):
        self.size = size
        self.img_dir = os.path.join(root, "images", split)
        self.lbl_dir = os.path.join(root, "labels", split)
        self.files = sorted(f for f in os.listdir(self.img_dir)
                            if f.lower().endswith((".jpg", ".png")))

    def __len__(self):
        return len(self.files)

    def __getitem__(self, i):
        name = self.files[i]
        with Image.open(os.path.join(self.img_dir, name)) as im:
            arr = np.asarray(im.convert("RGB").resize((self.size, self.size)), dtype=np.float32) / 255.0
        img = torch.from_numpy(arr).permute(2, 0, 1)
        gts = []
        with open(os.path.join(self.lbl_dir, os.path.splitext(name)[0] + ".txt")) as f:
            for line in f:
                p = line.split()
                if len(p) == 5:
                    c, cx, cy, w, h = map(float, p)
                    gts.append([c, cx * self.size, cy * self.size,
                                w * self.size, h * self.size])
        gt = torch.tensor(gts) if gts else torch.zeros((0, 5))
        return img, gt


def collate(batch):
    return torch.stack([b[0] for b in batch]), [b[1] for b in batch]


def target_assign(boxes, cls, gts, strides, nc, size):
    """按中心点+尺寸级别分配正样本。boxes: B,4,N (xyxy 像素)。"""
    b, _, n = boxes.shape
    device = boxes.device
    pos = torch.zeros((b, n), dtype=torch.bool, device=device)
    reg_t = torch.zeros((b, n, 4), device=device)
    cls_t = torch.zeros((b, n, nc), device=device)
    for bi in range(b):
        gt = gts[bi]
        if gt is None or len(gt) == 0:
            continue
        for row in gt:
            c, cx, cy, w, h = [float(x) for x in row]
            area = w * h
            level = 0 if area <= (size * 0.15) ** 2 else (1 if area <= (size * 0.4) ** 2 else 2)
            want = torch.tensor([8.0, 16.0, 32.0])[level].to(device)
            idxs = torch.where((strides[bi] == want))[0]
            if len(idxs) == 0:
                continue
            # 选中心最接近的锚点
            bx = boxes[bi, :, idxs]
            centers = torch.stack([(bx[0] + bx[2]) / 2, (bx[1] + bx[3]) / 2], 1)
            d = ((centers - torch.tensor([cx, cy], device=device)) ** 2).sum(1)
            j = idxs[int(d.argmin())]
            pos[bi, j] = True
            reg_t[bi, j] = torch.tensor([cx, cy, w, h], device=device)
            cls_t[bi, j, int(c)] = 1.0
    return pos, reg_t, cls_t


def ciou(pred, target):
    def xywh(t):
        cx, cy = (t[:, 0] + t[:, 2]) / 2, (t[:, 1] + t[:, 3]) / 2
        w, h = (t[:, 2] - t[:, 0]).clamp(min=1e-6), (t[:, 3] - t[:, 1]).clamp(min=1e-6)
        return cx, cy, w, h
    px, py, pw, ph = xywh(pred)
    tx, ty, tw, th = xywh(target)
    inter = ((torch.min(pred[:, 2], target[:, 2]) - torch.max(pred[:, 0], target[:, 0])).clamp(0)
             * (torch.min(pred[:, 3], target[:, 3]) - torch.max(pred[:, 1], target[:, 1])).clamp(0))
    union = pw * ph + tw * th - inter + 1e-7
    iou = inter / union
    c2 = (px - tx) ** 2 + (py - ty) ** 2 + 1e-7
    rho2 = ((pw - tw) ** 2 + (ph - th) ** 2) / 4
    v = (4 / np.pi ** 2) * (torch.atan(tw / th) - torch.atan(pw / ph)) ** 2
    with torch.no_grad():
        alpha = v / (1 - iou + v + 1e-7)
    return iou - (rho2 / c2 + alpha * v)


def train(data_dir, pretrained, epochs=40, batch=8, lr=1e-3, size=128, nc=3, out="finetuned.pt"):
    model = build_finetune_model(pretrained, nc)
    ds = DetDataset(data_dir, "train", size)
    dl = torch.utils.data.DataLoader(ds, batch_size=batch, shuffle=True,
                                     collate_fn=collate, num_workers=0, drop_last=True)
    params = [p for p in model.parameters() if p.requires_grad]
    opt = torch.optim.AdamW(params, lr=lr, weight_decay=1e-4)
    start = time.time()
    model.train()
    for epoch in range(epochs):
        total = 0.0
        for imgs, gts in dl:
            outs = model(imgs)
            boxes, cls, strides, _ = model.detect.decode(outs)
            cls = cls.transpose(1, 2)      # B,N,nc
            pos, reg_t, cls_t = target_assign(boxes, cls, gts, strides, nc, size)
            p_t = cls.clamp(1e-6, 1 - 1e-6)
            pt = p_t * cls_t + (1 - p_t) * (1 - cls_t)
            alpha_t = 0.75 * cls_t + 0.25 * (1 - cls_t)
            loss_cls = (-alpha_t * (1 - pt).pow(2) * pt.log()).mean()
            if pos.any():
                pb = boxes.transpose(1, 2)[pos]
                tb = reg_t[pos]
                loss_box = (1 - ciou(pb, tb)).mean()
            else:
                loss_box = torch.zeros((), device=boxes.device)
            loss = 4.0 * loss_cls + 20.0 * loss_box
            opt.zero_grad()
            loss.backward()
            torch.nn.utils.clip_grad_norm_(params, 10.0)
            opt.step()
            total += float(loss) * len(imgs)
        if epoch % 5 == 0 or epoch == epochs - 1:
            print("epoch %3d  loss %.4f  (%.1fs)" % (epoch + 1, total / len(ds),
                                                    time.time() - start), flush=True)
    torch.save(model.state_dict(), out)
    print("saved:", out, "elapsed %.1fs" % (time.time() - start))
    return model


class ExportWrapper(torch.nn.Module):
    """导出为 App 需要的 (1, 4+nc, N)，框为 cx,cy,w,h 像素坐标。"""

    def __init__(self, model, size):
        super().__init__()
        self.model = model
        self.size = size

    def forward(self, x):
        outs = self.model(x)
        boxes, cls, strides, _ = self.model.detect.decode(outs)
        cx = (boxes[:, 0] + boxes[:, 2]) / 2
        cy = (boxes[:, 1] + boxes[:, 3]) / 2
        w = boxes[:, 2] - boxes[:, 0]
        h = boxes[:, 3] - boxes[:, 1]
        return torch.cat([cx.unsqueeze(1), cy.unsqueeze(1), w.unsqueeze(1), h.unsqueeze(1), cls], 1)


def export_onnx(model, path, size=128):
    model.eval()
    wrapper = ExportWrapper(model, size).eval()
    dummy = torch.zeros(1, 3, size, size)
    torch.onnx.export(wrapper, dummy, path, opset_version=17,
                      input_names=["images"], output_names=["output0"], dynamo=False)
    print("onnx:", path, os.path.getsize(path), "bytes")


if __name__ == "__main__":
    import sys
    data = sys.argv[1] if len(sys.argv) > 1 else "/root/workspace/yolo/data"
    epochs = int(sys.argv[2]) if len(sys.argv) > 2 else 40
    model = train(data, "/root/workspace/yolo/pretrained/yolov8n.pt", epochs=epochs)
    export_onnx(model, "/root/workspace/yolo/finetuned.onnx")
