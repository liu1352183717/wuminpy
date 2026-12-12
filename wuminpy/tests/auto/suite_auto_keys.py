# -*- coding: utf-8 -*-
"""按键 / 通知事件套件：等待物理按键与通知事件（由外部触发）。"""
import json
import time

RESULT = "/sdcard/PYScripts/auto_suite_keys.json"
passed, failed = [], []
hits = {"key": [], "notification": 0, "all": 0}


def check(name, fn):
    try:
        ok = fn()
        (passed if ok else failed).append(name if ok else {"name": name, "err": "false"})
    except Exception as e:
        failed.append({"name": name, "err": "%s: %s" % (type(e).__name__, str(e)[:120])})


try:
    import wumin_auto as auto
    from wumin_auto import events

    check("service.ready", lambda: auto.is_service_ready())
    check("waitFor", lambda: auto.waitFor(2000) is True)

    auto.events.onKeyDown(lambda e: hits["key"].append(int(e.get("keycode", 0))))
    auto.events.on("notification", lambda e: hits.__setitem__("notification", hits["notification"] + 1))
    auto.events.on("accessibility_event", lambda e: hits.__setitem__("all", hits["all"] + 1))

    deadline = time.time() + 30
    while time.time() < deadline:
        if hits["key"] and hits["notification"] > 0:
            break
        time.sleep(0.2)

    check("event.key", lambda: len(hits["key"]) >= 1)
    check("event.notification", lambda: hits["notification"] >= 1)
    check("event.accessibility_all", lambda: hits["all"] >= 1)
except Exception as e:
    failed.append({"name": "fatal", "err": "%s: %s" % (type(e).__name__, str(e)[:150])})

out = {"total": len(passed) + len(failed), "passed": passed,
       "failed": failed, "hits": {"key": hits["key"][:10],
                                  "notification": hits["notification"],
                                  "all": hits["all"]}}
try:
    open(RESULT, "w").write(json.dumps(out, ensure_ascii=False))
except Exception:
    pass
print(json.dumps({"passed": len(passed), "failed": len(failed)}, ensure_ascii=False))
