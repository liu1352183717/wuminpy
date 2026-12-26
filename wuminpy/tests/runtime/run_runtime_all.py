#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""多进程运行时回归（主机侧，经 MCP 驱动真机）。

覆盖：
  1. 会话协作中断：纯 Python 死循环超时 → 中断成功，会话保留、全局变量还在；
  2. 阻塞超时：time.sleep 打不断 → 作废重建，已输出的部分内容要带回来；
  3. 会话停止：python_session stop → 槽位释放、状态回到未运行；
  4. 进程池 reset：清掉在跑的脚本，6 个槽位全空；
  5. 池满拒绝：5 个脚本占满通用槽后，trigger_run 返回 BUSY 而不是排队或静默失败。
  6. 运行时工具快照：runtime_get_diagnostics / runtime_list_tasks / runtime_list_processes /
     runtime_get_memory 的字段与数据源一致；
  7. 运行时取消：runtime_cancel 停掉运行中的脚本，任务进入终态且槽位释放。
  8. 会话取消：保留槽空闲后状态及端口同步失效，重建时不保留旧变量。
  9. 提交后立即取消：连续三轮检查终态与槽位。
  10. 重置后立即提交：检查后继脚本只执行一次。
  11. 满池拒绝同路径任务时保留旧任务。
  12. 子进程连 Binder 线程一起暂停时，取消仍能立即返回并按时回收。
  13. 脚本成功、失败、协作取消时，在桥接失效前清理托管资源。
  14. 常驻会话跨请求保留托管资源，停止会话时才清理。
  15. 脚本线程登记前后的早期取消。
  16. UI 切换、异常、重置、崩溃恢复与资源回收。
  17. 框架自建资源（热重载线程、插件事件循环、无障碍事件线程）退出自动清理。
  18. 广播注册失败回滚、显式撤销、退出自动注销与代理回收。
  19. 退出期间拒绝新资源，回滚跨越退出边界的注册。
  20. 线程启动失败回滚、SSE 响应生命周期、一次性 UI 代理释放。
  21. 会话工作线程或输出文件创建失败后仍能在同一进程执行代码。
  22. Java 导入钩子返回真实类：可实例化、isinstance，支持点号内部类。

    python tests/runtime/run_runtime_all.py
"""
from contextlib import contextmanager
import json
import os
import subprocess
import sys
import tempfile
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(os.path.dirname(HERE), "bridge"))
import device  # noqa: E402

SLEEP_SCRIPT = "/sdcard/PYScripts/_rt_sleep_%d_%d.py" % (os.getpid(), time.time_ns())


class CheckError(AssertionError):
    pass


def check(cond, msg, data=None):
    if not cond:
        raise CheckError(msg + ("" if data is None else " | " + json.dumps(data, ensure_ascii=False)))


def pool():
    return device.call("script_pool", action="status", timeout=60)


def wait_until(pred, timeout=20.0, interval=0.5):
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


def pool_idle(p):
    return p.get("busy") == 0 and p.get("free") == 6 and p.get("queued") == 0


def reset():
    try:
        device.call("python_session", action="stop", timeout=30)
    except Exception:
        pass
    device.call("script_pool", action="reset", timeout=30)
    if not wait_until(lambda: pool_idle(pool()), timeout=20):
        raise CheckError("reset 后进程池未回到空闲: " + json.dumps(pool(), ensure_ascii=False))


def ev(code, timeout_ms=30000):
    return device.call("python_eval", engine="app", code=code, timeout_ms=timeout_ms,
                       timeout=max(60, timeout_ms / 1000.0 + 30))


def t_session_interrupt_keeps_globals():
    reset()
    r = ev("x = 41\nprint('set-ok')")
    check(r.get("ok") is True and "set-ok" in r.get("output", ""), "会话设置变量失败", r)
    r = ev("while True:\n    pass\n", timeout_ms=1500)
    check(r.get("ok") is False, "死循环应超时", r)
    check(r.get("timeout") is True, "缺少 timeout 标记", r)
    check(r.get("interrupted") is True, "应协作中断成功", r)
    check(r.get("sessionReset") is False, "协作中断后不应重置会话", r)
    check("会话保留" in r.get("output", ""), "超时输出应说明会话保留", r)
    r = ev("print(x + 1)")
    check(r.get("ok") is True and "42" in r.get("output", ""), "中断后全局变量应保留", r)


def t_session_worker_failure():
    """一次性注入线程启动和输出文件创建失败，下一轮必须能在原会话继续执行。"""
    reset()
    try:
        result = ev("#" + "分片" * 24000 + "\nprint('large-request-ok')")
        check(result.get("ok") and "large-request-ok" in result.get("output", ""),
              "跨多次读取的 UTF-8 请求失败", result)
        for kind in ("thread", "output"):
            result = ev("""
import threading, builtins, os
sentinel = os.getpid()
if %r == 'thread':
    original = threading.Thread.start
    def fail_once(self):
        threading.Thread.start = original
        raise RuntimeError('test-worker-start')
    threading.Thread.start = fail_once
else:
    original = builtins.open
    def fail_once(path, *args, **kwargs):
        if str(path).endswith('/session_out.txt'):
            builtins.open = original
            raise OSError('test-output-open')
        return original(path, *args, **kwargs)
    builtins.open = fail_once
