"""wumin_training —— 手机端小模型训练（纯 numpy + Pillow，不依赖 torch）。

数据集目录结构：
    data_dir/<类别名>/*.jpg|png

支持：
- 训练小型 MLP 图像分类器（默认 32x32 输入、128 隐藏单元）
- 预测单张图片
- 评估数据集准确率
- 数据集拆分（train/val）

模型保存为 .npz（numpy 格式），推理用同一份 numpy 前向实现。
"""
import json
import os
import sys
import time

import numpy as np

try:
    from PIL import Image
except ImportError:
    Image = None


def _load_dataset(data_dir, size=32):
    if Image is None:
        raise RuntimeError("需要 Pillow：pip install pillow")
    classes = sorted([d for d in os.listdir(data_dir)
                      if os.path.isdir(os.path.join(data_dir, d))])
    if not classes:
        raise RuntimeError("数据集为空：%s" % data_dir)
    xs, ys = [], []
    for idx, name in enumerate(classes):
        folder = os.path.join(data_dir, name)
        for fname in sorted(os.listdir(folder)):
            if not fname.lower().endswith((".jpg", ".jpeg", ".png", ".bmp", ".webp")):
                continue
            try:
                with Image.open(os.path.join(folder, fname)) as im:
                    im = im.convert("RGB").resize((size, size))
                    xs.append(np.asarray(im, dtype=np.float32).reshape(-1) / 255.0)
                    ys.append(idx)
            except Exception:
                continue
    if not xs:
        raise RuntimeError("没有可用的图片")
    return np.stack(xs), np.array(ys, dtype=np.int64), classes


def _init_params(n_in, n_hidden, n_out, rng):
    return {
        "W1": (rng.standard_normal((n_in, n_hidden)) * np.sqrt(2.0 / n_in)).astype(np.float32),
        "b1": np.zeros(n_hidden, dtype=np.float32),
        "W2": (rng.standard_normal((n_hidden, n_out)) * np.sqrt(2.0 / n_hidden)).astype(np.float32),
        "b2": np.zeros(n_out, dtype=np.float32),
    }


def _forward(p, x):
    h = np.maximum(x @ p["W1"] + p["b1"], 0.0)
    logits = h @ p["W2"] + p["b2"]
    logits = logits - logits.max(axis=1, keepdims=True)
    exp = np.exp(logits)
    probs = exp / exp.sum(axis=1, keepdims=True)
    return h, probs


def _accuracy(p, x, y):
    if len(y) == 0:
        return 0.0
    _, probs = _forward(p, x)
    return float((probs.argmax(axis=1) == y).mean())


