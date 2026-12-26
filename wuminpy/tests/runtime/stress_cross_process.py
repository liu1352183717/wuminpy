#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""跨进程压力 / 观测检查（主机侧，经 MCP 驱动真机）。

不属于常规回归（run_runtime_all.py）；单独跑，耗几分钟：

    python tests/runtime/stress_cross_process.py

检查：
  1. observe_roles_while_full —— 5 个不同脚本 + 会话 + UI 脚本同时运行时，
     runtime_list_processes 必须给出 role / managed：
     main、script_slot×5、session、ui_script；UI 不占槽、不打扰 5 个通用槽。
  2. cpu_burn_keeps_main_responsive —— 5 个死循环脚本占满 CPU 时，
     runtime_get_diagnostics 仍能在秒级内返回。
  3. frozen_ui_replacement —— UI 冻结期间连续提交 3 个页面，仅最后一个可运行。

结果写入 %TEMP%\\wumin_runtime_stress_<run_id>.json，不提交。
"""
import json
import os
import sys
import tempfile
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(os.path.dirname(HERE), "bridge"))
import device  # noqa: E402


class CheckError(AssertionError):
    pass


def check(cond, msg, data=None):
    if not cond:
        raise CheckError(msg + ("" if data is None else " | " + json.dumps(data, ensure_ascii=False)))


def pool():
    return device.call("script_pool", action="status", timeout=60)


def wait_until(pred, timeout=20.0, interval=0.4):
    deadline = time.time() + timeout
    last = None
    while time.time() < deadline:
        try:
            last = pred()
        except Exception:
            last = None
        if last:
            return last
        time.sleep(interval)
    return last


def reset():
    try:
        device.call("python_session", action="stop", timeout=30)
    except Exception:
        pass
    device.call("script_pool", action="reset", timeout=30)
    ok = wait_until(lambda: pool().get("busy") == 0 and pool().get("free") == 6, timeout=20)
    if not ok:
        raise CheckError("reset 后进程池未回到空闲: " + json.dumps(pool(), ensure_ascii=False))


def slots():
    d = device.call("runtime_get_diagnostics", timeout=60).get("diagnostics") or {}
    return {s.get("name"): s for s in (d.get("slots") or [])}


def procs():
    return device.call("runtime_list_processes", timeout=60).get("processes") or []


STAMP = "%d_%d" % (os.getpid(), time.time_ns())
SLEEPS = ["/sdcard/PYScripts/_stress_sleep_%s_%d.py" % (STAMP, i) for i in range(5)]
BURNS = ["/sdcard/PYScripts/_stress_burn_%s_%d.py" % (STAMP, i) for i in range(5)]
UI = "/sdcard/PYScripts/_stress_%s.ui.py" % STAMP


def _write_ui():
    host = os.path.join(os.path.dirname(HERE), "..", "python", "src", "main", "assets",
                        "example", "02_ui", "16_ui_scroll.ui.py")
    with open(os.path.abspath(host), encoding="utf-8") as fh:
        device.write_file(UI, fh.read())


def observe_roles_while_full():
    reset()
    for path in SLEEPS:
        device.write_file(path, "import time\ntime.sleep(120)\n")
    _write_ui()
    try:
        for path in SLEEPS:
            r = device.call("python_run", path=path, timeout=30)
            check(r.get("ok") is True, "预置脚本启动失败", r)
        check(bool(wait_until(lambda: pool().get("busy") == 5, timeout=20)), "5 个脚本未占满", pool())
        check(bool(wait_until(lambda: all(slots()[n].get("state") == "RUNNING"
                                          for n in (":script_1", ":script_2", ":script_3",
                                                    ":script_4", ":script_5")), timeout=20)),
              "5 个通用槽应全部 RUNNING", slots())

        r = device.call("python_eval", engine="app", code="print('stress-session')",
                        timeout_ms=30000, timeout=90)
        check(r.get("ok") is True, "会话启动失败", r)

        r = device.call("python_run", path=UI, timeout=30)
        check(r.get("ok") is True, "UI 脚本启动失败", r)
        time.sleep(2)

        ps = procs()
        roles = {}
        managed = {}
        for p in ps:
            role = p.get("role")
            check(bool(role), "进程缺少 role 字段", p)
            roles[role] = roles.get(role, 0) + 1
            managed[role] = p.get("managed")
        check(roles.get("script_slot") == 5, "应有 5 个 script_slot", roles)
        check(roles.get("session") == 1, "应有 1 个 session", roles)
        check(roles.get("ui_script") == 1, "应有 1 个 ui_script", roles)
        check(roles.get("main") == 1, "应有 1 个 main", roles)
        check(managed.get("script_slot") is True and managed.get("session") is True,
              "脚本槽 / 会话槽应标 managed=true", managed)
        check(managed.get("ui_script") is True and managed.get("main") is False,
              "UI 应受管理，主进程应标 managed=false", managed)
        check(all(slots()[n].get("state") == "RUNNING" for n in
                  (":script_1", ":script_2", ":script_3", ":script_4", ":script_5")),
              "开 UI 后 5 个通用槽应仍 RUNNING", slots())
        check(pool().get("busy") == 6, "5 个通用槽 + 会话槽都该忙着", pool())
        check(slots()[":script_6"].get("state") == "RUNNING", "会话槽应 RUNNING", slots())

        mem = device.call("runtime_get_memory", timeout=60)
        by_role = {}
        for p in mem.get("processes") or []:
            k = p.get("role") or "?"
            by_role[k] = by_role.get(k, 0) + (p.get("pssKb") or 0)
        return {
            "roles": roles,
            "managed": managed,
            "unmanagedCount": mem.get("unmanagedCount"),
            "totalPssKb": mem.get("totalPssKb"),
            "pssByRoleKb": by_role,
        }
    finally:
        try:
            device.adb_shell("input keyevent 4")
        except Exception:
            pass
        for path in SLEEPS + [UI]:
            try:
                device.rmrf(path)
            except Exception:
                pass
        reset()


def cpu_burn_keeps_main_responsive():
    reset()
    for path in BURNS:
        device.write_file(path, "x=0\nwhile True:\n    x+=1\n")
    try:
        for path in BURNS:
            r = device.call("python_run", path=path, timeout=30)
            check(r.get("ok") is True, "死循环脚本启动失败", r)
        check(bool(wait_until(lambda: pool().get("busy") == 5, timeout=20)), "5 个死循环未占满", pool())
        time.sleep(1)
        lat = []
        for _ in range(5):
            t = time.time()
            d = device.call("runtime_get_diagnostics", timeout=60)
            check(d.get("ok") is True, "runtime_get_diagnostics 失败", d)
            lat.append(round((time.time() - t) * 1000))
        lat_sorted = sorted(lat)
        check(lat_sorted[len(lat_sorted) // 2] < 1000, "CPU 满载时诊断中位延迟应 < 1s", lat)
        t = time.time()
        r = device.call("python_eval", engine="app", code="print('burn-session-ok')",
                        timeout_ms=30000, timeout=90)
        check(r.get("ok") is True, "CPU 满载时会话应仍可用", r)
        return {"diagLatencyMs": lat, "sessionEvalMs": round((time.time() - t) * 1000)}
    finally:
        for path in BURNS:
            try:
                device.rmrf(path)
            except Exception:
                pass
        reset()


def frozen_ui_replacement():
    reset()
    path = UI + ".ui.py"
    marker = path + ".log"

    def launch():
        return device.call("python_run", path=path)["scriptId"]

    def frozen():
        ps = device.adb_shell("ps -A -o S,NAME")
        return any(row.split() == ["T", "com.wumin.wuminpy:ui_script"] for row in ps.splitlines())

    def states():
        lookup = {t["id"]: t["state"] for t in pool()["tasks"]}
        return [lookup.get(sid) for sid in ids]

    try:
        device.write_file(path, """import os, signal, time
