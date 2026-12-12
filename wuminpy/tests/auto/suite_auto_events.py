# -*- coding: utf-8 -*-
"""无障碍事件套件：click / scroll / window_state_changed 回调。"""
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


hits = {"click": 0, "scroll": 0, "window": 0}

try:
    import wumin_auto as auto
    from wumin_auto import events

    check("service.ready", lambda: auto.is_service_ready())
    check("waitFor", lambda: auto.waitFor(2000) is True)

    auto.events.on("click", lambda e: hits.__setitem__("click", hits["click"] + 1))
    auto.events.on("scroll", lambda e: hits.__setitem__("scroll", hits["scroll"] + 1))
    auto.events.on("window_state_changed",
                   lambda e: hits.__setitem__("window", hits["window"] + 1))

    # 触发点击：点底部导航“统计”
    auto.click("统计")
    time.sleep(1.2)
    check("event.click", lambda: hits["click"] >= 1)

    # 触发滚动
    w, h = auto.getDeviceSize()
    auto.swipe(w // 2, int(h * 0.75), w // 2, int(h * 0.35), 250)
    time.sleep(1.2)
    check("event.scroll", lambda: hits["scroll"] >= 1)

    # 触发窗口变化：回桌面再打开
    auto.home()
    time.sleep(0.8)
    auto.launch("com.wumin.wuminpy", 0)
    time.sleep(1.5)
    check("event.window_state", lambda: hits["window"] >= 1)

    # off 生效
    before = hits["click"]
    auto.events.removeAllListeners("click")
    auto.click("任务看板")
    time.sleep(1.0)
    check("event.off", lambda: hits["click"] == before)
except Exception as e:
    failed.append({"name": "fatal", "err": "%s: %s" % (type(e).__name__, str(e)[:150])})

out = {"total": len(passed) + len(failed), "passed": passed,
       "failed": failed, "hits": hits}
try:
    open(RESULT, "w").write(json.dumps(out, ensure_ascii=False))
except Exception:
    pass
print(json.dumps({"passed": len(passed), "failed": len(failed), "hits": hits}))