""" % kind)
            check(result.get("ok") and result.get("session"), "注入异常失败", result)
            result = ev("raise AssertionError('unexpected execution')")
            expected = "test-worker-start" if kind == "thread" else "test-output-open"
            check(result.get("ok") is False and expected in result.get("output", ""),
                  "未收到预期会话异常", result)
            result = ev("print('same-pid', os.getpid() == sentinel)")
            check(result.get("ok") and "same-pid True" in result.get("output", ""),
                  "会话未恢复或重建后丢失全局变量", result)
    finally:
        reset()


def t_blocking_timeout_partial_and_reset():
    reset()
    code = "v = 7\nprint('partial-mark', flush=True)\nimport time\ntime.sleep(8)\nprint('never')\n"
    r = ev(code, timeout_ms=1500)
    check(r.get("ok") is False and r.get("timeout") is True, "sleep 应超时", r)
    check("partial-mark" in r.get("output", ""), "超时应带回已输出的部分内容", r)
    check(r.get("interrupted") is False, "sleep 阻塞不应被异步异常中断", r)
    check(r.get("sessionReset") is True, "打不断时应作废重建", r)
    r = ev("print('v' in globals())", timeout_ms=45000)
    check(r.get("ok") is True and "False" in r.get("output", ""), "重建后的会话不应有旧变量", r)


def t_session_stop_releases_slot():
    reset()
    r = ev("y = 5\nprint('up')")
    check(r.get("ok") is True, "会话启动失败", r)
    st = device.call("python_session", timeout=30)
    check(st.get("status", {}).get("running") is True, "会话应处于运行态", st)
    s = device.call("python_session", action="stop", timeout=30)
    check(s.get("ok") is True and s.get("stopped") is True, "stop 失败", s)
    ok = wait_until(lambda: pool().get("busy") == 0 and pool().get("free") == 6, timeout=15)
    check(bool(ok), "stop 后槽位未释放", pool())
    st = device.call("python_session", timeout=30)
    check(st.get("status", {}).get("running") is False, "stop 后会话仍为运行态", st)


@contextmanager
def running_scripts(count):
    """用不同路径占槽。同一路径会停旧任务，busy 还包含正在退出的进程。"""
    reset()
    files = ["%s_%d.py" % (SLEEP_SCRIPT[:-3], i) for i in range(count)]
    ids = set()
    try:
        for path in files:
            device.write_file(path, "import time\ntime.sleep(40)\n")
            r = device.call("python_run", path=path, timeout=30)
            check(r.get("ok") and r.get("scriptId"), "预置脚本启动失败", r)
            ids.add(r["scriptId"])
        check(len(ids) == count, "任务 ID 重复", sorted(ids))
        check(wait_until(lambda: ids == {s.get("taskId") for s in pool()["slots_detail"]
                                         if not s.get("reserved") and s["state"] == "RUNNING"}),
              "预置脚本未同时进入 RUNNING", _diag_slots())
        yield files
    finally:
        reset()
        for path in files:
            device.rmrf(path)


def t_pool_reset_clears_running():
    with running_scripts(2):
        r = device.call("script_pool", action="reset", timeout=30)
        check(r.get("ok") is True and r.get("reset") is True, "reset 失败", r)
        ok = wait_until(lambda: pool_idle(pool()), timeout=20)
        check(bool(ok), "reset 后进程池未清空", pool())
        r = ev("print('after-reset')")
        check(r.get("ok") is True and "after-reset" in r.get("output", ""), "reset 后会话应能正常重建", r)


def t_trigger_reject_when_full():
    with running_scripts(5) as files:
        _check_trigger_rejected(files[0])


def _check_trigger_rejected(script):
    tid = None
    try:
        t = device.call("trigger_add", script=script, type="interval", value="3600", timeout=30)
        check(t.get("ok") is True, "trigger_add 失败", t)
        tid = (t.get("trigger") or {}).get("id")
        check(bool(tid), "trigger_add 未返回 id", t)
        r = device.call("trigger_run", id=tid, timeout=30)
        check(r.get("ok") is False, "池满时 trigger_run 应返回失败", r)
        check("进程池已满" in r.get("error", ""), "池满错误信息不正确", r)
    finally:
        if tid:
            try:
                device.call("trigger_remove", id=tid, timeout=30)
            except Exception:
                pass


def _diag_slots():
    d = device.call("runtime_get_diagnostics", timeout=60).get("diagnostics") or {}
    return {s.get("name"): s for s in (d.get("slots") or [])}


def t_reject_keeps_conflicting_task():
    """池满时重复提交同一脚本：被拒，但同路径的旧任务必须继续跑（不能被悄悄停掉）。"""
    with running_scripts(5) as files:
        before = {n: s.get("taskId") for n, s in _diag_slots().items() if not s.get("reserved")}
        check(len(before) == 5, "应有 5 个通用槽", before)

        r = device.call("python_run", path=files[0], timeout=30)
        check(r.get("ok") is False, "池满时重复提交应被拒", r)
        err = str(r.get("error", ""))
        check("BUSY" in err or "进程池已满" in err, "拒绝原因应为 BUSY", r)

        time.sleep(2)
        after = {n: s.get("taskId") for n, s in _diag_slots().items() if not s.get("reserved")}
        check(after == before, "被拒后原有 5 个任务不应被停掉或换人", {"before": before, "after": after})
        check(pool().get("running") == 5, "被拒后通用槽应仍被 5 个任务占着", pool())


def t_runtime_tools_snapshot():
    reset()
    d = device.call("runtime_get_diagnostics", timeout=60)
    check(d.get("ok") is True, "runtime_get_diagnostics 失败", d)
    diag = d.get("diagnostics") or {}
    slots = diag.get("slots") or []
    check(len(slots) == 6, "应有 6 个槽位", diag)
    check(any(s.get("name") == ":script_6" and s.get("reserved") for s in slots),
          "第 6 槽应标记为会话保留", diag)
    check(isinstance(diag.get("queue"), list) and diag.get("queue") == [], "空闲时队列应为空", diag)
    check(len(d.get("processes") or []) >= 1, "应至少列出本进程", d)
    check(d.get("totalPssKb", 0) > 0, "总 PSS 应大于 0", d)

    t = device.call("runtime_list_tasks", timeout=60)
    check(t.get("ok") is True and isinstance(t.get("tasks"), list), "runtime_list_tasks 失败", t)
    check("max_queue" in t and "queued" in t, "runtime_list_tasks 缺少队列字段", t)

    procs = device.call("runtime_list_processes", timeout=60)
    check(procs.get("ok") is True and len(procs.get("processes") or []) >= 1,
          "runtime_list_processes 失败", procs)
    check(any(p.get("self") is True for p in procs.get("processes") or []), "应标记本进程", procs)

    mem = device.call("runtime_get_memory", timeout=60)
    check(mem.get("ok") is True and mem.get("totalPssKb", 0) > 0, "runtime_get_memory 失败", mem)
    for snapshot in (mem, d):
        rows = snapshot["processes"]
        check(sum(max(0, p["pssKb"]) for p in rows) == snapshot["totalPssKb"],
              "进程 PSS 合计不一致", rows)
        main = next(p for p in rows if p["self"])
        check(main["threads"] > 0 and main["fds"] > 0, "主进程资源计数异常", main)
        check(all(main[k] >= 0 for k in ("javaHeapKb", "nativeHeapKb", "graphicsKb")),
              "主进程内存摘要缺失", main)
        system = snapshot["systemMemory"]
        check(system["availableKb"] >= 0 and system["thresholdKb"] > 0
              and isinstance(system["lowMemory"], bool), "系统内存状态异常", system)
    check(all("pssKb" not in p and "fds" not in p for p in procs["processes"]),
          "进程列表不应触发内存采样", procs)


def t_runtime_cancel_running():
    reset()
    marker = SLEEP_SCRIPT + ".ready"
    device.rmrf(marker)
    script = "import time\nwith open(%r, 'w') as f: \n    f.write('started')\ntime.sleep(30)\n" % marker
    compile(script, SLEEP_SCRIPT, "exec")
    device.write_file(SLEEP_SCRIPT, script)
    try:
        r = device.call("python_run", path=SLEEP_SCRIPT, timeout=30)
        check(r.get("ok") is True, "python_run 失败", r)
        sid = r.get("scriptId")
        check(bool(sid), "python_run 未返回 scriptId", r)
        ok = wait_until(lambda: (device.read_text(marker) or "").strip() == "started" and any(
            t.get("id") == sid and t.get("state") == "RUNNING"
            for t in device.call("runtime_list_tasks", limit=1, timeout=30).get("tasks") or []), timeout=15)
        check(bool(ok), "任务应出现在 runtime_list_tasks 中", device.call("runtime_list_tasks", timeout=30))
        c = device.call("runtime_cancel", script_id=sid, timeout=30)
        check(c.get("ok") is True and c.get("stopRequested") is True, "runtime_cancel 失败", c)
        ok = wait_until(lambda: any(
            t.get("id") == sid and t.get("state") == "CANCELLED"
            for t in device.call("runtime_list_tasks", timeout=30).get("tasks") or []), timeout=20)
        check(bool(ok), "取消后任务应进入终态", device.call("runtime_list_tasks", timeout=30))
        check(bool(wait_until(lambda: pool_idle(pool()), timeout=15)), "取消后槽位未释放", pool())
    finally:
        device.rmrf(marker)
        device.rmrf(SLEEP_SCRIPT)
        reset()


def t_cancel_frozen_process():
    reset()
    # 只暂停本次新建的独立脚本进程，模拟 Binder 线程也不响应的情况。
    script = """import os, signal, time
