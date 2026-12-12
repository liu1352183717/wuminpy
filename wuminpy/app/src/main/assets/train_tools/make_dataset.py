"""生成一个三分类合成数据集（圆形/方形/三角形），用于验证训练链路。"""
import os, sys
from PIL import Image, ImageDraw
import random

root = sys.argv[1] if len(sys.argv) > 1 else "/sdcard/Download/DSH-Go/ml_dataset"
per_class = int(sys.argv[2]) if len(sys.argv) > 2 else 40
os.makedirs(root, exist_ok=True)
random.seed(7)
for name in ("circle", "square", "triangle"):
    folder = os.path.join(root, name)
    os.makedirs(folder, exist_ok=True)
    for i in range(per_class):
        img = Image.new("RGB", (64, 64), (255, 255, 255))
        d = ImageDraw.Draw(img)
        color = (30, 30, 30)
        size = random.randint(34, 40)
        x0 = 32 - size // 2 + random.randint(-4, 4)
        y0 = 32 - size // 2 + random.randint(-4, 4)
        x1, y1 = x0 + size, y0 + size
        if name == "circle":
            d.ellipse([x0, y0, x1, y1], fill=color)
        elif name == "square":
            d.rectangle([x0, y0, x1, y1], fill=color)
        else:
            d.polygon([(x0, y1), (x1, y1), ((x0 + x1) // 2, y0)], fill=color)
        img.save(os.path.join(folder, "%03d.png" % i))
print("dataset ready:", root)
