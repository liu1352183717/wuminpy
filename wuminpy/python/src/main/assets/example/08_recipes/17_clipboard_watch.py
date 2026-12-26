# -*- coding: utf-8 -*-
"""配方：盯剪贴板，变了就落盘并提示（复制即备份）。"""
import time
from datetime import datetime

from wumin.util import android, clipboard

LOG = "/sdcard/PYScripts/clipboard_log.txt"
INTERVAL = 1.0
MAX_ITEMS = 5          # 收满几条就退出，避免一直跑
MAX_SECONDS = 120


def append(text):
    line = "[%s] %s\n" % (datetime.now().strftime("%m-%d %H:%M:%S"), text)
    with open(LOG, "a", encoding="utf-8") as f:
        f.write(line)


def main():
    last = clipboard.paste("")
    got = 0
    end = time.time() + MAX_SECONDS
    print("开始监听剪贴板，先复制点东西…")
    while time.time() < end and got < MAX_ITEMS:
        time.sleep(INTERVAL)
        text = clipboard.paste("")
        if not text or text == last:
            continue
        last = text
        got += 1
        append(text)
        android.toast("已保存剪贴板: %s" % text[:40])
        print("第 %d 条: %s" % (got, text[:40]))
    print("结束，共 %d 条 -> %s" % (got, LOG))


if __name__ == "__main__":
    main()