with open('/proc/self/cmdline', 'rb') as f:
    process = f.read().split(b'\\0')[0]
if not process.startswith(b'com.wumin.wuminpy:script_'):
    raise RuntimeError('not a script process')
os.kill(os.getpid(), signal.SIGSTOP)
# 系统可能先向其他线程派发进程信号。避免脚本线程在全进程暂停前正常返回。
time.sleep(30)
"""
    device.write_file(SLEEP_SCRIPT, script)
    try:
        sid = device.call("python_run", path=SLEEP_SCRIPT, timeout=30)["scriptId"]

        def slot():
            return next((s for s in pool()["slots_detail"] if s.get("taskId") == sid), {})

        def frozen():
            current = slot()
            if current.get("state") != "RUNNING":
                return False
            name = "com.wumin.wuminpy" + current["name"]
            processes = subprocess.check_output(
                ["adb", "shell", "ps", "-A", "-o", "S,NAME"], timeout=3, text=True)
            return any(line.split() == ["T", name] for line in processes.splitlines())

        check(wait_until(frozen, timeout=10), "脚本未进入暂停状态", sid)
        sample = device.call("runtime_get_resources", task_id=sid, timeout=2)
        check(sample.get("available") is False and sample.get("reason") == "timeout",
              "暂停时应报告采样超时", sample)
        start = time.monotonic()
        for attempt in range(2):
            result = device.call("runtime_cancel", script_id=sid, timeout=2)
            check(result.get("stopRequested"), "取消请求未受理", result)
            current = slot()
            check(current.get("state") == "STOPPING", "暂停的进程被提前释放", current)
            if attempt == 0:
                print("  cancel returned in %.0fms" % ((time.monotonic() - start) * 1000))
                first = current["stoppedAtMs"]
                time.sleep(0.15)
            else:
                check(current["stoppedAtMs"] == first, "重复取消刷新了停止时间", current)
        other = ev("print('other-slot-ok')")
        check(other.get("ok") and "other-slot-ok" in other.get("output", "")
              and slot().get("state") == "STOPPING", "其他槽位受到阻塞", other)
        device.call("python_session", action="stop", timeout=5)
        check(wait_until(lambda: pool_idle(pool()), timeout=12, interval=0.2),
              "无响应的子进程未回收", sid)
        task = next(t for t in device.call("runtime_list_tasks")["tasks"] if t["id"] == sid)
        check(task["state"] == "CANCELLED", "无响应任务终态错误", task)
        print("  frozen process reclaimed in %.2fs" % (time.monotonic() - start))
    finally:
        reset()
        device.rmrf(SLEEP_SCRIPT)


def t_cancel_session_restarts_cleanly():
    reset()
    try:
        check(ev("session_marker = 123").get("ok"), "启动会话失败")
        slot = next(item for item in pool()["slots_detail"] if item.get("reserved"))
        check(slot["state"] == "RUNNING" and slot.get("taskId"), "会话未运行", slot)
        cancel = device.call("runtime_cancel", script_id=slot["taskId"], timeout=30)
        check(cancel.get("ok"), "取消会话失败", cancel)
        check(wait_until(lambda: pool_idle(pool())), "取消会话后槽位未释放", pool())
        status = device.call("python_session", action="status").get("status", {})
        check(status.get("running") is False and status.get("port") == -1, "残留会话", status)
        fresh = ev("print('session_marker' in globals())")
        check(fresh.get("ok") and "False" in fresh.get("output", ""), "会话未重建", fresh)
    finally:
        reset()

def t_cancel_at_submission():
    reset()
    device.write_file(SLEEP_SCRIPT, "import time\ntime.sleep(30)\n")
    try:
        for trial in range(3):
            reply = device.call("python_run", path=SLEEP_SCRIPT)
            check(reply.get("ok"), "提交失败", reply)
            sid = reply["scriptId"]
            cancel = device.call("runtime_cancel", script_id=sid)
            check(cancel.get("ok"), "提交后立即取消失败", cancel)
            check(wait_until(lambda: pool_idle(pool()), timeout=12), "早期取消泄漏", pool())
            record = next(item for item in pool()["tasks"] if item["id"] == sid)
            check(record["state"] == "CANCELLED", "取消后任务仍在运行或异常结束", record)
    finally:
        device.rmrf(SLEEP_SCRIPT)
        reset()


def t_reset_then_submit():
    reset()
    marker = SLEEP_SCRIPT + ".completed"
    successor = SLEEP_SCRIPT + ".next.py"
    device.write_file(SLEEP_SCRIPT, "import time\ntime.sleep(30)\n")
    device.write_file(successor, "with open(%r, 'a') as f: \n    f.write('done\\n')\n" % marker)
    try:
        for trial in range(3):
            device.rmrf(marker)
            first = device.call("python_run", path=SLEEP_SCRIPT)
            check(first.get("ok"), "前置任务未提交", first)
            if trial:
                check(wait_until(lambda: any(
                    item.get("taskId") == first["scriptId"] and item["state"] == "RUNNING"
                    for item in pool()["slots_detail"])), "前置任务未激活", pool())
            result = device.call("script_pool", action="reset")
            check(result.get("ok"), "重置失败", result)
            second = device.call("python_run", path=successor)
            if not second.get("ok"):
                check("BUSY" in second.get("error", ""), "重置期间拒绝原因错误", second)
                check(wait_until(lambda: pool_idle(pool())), "重置没有结束", pool())
                second = device.call("python_run", path=successor)
            check(second.get("ok"), "后继任务未提交", second)
            check(wait_until(lambda: pool_idle(pool())), "后继任务卡住", pool())
            records = {item["id"]: item["state"] for item in pool()["tasks"]}
            check(records.get(first["scriptId"]) == "CANCELLED", "重置未取消旧任务", records)
            check(records.get(second["scriptId"]) == "FINISHED", "重置误伤后继任务", records)
            check((device.read_text(marker) or "").strip() == "done", "后继脚本执行次数错误")
    finally:
        for path in (marker, successor, SLEEP_SCRIPT):
            device.rmrf(path)
        reset()


def t_task_resources():
    reset()
    marker = SLEEP_SCRIPT + ".resources"
    code = """import builtins, threading
