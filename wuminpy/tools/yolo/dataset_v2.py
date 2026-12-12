"""新一批数据：深色背景 + 描边形状，模拟"新场景"数据。"""
import os, random
from PIL import Image, ImageDraw
rng = random.Random(99)
root = "/root/workspace/yolo/data2"
for split, n in (("train", 60), ("val", 20)):
    os.makedirs(f"{root}/images/{split}", exist_ok=True)
    os.makedirs(f"{root}/labels/{split}", exist_ok=True)
    for i in range(n):
        img = Image.new("RGB", (128, 128), (40, 40, 40))
        d = ImageDraw.Draw(img)
        boxes = []
        for _ in range(rng.randint(1, 2)):
            cls = rng.randint(0, 2)
            w, h = rng.randint(24, 44), rng.randint(24, 44)
            x, y = rng.randint(4, 128 - w - 4), rng.randint(4, 128 - h - 4)
            color = [(250, 250, 250), (250, 120, 120), (120, 160, 250)][cls]
            if cls == 0:
                d.ellipse([x, y, x + w, y + h], outline=color, width=4)
            elif cls == 1:
                d.rectangle([x, y, x + w, y + h], outline=color, width=4)
            else:
                d.polygon([(x, y + h), (x + w, y + h), (x + w // 2, y)], outline=color, width=4)
            boxes.append((cls, x, y, w, h))
        name = f"{split}_{i:04d}"
        img.save(f"{root}/images/{split}/{name}.jpg", quality=92)
        with open(f"{root}/labels/{split}/{name}.txt", "w") as f:
            for c, x, y, w, h in boxes:
                f.write("%d %.6f %.6f %.6f %.6f\n" % (c, (x + w / 2) / 128, (y + h / 2) / 128, w / 128, h / 128))
print("data2 ready")
