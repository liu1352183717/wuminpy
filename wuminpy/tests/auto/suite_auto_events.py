# -*- coding: utf-8 -*-
"""无障碍事件套件：在 events_target.ui.py 上验证 click / scroll / window_state / off。"""
import json
import time

RESULT = "/sdcard/PYScripts/auto_suite_events.json"
passed, failed = [], []


def check(name, fn):
    try:
        ok = fn()
        (passed if ok else failed).append(name if ok else {"name": name, "err": "false"})
    except Exception as e:
        failed.append({"name": name, "err": "%s: %s" % (type(e).__name__, str(e)[:120])})


def wait_until(pred, timeout=2.0, interval=0.05):
    end = time.time() + timeout
    while time.time() < end:
        try:
            if pred():
                return True
        except Exception:
            pass
        time.sleep(interval)
    try:
        return bool(pred())
    except Exception:
        return False


hits = {"click": 0, "scroll": 0, "window": 0}
events = None

try:
    import wumin.auto as auto
    from wumin.auto import events

    check("service.ready", lambda: auto.is_service_ready())
    check("waitFor", lambda: auto.waitFor(2000) is True)

    # 等靶子页面就绪，再注册监听并留出轮询线程首次序号对齐时间
    if not wait_until(lambda: auto.text("EVENTS_CLICK").exists(), 3.0):
        raise RuntimeError("events_target page not ready: EVENTS_CLICK missing")
    events.on("click", lambda e: hits.__setitem__("click", hits["click"] + 1))
    events.on("scroll", lambda e: hits.__setitem__("scroll", hits["scroll"] + 1))
    events.on("window_state_changed",
              lambda e: hits.__setitem__("window", hits["window"] + 1))
    time.sleep(0.7)

    def event_click():
        before = hits["click"]
        clicked = auto.click("EVENTS_CLICK")
        if not clicked:
            raise AssertionError("click EVENTS_CLICK returned %r" % (clicked,))
        if not wait_until(lambda: hits["click"] > before, 1.5):
            raise AssertionError("click event not delivered: hits=%r" % (hits,))
        return True

    check("event.click", event_click)

    def event_scroll():
        before = hits["scroll"]
        w, h = auto.getDeviceSize()
        for _ in range(2):
            auto.swipe(w // 2, int(h * 0.75), w // 2, int(h * 0.35), 300)
            if wait_until(lambda: hits["scroll"] > before, 1.5):
                return True
        raise AssertionError("scroll event not delivered after 2 swipes: hits=%r"
                             % (hits,))

    check("event.scroll", event_scroll)

    # 先验证 off 再切换窗口，确保 EVENTS_CLICK 仍在当前事件页面
    def event_off():
        before = hits["click"]
        events.removeAllListeners("click")
        clicked = auto.click("EVENTS_CLICK")
        if not clicked:
            raise AssertionError("click EVENTS_CLICK returned %r" % (clicked,))
        time.sleep(1.0)
        if hits["click"] != before:
            raise AssertionError("click listener still active: %r -> %r"
                                 % (before, hits["click"]))
        return True

    check("event.off", event_off)

    def event_window_state():
        before = hits["window"]
        auto.home()
        time.sleep(0.8)
        auto.launch("com.wumin.wuminpy", 0)
        if not wait_until(lambda: hits["window"] > before, 3.0):
            raise AssertionError("window_state_changed not delivered: hits=%r"
                                 % (hits,))
        return True

    check("event.window_state", event_window_state)
except Exception as e:
    failed.append({"name": "fatal", "err": "%s: %s" % (type(e).__name__, str(e)[:150])})
finally:
    if events is not None:
        try:
            events.removeAllListeners()
        except Exception:
            pass

out = {"total": len(passed) + len(failed), "passed": passed,
       "failed": failed, "hits": hits}
try:
    with open(RESULT, "w", encoding="utf-8") as f:
        json.dump(out, f, ensure_ascii=False)
except Exception:
    pass
print(json.dumps({"passed": len(passed), "failed": len(failed), "hits": hits}))