from wumin.util import resources, shared_buffer
from wumin.bridge import JavaClass
marker = %r
def record(value):
    with open(marker, 'a') as f:
        f.write(value + '\\n')
class Handle:
    def close(self):
        record('closed')
def broken():
    raise ValueError('intentional cleanup error')
def java_call():
    record(str(JavaClass('java.lang.Math').max(3, 7)))
resources.manage(Handle())
undo = resources.on_exit(record, 'removed')
if not undo() or undo():
    raise RuntimeError('bad unregister')
resources.on_exit(broken)
worker = threading.Thread(target=resources.on_exit, args=(java_call,))
worker.start()
worker.join()
builtins._held = shared_buffer.create(1024)
record(builtins._held.path)
""" % marker
    try:
        for expected, tail in [
            ("FINISHED", "pass"),
            ("FAILED", "raise ValueError('intentional task error')"),
            ("CANCELLED", "while True: pass"),
        ]:
            device.rmrf(marker)
            device.write_file(SLEEP_SCRIPT, code + tail + "\n")
            sid = device.call("python_run", path=SLEEP_SCRIPT)["scriptId"]
            check(wait_until(lambda: device.exists(marker), timeout=8), "资源登记失败", sid)
            if expected == "CANCELLED":
                check(device.call("runtime_cancel", script_id=sid).get("ok"), "取消失败", sid)
            check(wait_until(lambda: pool_idle(pool())), "槽位未释放", sid)
            task = next(t for t in pool()["tasks"] if t["id"] == sid)
            check(task["state"] == expected, "脚本终态错误，应为 " + expected, task)
            lines = (device.read_text(marker) or "").strip().splitlines()
            check(lines[1:] == ["7", "closed"], "回调顺序、次数或异常隔离错误", lines)
            check(not device.exists(lines[0]), "共享缓冲区文件未清理", lines[0])
    finally:
        reset()
        device.rmrf(marker)
        device.rmrf(SLEEP_SCRIPT)


def t_session_resources():
    reset()
    marker = SLEEP_SCRIPT + ".session"
    try:
        first = ev("from wumin.util.resources import manage\n"
                   "handle = manage(open(%r, 'w'))\nhandle.write('first')" % marker)
        check(first.get("ok"), "会话资源登记失败", first)
        second = ev("handle.write('-second')\nprint(handle.closed)")
        check(second.get("ok") and "False" in second.get("output", ""), "会话资源提前关闭", second)
        device.call("python_session", action="stop", timeout=10)
        check(wait_until(lambda: pool_idle(pool())), "会话未退出")
        check((device.read_text(marker) or "").strip() == "first-second", "会话结束时未关闭文件")
    finally:
        reset()
        device.rmrf(marker)


def t_auto_resources():
    reset()
    marker = SLEEP_SCRIPT + ".auto"
    code = """import wumin.auto.events as events
