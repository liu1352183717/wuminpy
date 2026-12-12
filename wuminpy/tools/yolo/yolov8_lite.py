"""手机上训练 YOLOv8 风格的轻量检测器（torch CPU）。

结构：Conv-BN-SiLU 主干 + 单尺度检测头（stride 8），anchor-free。
输出： (B, 4+nc, N) ，框为输入图像素坐标，与 YOLOv8 后处理兼容。
"""
import os
import time

import torch
import torch.nn as nn
import torch.nn.functional as F


def autopad(k, p=None):
    return k // 2 if p is None else p


class Conv(nn.Module):
    def __init__(self, c1, c2, k=3, s=1):
        super().__init__()
        self.conv = nn.Conv2d(c1, c2, k, s, autopad(k), bias=False)
        self.bn = nn.BatchNorm2d(c2)
        self.act = nn.SiLU(inplace=True)

    def forward(self, x):
        return self.act(self.bn(self.conv(x)))


class Bottleneck(nn.Module):
    def __init__(self, c):
        super().__init__()
        self.cv1 = Conv(c, c, 3, 1)
        self.cv2 = Conv(c, c, 3, 1)

    def forward(self, x):
        return x + self.cv2(self.cv1(x))


class C2f(nn.Module):
    def __init__(self, c1, c2, n=2, shortcut=True):
        super().__init__()
        self.cv1 = Conv(c1, c2, 1, 1)
        self.blocks = nn.ModuleList(Bottleneck(c2) for _ in range(n))
        self.cv2 = Conv(c2 * (n + 1), c2, 1, 1)

    def forward(self, x):
        x = self.cv1(x)
        outs = [x]
        for b in self.blocks:
            outs.append(b(outs[-1]))
        return self.cv2(torch.cat(outs, 1))


