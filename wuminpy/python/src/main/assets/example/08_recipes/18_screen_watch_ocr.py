# -*- coding: utf-8 -*-
"""配方：定时截屏 OCR 盯关键词，命中就截图存档并通知。"""
import os
import shutil
import time
from datetime import datetime

import wumin.util.adapt as adapt
import wumin.ocr
from wumin.util import android

KEYWORDS = ("验证码", "支付", "失败", "已登录")
OUT_DIR = "/sdcard/PYScripts/watch_hits"
INTERVAL = 2.0
MAX_SECONDS = 60
MAX_HITS = 3


def main():
    os.makedirs(OUT_DIR, exist_ok=True)
    end = time.time() + MAX_SECONDS
    hits = 0
    while time.time() < end and hits < MAX_HITS:
        shot = adapt.screenshot()
        result = wumin.ocr.ocr_image(shot)
        text = wumin.ocr.text_of(result)
        for word in KEYWORDS:
            if word not in text:
                continue
            hits += 1
            dest = os.path.join(
                OUT_DIR, "%s_%s.png" % (word, datetime.now().strftime("%H%M%S")))
            try:
                shutil.copyfile(shot, dest)
            except Exception:
                dest = shot
            android.toast("屏幕命中：" + word)
            print("命中 %s -> %s" % (word, dest))
            break
        time.sleep(INTERVAL)
    print("结束，命中 %d 次" % hits)


if __name__ == "__main__":
    main()
