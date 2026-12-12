# -*- coding: utf-8 -*-
"""配方：展开通知栏读取文本，按关键词过滤后收起。"""
import time

import wumin_auto as auto

KEYWORDS = ("验证码", "验证", "付款", "到账")
HOLD_MS = 900


def read_shade():
    auto.notifications()
    time.sleep(HOLD_MS / 1000.0)
    texts = []
    for node in auto.allNodes():
        text = (node.text() or "").strip()
        if text:
            texts.append(text)
    auto.back()
    time.sleep(0.4)
    return texts


def filter_texts(texts, keywords=KEYWORDS):
    hits = []
    for text in texts:
        for word in keywords:
            if word in text:
                hits.append((word, text))
                break
    return hits


def main():
    auto.require_service()
    texts = read_shade()
    print("通知栏文本条数:", len(texts))
    hits = filter_texts(texts)
    print("关键词命中:", len(hits))
    for word, text in hits[:10]:
        print("[%s] %s" % (word, text[:60]))


if __name__ == "__main__":
    main()