from wumin.plugin import async_api
from wumin.plugin.hot_reload import HotReloadManager

marker = %r
def record(name):
    with open(marker, 'a') as f:
        f.write(name + '\\n')

mgr = HotReloadManager()
_orig_stop = mgr.stop_watch
def _stop():
    record('hot')
    _orig_stop()
mgr.stop_watch = _stop
mgr.start_watch()

_orig_shutdown = events._shutdown_thread
def _ev_shutdown(clear=False):
    record('events')
    _orig_shutdown(clear)
events._shutdown_thread = _ev_shutdown
events.on('click', lambda e: None)

_orig_loop_shutdown = async_api._shutdown_loop
def _loop_shutdown():
    record('loop')
    _orig_loop_shutdown()
async_api._shutdown_loop = _loop_shutdown
async_api._ensure_loop()

events.stop()
print('ready')
""" % marker
    try:
        reply = ev(code)
        check(reply.get("ok") and "ready" in reply.get("output", ""), "自动纳管资源启动失败", reply)
        device.call("python_session", action="stop", timeout=10)
        check(wait_until(lambda: pool_idle(pool())), "会话未退出")
        lines = (device.read_text(marker) or "").strip().splitlines()
        # events.stop() 手动停止（写入 events 并撤销登记），其余在会话退出时按登记逆序清理。
        check(lines == ["events", "loop", "hot"], "自动清理顺序或次数错误", lines)
    finally:
        reset()
        device.rmrf(marker)


def t_receiver_register():
    reset()
    marker = SLEEP_SCRIPT + ".receiver"
    action = "com.wumin.test.AUTO_RECEIVER"
    code = """import time, threading
import wumin.proxy as proxies
from wumin.util import android, resources

marker, action = %r, %r
ctx = android.context(prefer_activity=False)
sid = proxies._get_script_id()
def counts():
    return (len(resources._callbacks), len(proxies._script_proxies.get(sid, {})),
            len(proxies._script_java_to_py.get(sid, {})))

def record(value):
    with open(marker, 'a') as f:
        f.write(value + '\\n')

class Broken:
    def registerReceiver(self, *args):
        raise ValueError('injected failure')

baseline = counts()
try:
    android.register_receiver(lambda i: None, action, context=Broken())
except ValueError as exc:
    if str(exc) != 'injected failure':
        raise