with open('/proc/self/cmdline', 'rb') as f:
    if f.read().split(b'\\0')[0] != b'com.wumin.wuminpy:ui_script':
        raise RuntimeError('not UI')
os.kill(os.getpid(), signal.SIGSTOP)
time.sleep(30)
""")
        ids = [launch()]
        check(wait_until(frozen, timeout=8), "未确认 UI 进程暂停", states())
        start = time.monotonic()
        for n in range(3):
            device.write_file(path, "from wumin import android_context\n"
                              "with open(%r, 'a') as f: f.write('%d')\n"
                              "android_context.finish()\n" % (marker, n))
            ids.append(launch())
        submitted = time.monotonic() - start
        check(wait_until(lambda: states()[-1] == "FINISHED", timeout=14),
              "UI 等待超时", states())
        check(states() == ["CANCELLED"] * 3 + ["FINISHED"], "切换终态不正确", states())
        check((device.read_text(marker) or "").strip() == "2", "执行了过期的页面")
        return {"submitMs": round(submitted * 1000), "states": states()}
    finally:
        reset()
        device.rmrf(path)
        device.rmrf(marker)


CASES = [
    ("frozen_ui_replacement", frozen_ui_replacement),
    ("observe_roles_while_full", observe_roles_while_full),
    ("cpu_burn_keeps_main_responsive", cpu_burn_keeps_main_responsive),
]


def main():
    try:
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    except Exception:
        pass
    passed, failed, details = [], [], {}
    for name, fn in CASES:
        started = time.time()
        try:
            details[name] = fn()
            passed.append(name)
            print("PASS %-32s %.1fs %s" % (name, time.time() - started,
                                           json.dumps(details[name], ensure_ascii=False)), flush=True)
        except Exception as exc:  # noqa: BLE001
            failed.append({"name": name, "err": str(exc)})
            print("FAIL %-32s %s" % (name, exc), flush=True)
    report = {"run_id": time.strftime("%Y%m%d-%H%M%S"), "passed": passed,
              "failed": failed, "details": details, "fingerprint": device.fingerprint()}
    out = os.path.join(tempfile.gettempdir(), "wumin_runtime_stress_%s.json" % report["run_id"])
    try:
        with open(out, "w", encoding="utf-8") as fh:
            json.dump(report, fh, ensure_ascii=False, indent=2)
        print("report: " + out)
    except OSError:
        pass
    print("---- %d passed, %d failed ----" % (len(passed), len(failed)))
    return 0 if not failed else 1


if __name__ == "__main__":
    sys.exit(main())
