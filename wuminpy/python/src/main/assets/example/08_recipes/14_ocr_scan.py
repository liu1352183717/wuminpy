# -*- coding: utf-8 -*-
"""配方：截屏 OCR 全文 + 关键词定位（控件树读不到页面时用）。"""
import wumin.util.adapt as adapt
import wumin.ocr

KEYWORDS = ("设置", "登录", "验证码")


def scan(keywords=KEYWORDS):
    path = adapt.screenshot()
    result = wumin.ocr.ocr_image(path)
    items = result.get("items", [])
    print("识别条目:", len(items), "| 截图:", path)
    print("--- 全文 ---")
    print(wumin.ocr.text_of(result)[:600])
    hits = {}
    for word in keywords:
        matches = [i for i in items if word in i["text"]]
        if matches:
            hits[word] = [(m["text"], m["cx"], m["cy"]) for m in matches]
    print("--- 关键词 ---")
    for word, found in hits.items():
        print(word, "->", found)
    return result


def main():
    scan()
    print("提示：要点击命中项，用 adapt.click(cx, cy)")


if __name__ == "__main__":
    main()