else:
    raise AssertionError('registration unexpectedly succeeded')
if counts() != baseline:
    raise AssertionError(('failed registration leaked', baseline, counts()))

hits = []
ready = threading.Event()
def on_intent(intent):
    hits.append(str(intent.getAction()))
    ready.set()

undo = android.register_receiver(on_intent, action, context=ctx)
def send_action():
    intent = android.Intent(action)
    intent.setPackage(ctx.getPackageName())
    ctx.sendBroadcast(intent)
send_action()
if not ready.wait(5):
    raise AssertionError('no broadcast received')
if undo() is not True or undo() is not False:
    raise AssertionError('unregister must succeed exactly once')
send_action()
time.sleep(0.6)
if hits != [action]:
    raise AssertionError(hits)
for i in range(10):
    undo = android.register_receiver(on_intent, action, context=ctx)
    if not undo():
        raise AssertionError('manual unregister failed')
if counts() != baseline:
    raise AssertionError(('manual unregister leaked', baseline, counts()))

class CountingContext:
    def registerReceiver(self, *args):
        self.handle = args[0].__proxy__.ref
        return ctx.registerReceiver(*args)
    def unregisterReceiver(self, receiver):
        ctx.unregisterReceiver(receiver)
        record('unregistered')

owner = CountingContext()
def check_exit():
    record('released' if owner.handle.handle == 0 and counts() == baseline else 'leaked')
resources.on_exit(check_exit)
android.register_receiver(on_intent, action, context=owner)
print('RECEIVER_OK')
""" % (marker, action)
    try:
        reply = ev(code)
        check(reply.get("ok") and "RECEIVER_OK" in reply.get("output", "").splitlines(),
              "广播注册、回调、主动注销或失败回滚异常", reply)
        device.call("python_session", action="stop", timeout=10)
        check(wait_until(lambda: pool_idle(pool())), "广播测试会话未退出")
        lines = (device.read_text(marker) or "").strip().splitlines()
        check(lines == ["unregistered", "released"], "退出未正确注销或释放代理", lines)
    finally:
        reset()
        device.rmrf(marker)


def t_resource_exit_race():
    reset()
    marker = SLEEP_SCRIPT + ".race"
    code = """import threading
from wumin.util import resources, android
from wumin.plugin.hot_reload import HotReloadManager
from wumin.plugin import async_api
from wumin.auto import events
import wumin.proxy as proxies

marker = %r
started, resume = threading.Event(), threading.Event()
def record(value):
    with open(marker, 'a') as f:
        f.write(value + '\\n')

class Blocked:
    def registerReceiver(self, receiver, *args):
        self.handle = receiver.__proxy__.ref
        started.set()
        if not resume.wait(8):
            raise AssertionError('missing shutdown')
    def unregisterReceiver(self, receiver):
        record('rolled back')

ctx = Blocked()
def worker():
    try:
        android.register_receiver(lambda i: None, 'com.wumin.test.EXIT_RACE', context=ctx)
    except RuntimeError:
        if not ctx.handle.handle and proxies.get_py_obj_by_java_ref(ctx.handle) is None:
            record('released')

thread = threading.Thread(target=worker)
cancel = resources.on_exit(record, 'should never run')
def finish():
    if cancel():
        record('revoked')
    resume.set()
    thread.join(3)
    if thread.is_alive():
        record('stuck')
    manager = HotReloadManager()
    for start in (manager.start_watch, async_api._ensure_loop,
                  lambda: events.on('key', lambda e: None),
                  lambda: android.register_receiver(lambda i: None, 'com.wumin.test.LATE')):
        try:
            start()
        except RuntimeError as exc:
            if 'closing' in str(exc):
                continue
        record('accepted late resource')
    if not manager._running and not events.getEventCount('key') and async_api._async_loop is None:
        record('clean')
resources.on_exit(finish)
thread.start()
if not started.wait(3):
    raise AssertionError('registration did not start')
print('RACE_READY')
""" % marker
    try:
        reply = ev(code)
        check(reply.get("ok") and "RACE_READY" in reply.get("output", "").splitlines(),
              "并发注册未就绪", reply)
        device.call("python_session", action="stop", timeout=12)
        check(wait_until(lambda: pool_idle(pool())), "并发注册测试会话未退出")
        lines = (device.read_text(marker) or "").strip().splitlines()
        check(lines == ["revoked", "rolled back", "released", "clean"], "退出时资源回滚异常", lines)
    finally:
        reset()
        device.rmrf(marker)


def t_resource_failures():
    reset()
    try:
        with open(os.path.join(HERE, "resource_failures.py"), encoding="utf-8") as source:
            reply = ev(source.read())
        check(reply.get("ok") and "RESOURCE_FAILURES_OK" in reply.get("output", "").splitlines(),
              "启动失败回滚、SSE 或一次性 UI 代理异常", reply)
    finally:
        reset()


def task_by_id(sid):
    return next((t for t in pool()["tasks"] if t["id"] == sid), {})


def t_dedicated_ui():
    reset()
    ui = SLEEP_SCRIPT + ".ui.py"
    marker = ui + ".log"
    code = """from wumin.util.resources import on_exit
from wumin.bridge import JavaClass
def record(line):
    with open(%r, 'a') as f:
        f.write(line + '\\n')