class DetectHead(nn.Module):
    def __init__(self, ch, nc, stride, img_size):
        super().__init__()
        self.nc = nc
        self.stride = stride
        self.no = 4 + nc
        self.cv = nn.Sequential(
            Conv(ch, max(64, ch // 2), 3, 1),
            nn.Conv2d(max(64, ch // 2), self.no, 1),
        )
        self.register_buffer("img_scale", torch.tensor(float(img_size)))

    def forward(self, x):
        y = self.cv(x)                       # B,no,H,W
        b, _, h, w = y.shape
        y = y.view(b, self.no, h * w)        # B,no,N
        boxes = torch.sigmoid(y[:, :4])
        cls = torch.sigmoid(y[:, 4:])
        device, dtype = y.device, y.dtype
        gy = torch.arange(h, device=device, dtype=dtype).repeat_interleave(w)
        gx = torch.arange(w, device=device, dtype=dtype).repeat(h)
        cx = (boxes[:, 0] + gx) * self.stride
        cy = (boxes[:, 1] + gy) * self.stride
        # 宽高按整幅图像归一化（sigmoid 0..1 → 0..img_size），避免被 stride 限制成小框
        bw = boxes[:, 2] * self.img_scale
        bh = boxes[:, 3] * self.img_scale
        out = torch.cat([cx.unsqueeze(1), cy.unsqueeze(1),
                         bw.unsqueeze(1), bh.unsqueeze(1), cls], 1)
        return out


class YoloLite(nn.Module):
    def __init__(self, nc=3, img_size=128):
        super().__init__()
        self.nc = nc
        self.img_size = img_size
        self.stem = Conv(3, 32, 3, 2)     # 64
        self.stage1 = nn.Sequential(Conv(32, 64, 3, 2), C2f(64, 64, 2))    # 32
        self.stage2 = nn.Sequential(Conv(64, 128, 3, 2), C2f(128, 128, 2))  # 16
        self.stage3 = nn.Sequential(Conv(128, 256, 3, 2), C2f(256, 256, 2))  # 8
        self.head = DetectHead(256, nc, stride=img_size // 8, img_size=img_size)

    def forward(self, x):
        x = self.stem(x)
        x = self.stage1(x)
        x = self.stage2(x)
        x = self.stage3(x)
        return self.head(x)


def bbox_iou(a, b):
    # a,b: (...,4) cx,cy,w,h
    ax1, ay1 = a[..., 0] - a[..., 2] / 2, a[..., 1] - a[..., 3] / 2
    ax2, ay2 = a[..., 0] + a[..., 2] / 2, a[..., 1] + a[..., 3] / 2
    bx1, by1 = b[..., 0] - b[..., 2] / 2, b[..., 1] - b[..., 3] / 2
    bx2, by2 = b[..., 0] + b[..., 2] / 2, b[..., 1] + b[..., 3] / 2
    ix = (torch.min(ax2, bx2) - torch.max(ax1, bx1)).clamp(0)
    iy = (torch.min(ay2, by2) - torch.max(ay1, by1)).clamp(0)
    inter = ix * iy
    union = (ax2 - ax1) * (ay2 - ay1) + (bx2 - bx1) * (by2 - by1) - inter + 1e-9
    return inter / union


def compute_loss(pred, targets, stride, img_size, nc):
    """pred: B,no,N；targets: list of (k,5) 像素坐标 [cls,cx,cy,w,h]"""
    b, no, n = pred.shape
    h = w = int(n ** 0.5)
    device = pred.device
    obj = torch.zeros((b, n), device=device)
    box_t = torch.zeros((b, n, 4), device=device)
    cls_t = torch.zeros((b, n, nc), device=device)   # 全部格子参与分类监督
    pos_mask = torch.zeros((b, n), dtype=torch.bool, device=device)
    for bi, gt in enumerate(targets):
        if gt is None or len(gt) == 0:
            continue
        for row in gt:
            cls, cx, cy, bw, bh = row
            gx = int(min(w - 1, max(0, cx // stride)))
            gy = int(min(h - 1, max(0, cy // stride)))
            idx = gy * w + gx
            pos_mask[bi, idx] = True
            obj[bi, idx] = 1.0
            box_t[bi, idx] = torch.tensor([cx, cy, bw, bh], device=device)
            cls_t[bi, idx, int(cls)] = 1.0
    # 本模型没有独立 objectness 通道，用类别最大分数近似
    cls_pred = pred[:, 4:].transpose(1, 2)           # B,N,nc
    box_pred = pred[:, :4].transpose(1, 2)           # B,N,4
    conf = cls_pred.max(dim=2).values                # B,N
    # 不再单独用 objectness 代理：置信度直接由分类概率承担，避免与分类梯度冲突
    loss_obj = torch.zeros((), device=device)
    # focal loss：抑制海量背景格子，聚焦正样本
    p_t = cls_pred.clamp(1e-6, 1 - 1e-6)
    p_t = p_t * cls_t + (1 - p_t) * (1 - cls_t)
    alpha_t = 0.75 * cls_t + 0.25 * (1 - cls_t)
    loss_cls = (-alpha_t * (1 - p_t).pow(2.0) * p_t.log()).mean()
    if pos_mask.any():
        p_box = box_pred[pos_mask]
        t_box = box_t[pos_mask]
        iou = bbox_iou(p_box, t_box)
        loss_box = (1 - iou).mean()
    else:
        loss_box = torch.zeros((), device=device)
    return loss_obj + 2.0 * loss_box + 4.0 * loss_cls


class YoloDataset(torch.utils.data.Dataset):
    def __init__(self, root, split="train", img_size=128):
        from PIL import Image
        self.img_size = img_size
        self.image_dir = os.path.join(root, "images", split)
        self.label_dir = os.path.join(root, "labels", split)
        self.files = sorted(f for f in os.listdir(self.image_dir)
                            if f.lower().endswith((".jpg", ".jpeg", ".png")))
        self._Image = Image

    def __len__(self):
        return len(self.files)

    def __getitem__(self, i):
        name = self.files[i]
        with self._Image.open(os.path.join(self.image_dir, name)) as im:
            im = im.convert("RGB").resize((self.img_size, self.img_size))
            import numpy as np
            arr = np.asarray(im, dtype=np.float32) / 255.0
            img = torch.from_numpy(arr).permute(2, 0, 1)
        label_path = os.path.join(self.label_dir, os.path.splitext(name)[0] + ".txt")
        gts = []
        if os.path.isfile(label_path):
            with open(label_path) as f:
                for line in f:
                    parts = line.split()
                    if len(parts) != 5:
                        continue
                    cls, cx, cy, w, h = map(float, parts)
                    gts.append([cls, cx * self.img_size, cy * self.img_size,
                                w * self.img_size, h * self.img_size])
        gt = torch.tensor(gts, dtype=torch.float32) if gts else torch.zeros((0, 5))
        return img, gt


def collate(batch):
    imgs = torch.stack([b[0] for b in batch])
    gts = [b[1] for b in batch]
    return imgs, gts


def train(data_dir, epochs=40, batch=16, lr=0.001, img_size=128, nc=3, out="model.pt"):
    model = YoloLite(nc=nc, img_size=img_size)
    ds = YoloDataset(data_dir, "train", img_size)
    dl = torch.utils.data.DataLoader(ds, batch_size=batch, shuffle=True,
                                     collate_fn=collate, num_workers=0)
    opt = torch.optim.AdamW(model.parameters(), lr=lr, weight_decay=1e-4)
    sched = torch.optim.lr_scheduler.CosineAnnealingLR(opt, T_max=epochs)
    model.train()
    start = time.time()
    history = []
    for epoch in range(epochs):
        total = 0.0
        for imgs, gts in dl:
            pred = model(imgs)
            loss = compute_loss(pred, gts, stride=img_size // 8, img_size=img_size, nc=nc)
            opt.zero_grad()
            loss.backward()
            torch.nn.utils.clip_grad_norm_(model.parameters(), 10.0)
            opt.step()
            total += float(loss) * len(imgs)
        sched.step()
        avg = total / len(ds)
        history.append(round(avg, 4))
        if epoch % 5 == 0 or epoch == epochs - 1:
            print("epoch %3d  loss %.4f  (%.1fs)" % (epoch + 1, avg, time.time() - start), flush=True)
    torch.save(model.state_dict(), out)
    print("saved:", out, "elapsed %.1fs" % (time.time() - start))
    return model, history


def export_onnx(model, path, img_size=128):
    model.eval()
    dummy = torch.zeros(1, 3, img_size, img_size)
    torch.onnx.export(model, dummy, path, opset_version=17,
                      input_names=["images"], output_names=["output0"],
                      dynamo=False)
    print("onnx exported:", path, os.path.getsize(path), "bytes")


if __name__ == "__main__":
    import sys
    data = sys.argv[1] if len(sys.argv) > 1 else "/root/workspace/yolo/data"
    epochs = int(sys.argv[2]) if len(sys.argv) > 2 else 40
    model, hist = train(data, epochs=epochs, out="/root/workspace/yolo/yolo_lite.pt")
    export_onnx(model, "/root/workspace/yolo/yolo_lite.onnx")
