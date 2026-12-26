# -*- coding: utf-8 -*-
"""多 App 回归：微信 / 哔哩哔哩 / 系统设置（只读+安全导航）。"""
import json
import time

import wumin.auto as auto
import wumin.util.images as images
import wumin.ocr

RESULT = "/sdcard/PYScripts/auto_suite_apps.json"
APPS = [
    {"pkg": "com.tencent.mm", "name": "微信",
     "tabs": ["微信", "通讯录", "发现", "我"]},
    {"pkg": "tv.danmaku.bili", "name": "哔哩哔哩",
     "tabs": ["首页", "动态", "我的", "频道"]},
    {"pkg": "com.android.settings", "name": "设置",
     "tabs": ["关于手机", "网络与互联网", "WLAN", "蓝牙"]},
]

results = []
scroll = {"n": 0}
try:
    auto.events.on("scroll", lambda e: scroll.__setitem__("n", scroll["n"] + 1))
except Exception:
    pass


def safe_tab_click(tabs):
    for label in tabs:
        try:
            if auto.text(label).exists() or auto.descContains(label).exists():
                ok = auto.click(label)
                return {"tab": label, "clicked": bool(ok)}
        except Exception:
            continue
    return {"tab": None, "clicked": False}


for app in APPS:
    item = {"name": app["name"], "pkg": app["pkg"]}
    try:
        auto.launch(app["pkg"], 0)
        item["foreground"] = auto.waitForPackage(app["pkg"], 10000)
        time.sleep(3)
        nodes = auto.UiSelector().visibleToUser(True).find()
        item["nodes"] = len(nodes)
        texts = []
        for n in nodes[:60]:
            t = (n.text() or n.desc() or "").strip()
            if t:
                texts.append(t)
        item["texts"] = texts[:15]
        item["tabs_found"] = [lb for lb in app["tabs"]
                              if auto.text(lb).exists() or auto.descContains(lb).exists()]
        before = scroll["n"]
        item["click"] = safe_tab_click(app["tabs"])
        time.sleep(1.5)
        item["pkg_after_click"] = auto.currentPackage()
        bl = scroll["n"]
        w, h = auto.getDeviceSize()
        auto.swipe(w // 2, int(h * 0.75), w // 2, int(h * 0.35), 280)
        time.sleep(1.2)
        item["scroll_events"] = scroll["n"] - bl
        # OCR 顶部区域
        shot = images.captureScreen()
        item["ocr"] = wumin.ocr.recognizeTextRegion(0, 0, 1080, 360, image=shot)[:120]
        item["ok"] = item["nodes"] > 0 and bool(item["texts"] or item["tabs_found"])
    except Exception as e:
        item["error"] = "%s: %s" % (type(e).__name__, str(e)[:150])
        item["ok"] = False
    results.append(item)

out = {"apps": results, "passed": sum(1 for r in results if r.get("ok")),
       "total": len(results)}
try:
    open(RESULT, "w").write(json.dumps(out, ensure_ascii=False))
except Exception:
    pass
print(json.dumps({"passed": out["passed"], "total": out["total"]}, ensure_ascii=False))
