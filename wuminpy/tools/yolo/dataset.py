"""生成 YOLO 格式的合成数据集（圆/方/三角）。"""
import os, random
import numpy as np
from PIL import Image, ImageDraw

CLASSES = ["circle", "square", "triangle"]


def make_image(size, rng):
    img = Image.new("RGB", (size, size), (245, 245, 245))
    d = ImageDraw.Draw(img)
    boxes = []
    for _ in range(rng.randint(1, 3)):
        cls = rng.randint(0, 2)
        w = rng.randint(16, 40)
        h = rng.randint(16, 40)
        x = rng.randint(2, size - w - 2)
        y = rng.randint(2, size - h - 2)
        color = [(30, 30, 30), (200, 40, 40), (40, 80, 200)][cls]
        if cls == 0:
            d.ellipse([x, y, x + w, y + h], fill=color)
        elif cls == 1:
            d.rectangle([x, y, x + w, y + h], fill=color)
        else:
            d.polygon([(x, y + h), (x + w, y + h), (x + w // 2, y)], fill=color)
        boxes.append((cls, x, y, w, h))
    return img, boxes


def build(root, size=128, per_split=(60, 20)):
    rng = random.Random(42)
    for split, count in (("train", per_split[0]), ("val", per_split[1])):
        img_dir = os.path.join(root, "images", split)
        lbl_dir = os.path.join(root, "labels", split)
        os.makedirs(img_dir, exist_ok=True)
        os.makedirs(lbl_dir, exist_ok=True)
        for i in range(count):
            img, boxes = make_image(size, rng)
            name = "%s_%04d" % (split, i)
            img.save(os.path.join(img_dir, name + ".jpg"), quality=92)
            with open(os.path.join(lbl_dir, name + ".txt"), "w") as f:
                for cls, x, y, w, h in boxes:
                    cx = (x + w / 2) / size
                    cy = (y + h / 2) / size
                    f.write("%d %.6f %.6f %.6f %.6f\n" % (cls, cx, cy, w / size, h / size))
    print("dataset ready:", root, "classes:", CLASSES)


if __name__ == "__main__":
    import sys
    build(sys.argv[1] if len(sys.argv) > 1 else "/root/workspace/yolo/data")
