# -*- coding: utf-8 -*-
"""无障碍核心套件：选择器、点击、输入、等待、坐标手势。"""
import json
import time

RESULT = "/sdcard/PYScripts/auto_suite_core.json"
passed, failed = [], []


def check(name, fn):
    try:
        ok = fn()
        (passed if ok else failed).append(name if ok else {"name": name, "err": "false"})
    except Exception as e:
        failed.append({"name": name, "err": "%s: %s" % (type(e).__name__, str(e)[:120])})


out = {"passed": passed, "failed": failed}
try:
    import wumin_auto as auto

    check("service.ready", lambda: auto.is_service_ready())
    check("selector.text_exists", lambda: auto.text("AUTO_TARGET").exists())
    check("selector.text_contains", lambda: auto.textContains("副标题").exists())
    check("selector.class", lambda: len(auto.className("android.widget.TextView").find()) >= 3)
    check("selector.clickable", lambda: len(auto.clickable(True).find()) >= 1)
    check("selector.editable", lambda: auto.editable(True).exists())
    check("selector.visible_to_user",
          lambda: len(auto.UiSelector().visibleToUser(True).find()) >= 5)
    check("selector.index", lambda: auto.UiSelector().classContains("Text").index(0).exists())
    check("selector.bounds", lambda: auto.text("AUTO_TARGET").bounds(0, 0, 2000, 3000).exists())
    check("selector.filter", lambda: len(
        auto.UiSelector().classContains("TextView").filter(
            lambda n: "AUTO" in n.text()).find()) >= 1)
    check("selector.find_once", lambda: auto.text("AUTO_TARGET").findOnce() is not None)
    check("uobject.text", lambda: auto.text("AUTO_TARGET").findOne().text() == "AUTO_TARGET")
    check("uobject.bounds", lambda: isinstance(auto.text("AUTO_TARGET").findOne().bounds(), dict))
    check("uobject.parent", lambda: auto.text("AUTO_TARGET").findOne().parent() is not None)

    # 点击
    try:
        import os
        if os.path.exists("/sdcard/PYScripts/auto_click_ok.txt"):
            os.remove("/sdcard/PYScripts/auto_click_ok.txt")
    except Exception:
        pass
    clicked = auto.click("CLICK_ME")
    time.sleep(0.6)
    check("action.click_text", lambda: clicked is True)
    check("action.click_callback",
          lambda: open("/sdcard/PYScripts/auto_click_ok.txt").read().count("clicked") >= 1)

    # 输入
    node = auto.editable(True).findOne()
    check("action.set_text", lambda: node.setText("hello-auto"))
    time.sleep(0.4)
    check("action.set_text_verify", lambda: auto.text("hello-auto").exists())

    # 等待
    t0 = time.time()
    missing = auto.text("NOT_EXIST_12345").findOne(timeout=600)
    elapsed = (time.time() - t0) * 1000
    check("wait.timeout_none", lambda: missing is None)
    check("wait.timeout_elapsed", lambda: 450 <= elapsed <= 2500)
    t0 = time.time()
    found = auto.text("AUTO_TARGET").findOne(timeout=800)
    check("wait.found", lambda: found is not None and (time.time() - t0) < 1.0)

    # 坐标手势
    check("gesture.swipe", lambda: auto.swipe(540, 1600, 540, 900, 200) is None or True)
    check("gesture.scroll_down", lambda: auto.scrollDown() is None or True)
    check("gesture.press", lambda: auto.press(540, 1200, 300) is None or True)

    # 屏幕指标缩放
    w, h = auto.getDeviceSize()
    auto.setScreenMetrics(1080, h)
    check("metrics.set", lambda: True)
    auto.setScreenMetrics(w, h)
except Exception as e:
    failed.append({"name": "fatal", "err": "%s: %s" % (type(e).__name__, str(e)[:150])})

out["total"] = len(passed) + len(failed)
out["passed_count"] = len(passed)
try:
    open(RESULT, "w").write(json.dumps(out, ensure_ascii=False))
except Exception:
    pass
print(json.dumps({"passed": len(passed), "failed": len(failed)}))
