# -*- coding: utf-8 -*-
"""定时/事件触发器测试：interval 到点执行、事件等待、立即执行、清理。"""
import json
import os
import time

import wumin.util.schedule as schedule
from wumin.util import events

RESULT = "/sdcard/PYScripts/trigger_test.json"
PROBE = "/sdcard/PYScripts/trigger_probe.py"
MARK = "/sdcard/PYScripts/trigger_probe.txt"
PROBE2 = "/sdcard/PYScripts/trigger_probe2.py"
MARK2 = "/sdcard/PYScripts/trigger_probe2.txt"
out = {"checks": [], "info": {}}


def check(name, ok, detail=""):
    out["checks"].append({"name": name, "ok": bool(ok), "detail": str(detail)[:160]})


def marks():
    try:
        with open(MARK) as f:
            return len([l for l in f if l.strip()])
    except OSError:
        return 0


try:
    schedule.clear()
    open(PROBE, "w").write(
        "import time\n"
        "open('/sdcard/PYScripts/trigger_probe.txt','a').write(str(time.time())+'\\n')\n")
    try:
        os.remove(MARK)
    except OSError:
        pass

    # 事件总线：手动事件 + 等待
    from wumin.bridge import JavaClass
    EventCenter = JavaClass("com.wumin.automation.EventCenter")
    EventCenter.emit("test_event", None)
    got = events.wait("test_event", timeout=3)
    check("events.wait", got is not None and got.get("type") == "test_event", got)
    recent = events.recent(10, "test_event")
    check("events.recent", len(recent) >= 1, len(recent))

    # 定时触发器：5 秒间隔
    added = schedule.add(PROBE, type="interval", value="5", id="t_probe")
    check("schedule.add", added.get("ok") is True
          and added.get("trigger", {}).get("id") == "t_probe", added.get("trigger"))
    out["info"]["next_run"] = added.get("trigger", {}).get("next_run")

    deadline = time.time() + 22
    while time.time() < deadline and marks() < 2:
        time.sleep(1)
    count = marks()
    check("trigger.interval_fired", count >= 2, "marks=%d" % count)

    listed = schedule.list_triggers()
    item = [t for t in listed if t.get("id") == "t_probe"]
    check("trigger.list", bool(item), listed)
    check("trigger.last_run", bool(item) and item[0].get("last_run", 0) > 0,
          item[0].get("last_run") if item else None)

    # 立即执行由桥接测试(MCP trigger_run)覆盖：脚本内嵌套启动受进程调度影响，
    # 这里只验证接口返回结构
    ran = schedule.run("t_probe")
    check("trigger.run_api", ran.get("ok") is True and bool(ran.get("run_id")), ran)

    schedule.remove("t_probe")
    check("trigger.remove", not any(t.get("id") == "t_probe"
                                    for t in schedule.list_triggers()))
    schedule.clear()
except Exception as exc:
    import traceback
    out["error"] = repr(exc)
    out["tb"] = traceback.format_exc()[-500:]

out["passed"] = sum(1 for c in out["checks"] if c["ok"])
out["failed"] = [c for c in out["checks"] if not c["ok"]]
try:
    open(RESULT, "w").write(json.dumps(out, ensure_ascii=False, indent=1))
except Exception:
    pass
print(json.dumps({"passed": out["passed"], "failed": len(out["failed"])}))