def cleanup():
    record('close-' + str(JavaClass('java.lang.Math').max(2, 9)))
on_exit(cleanup)
record('open')
""" % marker

    def run(path, tail=""):
        device.write_file(path, code + tail)
        return device.call("python_run", path=path)["scriptId"]

    def lines():
        return (device.read_text(marker) or "").strip().splitlines()

    def check_running(sid, role, count):
        check(wait_until(lambda: len(lines()) >= count, timeout=10), "UI 脚本未启动", task_by_id(sid))
        task = task_by_id(sid)
        check(task.get("type") == role and task.get("state") == "RUNNING", "UI 状态错误", task)
        procs = device.call("runtime_list_processes")["processes"]
        check(any(p["role"] == role and p["managed"] and p.get("slotTaskId") == sid for p in procs),
              "UI 进程和任务未关联", procs)
        check(pool_idle(pool()), "UI 占用了通用槽")

    def ended(sid, state):
        check(wait_until(lambda: task_by_id(sid).get("state") == state, timeout=12),
              "UI 终态错误，期望 " + state, task_by_id(sid))

    try:
        first = run(ui)
        check_running(first, "ui_script", 1)
        second = run(ui)
        ended(first, "CANCELLED")
        check_running(second, "ui_script", 3)
        check(lines() == ["open", "close-9", "open"], "切换时清理顺序错误", lines())
        check(device.call("runtime_cancel", script_id=second).get("ok"), "UI 取消失败")
        ended(second, "CANCELLED")
        third = run(ui, "raise ValueError('expected')\n")
        ended(third, "FAILED")
        fourth = run(ui, "while True: pass\n")
        check_running(fourth, "ui_script", 7)
        device.call("script_pool", action="reset")
        ended(fourth, "CANCELLED")
        check(lines() == ["open", "close-9"] * 4, "UI 清理次数错误", lines())
        # 只终止本用例创建的独立 UI 进程，验证 Binder 死亡检测以及下一次启动。
        crashed = run(ui, "import os\nos._exit(17)\n")
        ended(crashed, "CRASHED")
        recovered = run(ui, "from wumin import android_context\nandroid_context.finish()\n")
        ended(recovered, "FINISHED")
        check(lines()[-3:] == ["open", "open", "close-9"], "崩溃后新任务清理失败", lines())
    finally:
        reset()
        for path in (ui, marker):
            device.rmrf(path)


def t_cancel_at_vm_start():
    reset()
    marker = SLEEP_SCRIPT + ".started"
    try:
        device.write_file(SLEEP_SCRIPT, "open(%r, 'w').close()\nwhile True: pass\n" % marker)
        before_entry = 0
        for trial in range(5):
            device.rmrf(marker)
            sid = device.call("python_run", path=SLEEP_SCRIPT)["scriptId"]
            check(wait_until(lambda: task_by_id(sid).get("state") == "RUNNING", interval=0.005),
                  "脚本启动失败", task_by_id(sid))
            check(device.call("runtime_cancel", script_id=sid).get("ok"), "取消失败", sid)
            check(wait_until(lambda: pool_idle(pool()), timeout=6, interval=0.1), "启动取消未释放", sid)
            check(task_by_id(sid).get("state") == "CANCELLED", "取消后状态不符", task_by_id(sid))
            if not device.exists(marker):
                before_entry += 1
        print("  cancellation before script entry: %d/5" % before_entry)
    finally:
        reset()
        device.rmrf(marker)
        device.rmrf(SLEEP_SCRIPT)


def t_terminal_exec_compat():
    """targetSdk 29+ 下私有目录 ELF 不能直接 exec：终端应经 linker64 启动且无 getcwd 报错。"""
    reset()
    r = device.call("shell_exec", cmd=(
        "echo SHELL_OK; "
        "echo PWD=$PWD; "
        "awk 'BEGIN{print 1+1}'; "
        "busybox | head -n 1; "
        "bash --version | head -n 1"), timeout_ms=25000)
    out = r.get("output") or ""
    check(r.get("ok") and not r.get("timeout"), "shell_exec 应成功", r)
    check("SHELL_OK" in out and "2" in out, "bash/awk 应能运行", out)
    check("BusyBox" in out and "GNU bash" in out, "busybox 与 bash 应能运行", out)
    check("Permission denied" not in out and "getcwd" not in out,
          "不应出现 exec/getcwd 权限报错", out)
    r = device.call("term_start", cwd="", timeout_ms=20000)
    check(r.get("ok"), "term_start 应成功", r)
    sid = r.get("session")
    try:
        device.call("term_write", session=sid,
                    input="echo TERM_OK; awk 'BEGIN{print 2+3}'; pwd\n", timeout_ms=10000)
        time.sleep(1.5)
        out = str(device.call("term_read", session=sid, wait_ms=1500, max_chars=3000,
                              timeout_ms=15000))
        check("TERM_OK" in out and "5" in out, "PTY 终端应能运行 bash/awk", out)
        check("Permission denied" not in out and "getcwd" not in out,
              "PTY 终端不应有权限/getcwd 报错", out)
    finally:
        device.call("term_close", session=sid, timeout_ms=10000)


def t_python_private_so():
    """targetSdk 29+ 下 Python 仍可 dlopen 应用私有目录的 .so（ctypes）。"""
    reset()
    code = (
        "import ctypes, glob, os, sysconfig\n"
        "files = os.path.dirname(os.path.dirname(sysconfig.get_config_var('BINDIR')))\n"
        "libdir = os.path.join(files, 'usr', 'lib')\n"
        "names = ['libz.so.1', 'libtalloc.so.2', 'libandroid-shmem.so', 'libsqlite3.so']\n"
        "cands = [os.path.join(libdir, n) for n in names]\n"
        "cands += sorted(glob.glob(os.path.join(libdir, 'python3.14', 'lib-dynload', '_json*.so')))\n"
        "loaded = []\n"
        "for p in cands:\n"
        "    if os.path.isfile(p):\n"
        "        ctypes.CDLL(p)\n"
        "        loaded.append(os.path.basename(p))\n"
        "assert loaded, 'no private .so found'\n"
        "print('SO_OK', ','.join(loaded))\n")
    r = ev(code, timeout_ms=30000)
    out = r.get("output") or ""
    check(r.get("ok") and "SO_OK" in out, "Python 应能加载私有目录 .so", r)


def t_java_import_hook():
    """导入钩子返回真实 Java 类：静态方法、构造、isinstance、点号内部类都可用。"""
    reset()
    code = (
        "from java.lang import Math, StringBuilder, System, Runnable\n"
        "from android.os import Build\n"
        "from android.os.Build import VERSION\n"
        "from wumin.bridge import JavaClass\n"
        "from wumin.proxy import JavaProxyMeta\n"
        "assert Math.max(2, 7) == 7\n"
        "assert System.currentTimeMillis() > 0\n"
        "sb = StringBuilder('ab')\n"
        "sb.append('c')\n"
        "assert sb.toString() == 'abc', sb.toString()\n"
        "assert isinstance(sb, StringBuilder)\n"
        "assert isinstance(sb, JavaClass('java.lang.StringBuilder'))\n"
        "assert Build.VERSION.SDK_INT == VERSION.SDK_INT > 0\n"
        "assert VERSION is JavaClass('android.os.Build.VERSION')\n"
        "assert VERSION is JavaClass('android.os.Build$VERSION')\n"
        "class R(Runnable, metaclass=JavaProxyMeta):\n"
        "    def run(self):\n"
        "        pass\n"
        "r = R()\n"
        "assert r is not None\n"
        "print('IMPORT_HOOK_OK')\n")
    r = ev(code, timeout_ms=30000)
    out = r.get("output") or ""
    check(r.get("ok") and "IMPORT_HOOK_OK" in out, "Java 导入钩子应支持实例/内部类", r)


CASES = [
    ("terminal_exec_compat", t_terminal_exec_compat),
    ("python_private_so", t_python_private_so),
    ("java_import_hook", t_java_import_hook),
    ("cancel_at_vm_start", t_cancel_at_vm_start),
    ("dedicated_ui", t_dedicated_ui),
    ("session_interrupt_keeps_globals", t_session_interrupt_keeps_globals),
    ("session_worker_failure", t_session_worker_failure),
    ("blocking_timeout_partial_and_reset", t_blocking_timeout_partial_and_reset),
    ("session_stop_releases_slot", t_session_stop_releases_slot),
    ("pool_reset_clears_running", t_pool_reset_clears_running),
    ("trigger_reject_when_full", t_trigger_reject_when_full),
    ("runtime_tools_snapshot", t_runtime_tools_snapshot),
    ("runtime_cancel_running", t_runtime_cancel_running),
    ("cancel_frozen_process", t_cancel_frozen_process),
    ("cancel_session_restarts_cleanly", t_cancel_session_restarts_cleanly),
    ("cancel_at_submission", t_cancel_at_submission),
    ("reset_then_submit", t_reset_then_submit),
    ("reject_keeps_conflicting_task", t_reject_keeps_conflicting_task),
    ("task_resources", t_task_resources),
    ("session_resources", t_session_resources),
    ("auto_resources", t_auto_resources),
    ("receiver_register", t_receiver_register),
    ("resource_exit_race", t_resource_exit_race),
    ("resource_failures", t_resource_failures),
]


def main():
    try:
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    except Exception:
        pass
    passed = []
    failed = []
    for name, fn in CASES:
        started = time.time()
        try:
            fn()
            passed.append(name)
            print("PASS %-36s %.1fs" % (name, time.time() - started), flush=True)
        except Exception as exc:  # noqa: BLE001
            failed.append({"name": name, "err": str(exc)})
            print("FAIL %-36s %s" % (name, exc), flush=True)
    try:
        device.rmrf(SLEEP_SCRIPT)
    except Exception:
        pass
    report = {
        "run_id": time.strftime("%Y%m%d-%H%M%S"),
        "passed": passed,
        "failed": failed,
        "fingerprint": device.fingerprint(),
    }
    out = os.path.join(tempfile.gettempdir(), "wumin_runtime_%s.json" % report["run_id"])
    try:
        with open(out, "w", encoding="utf-8") as f:
            json.dump(report, f, ensure_ascii=False, indent=2)
        print("report: " + out)
    except OSError:
        pass
    print("---- %d passed, %d failed ----" % (len(passed), len(failed)))
    return 0 if not failed else 1


if __name__ == "__main__":
    sys.exit(main())