def train(args):
    data_dir = args.get("data_dir")
    epochs = int(args.get("epochs", 30))
    lr = float(args.get("lr", 0.1))
    hidden = int(args.get("hidden", 128))
    size = int(args.get("size", 32))
    batch = int(args.get("batch", 16))
    val_ratio = float(args.get("val_ratio", 0.2))
    out = args.get("out") or os.path.expanduser("~/tools/models/model.npz")

    x, y, classes = _load_dataset(data_dir, size)
    n = len(y)
    rng = np.random.default_rng(1234)
    order = rng.permutation(n)
    x, y = x[order], y[order]
    n_val = max(1, int(n * val_ratio)) if n > 5 else 0
    xv, yv = x[:n_val], y[:n_val]
    xt, yt = x[n_val:], y[n_val:]

    # 标准化输入（对像素特征很关键）
    mean = x.mean(axis=0)
    std = x.std(axis=0) + 1e-6
    xt = (xt - mean) / std
    if n_val:
        xv = (xv - mean) / std

    p = _init_params(x.shape[1], hidden, len(classes), rng)
    velocity = {k: np.zeros_like(v) for k, v in p.items()}
    start = time.time()
    history = []
    bs = max(1, min(batch, len(yt)))
    for epoch in range(epochs):
        perm = rng.permutation(len(yt))
        total_loss = 0.0
        for i in range(0, len(perm), bs):
            idx = perm[i:i + bs]
            xb, yb = xt[idx], yt[idx]
            h, probs = _forward(p, xb)
            loss = -np.log(np.maximum(probs[np.arange(len(yb)), yb], 1e-9)).mean()
            total_loss += loss * len(idx)
            grad = probs.copy()
            grad[np.arange(len(yb)), yb] -= 1.0
            grad /= len(yb)
            gW2 = h.T @ grad
            gb2 = grad.sum(axis=0)
            gh = (grad @ p["W2"].T) * (h > 0)
            gW1 = xb.T @ gh
            gb1 = gh.sum(axis=0)
            # 梯度裁剪，避免数值爆炸产生 NaN
            total_norm = float(np.sqrt((gW1 ** 2).sum() + (gW2 ** 2).sum()
                                       + (gb1 ** 2).sum() + (gb2 ** 2).sum()))
            clip = 5.0 / (total_norm + 1e-6) if total_norm > 5.0 else 1.0
            lr_e = lr / (1.0 + 0.01 * epoch)
            for key, g in (("W1", gW1 * clip), ("b1", gb1 * clip),
                           ("W2", gW2 * clip), ("b2", gb2 * clip)):
                velocity[key] = 0.9 * velocity[key] - lr_e * g
                p[key] += velocity[key]
        if not np.isfinite(list(p.values())[0]).all():
            history.append({"epoch": epoch + 1, "loss": None, "acc": None, "note": "diverged"})
            break
        acc = _accuracy(p, xt, yt)
        history.append({"epoch": epoch + 1, "loss": round(total_loss / max(1, len(yt)), 4),
                        "acc": round(acc, 4)})

    os.makedirs(os.path.dirname(out), exist_ok=True)
    np.savez(out, classes=np.array(classes), mean=mean, std=std,
             **{k: v for k, v in p.items() if k not in ("b1", "b2")},
             b1=p["b1"], b2=p["b2"])
    elapsed = time.time() - start
    return {
        "ok": True,
        "model": out,
        "classes": classes,
        "images": n,
        "train": len(yt),
        "val": len(xv),
        "train_acc": round(_accuracy(p, xt, yt), 4),
        "val_acc": round(_accuracy(p, xv, yv), 4) if n_val else None,
        "seconds": round(elapsed, 2),
        "history_tail": history[-5:],
    }


def _load_model(path):
    data = np.load(path, allow_pickle=False)
    p = {k: data[k] for k in ("W1", "b1", "W2", "b2")}
    classes = [str(c) for c in data["classes"]]
    if "mean" in data and "std" in data:
        p["mean"] = data["mean"]
        p["std"] = data["std"]
    return p, classes


def predict(args):
    model = args.get("model")
    image = args.get("image")
    size = int(args.get("size", 32))
    p, classes = _load_model(model)
    with Image.open(image) as im:
        vec = np.asarray(im.convert("RGB").resize((size, size)),
                         dtype=np.float32).reshape(1, -1) / 255.0
    if "mean" in p:
        vec = (vec - p["mean"]) / p["std"]
    _, probs = _forward(p, vec)
    prob = probs[0]
    top = int(prob.argmax())
    return {
        "ok": True,
        "label": classes[top],
        "score": round(float(prob[top]), 4),
        "probs": {classes[i]: round(float(prob[i]), 4) for i in range(len(classes))},
    }


def evaluate(args):
    model = args.get("model")
    data_dir = args.get("data_dir")
    size = int(args.get("size", 32))
    p, classes = _load_model(model)
    x, y, found = _load_dataset(data_dir, size)
    if classes != found:
        return {"ok": False, "error": "类别不一致: 模型=%s 数据=%s" % (classes, found)}
    if "mean" in p:
        x = (x - p["mean"]) / p["std"]
    _, probs = _forward(p, x)
    pred = probs.argmax(axis=1)
    per_class = {}
    for i, name in enumerate(classes):
        mask = y == i
        if mask.any():
            per_class[name] = round(float((pred[mask] == i).mean()), 4)
    return {
        "ok": True,
        "images": len(y),
        "accuracy": round(float((pred == y).mean()), 4),
        "per_class": per_class,
    }
