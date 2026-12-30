# -*- coding: utf-8 -*-
"""多 App 回归：系统设置 / 微信（已安装才运行）/ 哔哩哔哩（未安装记 skipped）。"""
import json
import time

import wumin.auto as auto

RESULT = "/sdcard/PYScripts/auto_suite_apps.json"
APPS = [
    {"pkg": "com.android.settings", "name": "设置",
     "tabs": ["关于手机", "网络与互联网", "WLAN", "蓝牙",
              "About phone", "Network & internet", "Wi-Fi", "Bluetooth"]},
    {"pkg": "com.tencent.mm", "name": "微信",
     "tabs": ["微信", "通讯录", "发现", "我",
              "WeChat", "Contacts", "Discover", "Me"]},
    {"pkg": "tv.danmaku.bili", "name": "哔哩哔哩",
     "tabs": ["首页", "动态", "我的", "频道"]},
]

results = []
skipped = []
scroll = {"n": 0}
ocr_mod = None
ocr_reason = None
try:
    import numpy  # noqa: F401
    import cv2  # noqa: F401
    import wumin.ocr as ocr_mod
except Exception as e:
    if isinstance(e, ModuleNotFoundError):
        ocr_reason = "missing %s" % (e.name or "dependency")
    else:
        ocr_reason = "wumin.ocr unavailable: %s" % (str(e)[:60])
    ocr_mod = None

try:
    auto.events.on("scroll", lambda e: scroll.__setitem__("n", scroll["n"] + 1))
except Exception:
    pass

try:
    for app in APPS:
        item = {"name": app["name"], "pkg": app["pkg"]}
        try:
            launched = auto.launch(app["pkg"], 0)
            if not launched:
                skipped.append({"name": app["name"], "pkg": app["pkg"],
                                "reason": "not installed"})
                continue
            item["foreground"] = auto.waitForPackage(app["pkg"], 10000)
            if not item["foreground"]:
                item["error"] = "not in foreground"
                item["ok"] = False
                results.append(item)
                continue
            time.sleep(2.0)
            nodes = auto.UiSelector().visibleToUser(True).find()
            item["nodes"] = len(nodes)
            texts = []
            for n in nodes[:80]:
                t = (n.text() or n.desc() or "").strip()
                if t:
                    texts.append(t)
            item["texts"] = texts[:15]
            tabs_found = []
            for label in app["tabs"]:
                try:
                    if auto.text(label).exists() or auto.descContains(label).exists():
                        tabs_found.append(label)
                except Exception:
                    continue
            item["tabs_found"] = tabs_found
            before = scroll["n"]
            try:
                w, h = auto.getDeviceSize()
                auto.swipe(w // 2, int(h * 0.75), w // 2, int(h * 0.35), 280)
                time.sleep(1.2)
            except Exception:
                pass
            item["scroll_events"] = scroll["n"] - before
            if ocr_mod is not None:
                try:
                    import wumin.util.images as images
                    shot = images.captureScreen()
                    item["ocr"] = ocr_mod.recognizeTextRegion(
                        0, 0, 1080, 360, image=shot)[:120]
                except Exception as e:
                    item["ocr"] = "skipped:%s" % (str(e)[:60])
            else:
                item["ocr"] = "skipped:%s" % (ocr_reason or "unavailable")
            item["ok"] = (item["nodes"] > 0
                          and bool(item["texts"] or item["tabs_found"]))
        except Exception as e:
            item["error"] = "%s: %s" % (type(e).__name__, str(e)[:150])
            item["ok"] = False
        results.append(item)
finally:
    try:
        auto.events.removeAllListeners()
    except Exception:
        pass

failed = [{"name": r["name"], "err": r.get("error", "ok=false")}
          for r in results if not r.get("ok")]
out = {"apps": results, "passed": sum(1 for r in results if r.get("ok")),
       "total": len(results), "failed": failed, "skipped": skipped,
       "ocr_reason": ocr_reason}
try:
    with open(RESULT, "w", encoding="utf-8") as f:
        json.dump(out, f, ensure_ascii=False)
except Exception:
    pass
print(json.dumps({"passed": out["passed"], "total": out["total"],
                  "skipped": len(skipped)}, ensure_ascii=False))
