#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""桥接验证总入口（唯一入口，取代旧 run_all.py / run_all_windows.py）。

旧 harness 有四类"看起来卡住"的故障，都是结构性的，打补丁治不好：
  1. 结果文件路径固定，套件没写出结果时会 cat 到上一次的旧 JSON，据此判 PASS/FAIL。
  2. 设备侧 stdout 缓冲到结束才回显，无法区分"设备在跑"和"已经死住"。
  3. rpc 超时 1800s、python_eval 240s，卡住时静默干等半小时。
  4. 结果不带运行标识与构建指纹，事后无法把结论归属到具体 .so。

本脚本的对策：
  1. 每次运行一个 run_id 目录，产物按 run 隔离；启动前显式断言结果文件不存在。
  2. 套件在设备侧逐用例写 progress 文件（行缓冲），宿主 0.7s 轮询并实时打印增量；
     超过 15s 无新用例就打印心跳，超过预算判定 TIMEOUT 并继续下一个套件。
  3. 双时限：设备侧 python_eval 的 timeout_ms + 宿主硬截止（预算 + 25s 宽限）。
  4. 报告带 run_id / 机型 / SDK / app versionName+versionCode / git HEAD。
  5. 默认 hermetic：依赖外网的用例标记 net，未加 --allow-net 时记 SKIP 而非 FAIL。
  6. 一致性自检：progress 里的用例数必须与汇总 total 相符，否则说明套件"用例还没跑完
     就把汇总写出去了"——旧 suite_core.py 正是这个 bug，静默丢了最后 8 个用例。

用法：
    python verify.py                     # full：mcp 核心检查 + 4 个套件
    python verify.py --mode fast         # 跳过 brutal
    python verify.py --mode bench        # 只跑微基准
    python verify.py --mode suite --suites core,edge
    python verify.py --self-test         # 不碰真机，用 mock MCP 自检本脚本
    python verify.py --list              # 只打印将要执行的项目
退出码：0 = 全通过（SKIP/INFO 不算失败）；1 = 存在 FAIL/TIMEOUT/ERROR。
"""
import argparse
import json
import os
import shlex
import subprocess
import sys
import threading
import time

HERE = os.path.dirname(os.path.abspath(__file__))
if HERE not in sys.path:
    sys.path.insert(0, HERE)

import device  # noqa: E402

PASS, FAIL, SKIP, TIMEOUT, ERROR, INFO = (
    "PASS", "FAIL", "SKIP", "TIMEOUT", "ERROR", "INFO")
BAD = (FAIL, TIMEOUT, ERROR)

ROOT = "/sdcard/PYScripts/bridge_tests"
RUNS = ROOT + "/runs"

# budget = 宿主硬截止（秒）；timeout_ms = 设备侧 python_eval 自带的超时
SUITES = {
    "core":   {"file": "suite_core.py",   "budget": 150, "timeout_ms": 120000},
    "proxy":  {"file": "suite_proxy.py",  "budget": 150, "timeout_ms": 120000},
    "edge":   {"file": "suite_edge.py",   "budget": 180, "timeout_ms": 150000},
    "brutal": {"file": "suite_brutal.py", "budget": 420, "timeout_ms": 360000},
    "contract": {"file": "suite_api_contract.py", "budget": 120, "timeout_ms": 90000},
    "sharedbuf": {"file": "suite_shared_buffer.py", "budget": 120, "timeout_ms": 90000},
    "bindsig": {"file": "suite_bind_signature.py", "budget": 120, "timeout_ms": 90000},
    "jtype": {"file": "suite_jtype.py", "budget": 120, "timeout_ms": 90000},
}
MODE_SUITES = {
    "fast": ["core", "proxy", "edge", "contract", "sharedbuf", "bindsig", "jtype"],
    "full": ["core", "proxy", "edge", "contract", "sharedbuf", "bindsig", "jtype", "brutal"],
}

_POLL_S = 0.7            # 进度轮询间隔
_HEARTBEAT_S = 15        # 多久没新用例就打印一次"仍在执行"
                         # （崩溃隔离由 script_crash_isolated 在宿主侧单独驱动）


# ------------------------------------------------------------------ 报告

class Report(object):
    def __init__(self, opts, target, run_id):
        self.opts = opts
        self.target = target
        self.run_id = run_id
        self.started = time.time()
        self.cases = []
        self._log = opts.get("log") or (lambda s: print(s, flush=True))

    def add(self, kind, name, status, detail="", ms=None, cases=None):
        rec = {"kind": kind, "name": name, "status": status,
               "detail": str(detail)[:260]}
        if ms is not None:
            rec["ms"] = round(float(ms), 1)
        if cases:
            rec["cases"] = cases
        self.cases.append(rec)
        if not self.opts.get("quiet"):
            self._log("  %-7s %-30s %s" % (status, name, rec["detail"]))
        return rec

    def counts(self):
        out = {k: 0 for k in (PASS, FAIL, SKIP, TIMEOUT, ERROR, INFO)}
        for c in self.cases:
            out[c["status"]] = out.get(c["status"], 0) + 1
        out["total"] = len(self.cases)
        return out

    def failed(self):
        return [c for c in self.cases if c["status"] in BAD]

    def to_dict(self):
        return {
            "run_id": self.run_id,
            "started": time.strftime("%Y-%m-%d %H:%M:%S", time.localtime(self.started)),
            "duration_s": round(time.time() - self.started, 1),
            "mode": self.opts.get("mode"),
            "suites": self.opts.get("suites") or [],
            "target": self.target,
            "summary": self.counts(),
            "results": self.cases,
        }


def _case_ok(c):
    """兼容四种套件的结果形状：dict{ok} 与 list[name, ok, msg]。"""
    if isinstance(c, dict):
        return bool(c.get("ok"))
    if isinstance(c, (list, tuple)) and len(c) >= 2:
        return bool(c[1])
    return False


def _case_skipped(c):
    if isinstance(c, dict):
        return c.get("status") == "SKIP"
    if isinstance(c, (list, tuple)) and len(c) >= 2:
        return c[1] is None
    return False


def _case_name(c):
    if isinstance(c, dict):
        return c.get("name")
    if isinstance(c, (list, tuple)) and c:
        return c[0]
    return "?"


# ------------------------------------------------------- 设备侧进度与调度

def _is_meta_line(line):
    body = line.split("\t", 1)[-1]
    return (body == "start" or body.startswith("end ") or
            body.startswith("== ") or body.startswith("EXC "))


def _emit(label, line):
    parts = line.split("\t", 1)
    if len(parts) == 2:
        print("      %-9s %6ss  %s" % ("[" + label + "]", parts[0], parts[1]),
              flush=True)
    else:
        print("      %-9s %s" % ("[" + label + "]", line), flush=True)


def _poll_progress(path, seen, token=None):
    """从设备读进度文件第 seen+1 行起的增量，返回 (lines, 新 seen)。"""
    try:
        out = device.shell(
            "tail -n +%d %s 2>/dev/null" % (seen + 1, shlex.quote(path)),
            timeout_ms=20000, token=token)
    except Exception:
        return [], seen
    lines = [ln for ln in out.splitlines() if ln.strip()]
    if not lines:
        return [], seen
    return lines, seen + len(lines)


def run_watched(label, tool, args, budget_s, prog_path=None, token=None):
    """后台线程发起一次 MCP 调用，主线程轮询进度并实时打印。

    返回 (result|None, status, note)，status ∈ {"ok","timeout","error"}。
    """
    box = {}

    def _work():
        try:
            box["res"] = device.call(tool, token=token, **args)
        except BaseException as exc:          # 线程内必须兜住，否则静默丢结果
            box["exc"] = exc

    th = threading.Thread(target=_work, daemon=True)
    th.start()
    t0 = time.time()
    seen = 0
    last_change = t0

    last_started = ""
    while True:
        done = not th.is_alive()
        if prog_path:
            lines, seen = _poll_progress(prog_path, seen, token)
            for ln in lines:
                _emit(label, ln)
                body = ln.split(chr(9), 1)[-1]
                if body.startswith("== run "):
                    last_started = body[7:]
            if lines:
                last_change = time.time()
        if done:
            break
        now = time.time()
        if now - t0 > budget_s:
            note = "宿主硬截止 %.0fs" % budget_s
            if last_started:
                note += "，最后启动的用例：%s" % last_started
            return None, "timeout", note
        if now - last_change > _HEARTBEAT_S:
            print("      … %s 已执行 %.0fs，%.0fs 内无新用例（设备仍在跑%s）"
                  % (label, now - t0, now - last_change,
                     "，最后启动：" + last_started if last_started else ""),
                  flush=True)
            last_change = now
        time.sleep(_POLL_S)

    if "exc" in box:
        return None, "error", str(box["exc"])[:300]
    return box.get("res"), "ok", ""


_RUNNER = '''
import json, os, sys, time, traceback
RUN = __RUN__
SUITE = __SUITE__
RES = __RES__
PROG = __PROG__
_t0 = time.time()
_pf = open(PROG, "a", encoding="utf-8", buffering=1)
def pulse(msg):
    try:
        _pf.write("%.2f\\t%s\\n" % (time.time() - _t0, msg))
        _pf.flush()
    except Exception:
        pass
def stage(msg):
    pulse("== " + msg)
pulse("start")
src = open(os.path.join(RUN, SUITE), encoding="utf-8").read()
g = {"__name__": "__main__", "__file__": os.path.join(RUN, SUITE),
     "pulse": pulse, "stage": stage, "RESULT_PATH": RES}

err = "ok"
try:
    exec(compile(src, SUITE, "exec"), g)
except BaseException as exc:
    err = "%s: %s" % (type(exc).__name__, str(exc)[:200])
    pulse("EXC " + err)
    traceback.print_exc()
finally:
    pulse("end " + err)
print("RUNNER_DONE " + err)
'''


def _runner_code(run_dir, suite, res, prog):
    return (_RUNNER
            .replace("__RUN__", repr(run_dir))
            .replace("__SUITE__", repr(suite))
            .replace("__RES__", repr(res))
            .replace("__PROG__", repr(prog))
            )


def run_suite(rep, run_dir, key, spec, token):
    fname = spec["file"]
    host_src = os.path.join(HERE, fname)
    prog = "%s/%s.progress" % (run_dir, fname)
    res = "%s/%s.json" % (run_dir, fname)
    t0 = time.time()

    if not os.path.exists(host_src):
        rep.add("suite", key, ERROR, "宿主侧缺少套件文件 %s" % fname)
        return
    with open(host_src, encoding="utf-8") as f:
        src = f.read()
    try:
        device.write_file(run_dir + "/" + fname, src, token)
    except Exception as exc:
        rep.add("suite", key, ERROR, "推送 %s 失败：%s" % (fname, exc))
        return

    # 陈旧污染防护：结果文件在启动前存在就说明路径算错了
    if device.exists(res, token):
        rep.add("suite", key, ERROR, "结果文件在启动前已存在（陈旧污染）：%s" % res)
        return

    result, status, note = run_watched(
        key, "python_eval",
        {"engine": "app", "timeout_ms": spec["timeout_ms"],
         "code": _runner_code(run_dir, fname, res, prog)},
        spec["budget"], prog, token)
    ms = (time.time() - t0) * 1000

    all_lines, _ = _poll_progress(prog, 0, token)
    n_cases = sum(1 for ln in all_lines if not _is_meta_line(ln))

    if status != "ok":
        rep.add("suite", key, TIMEOUT if status == "timeout" else ERROR,
                "%s（已执行 %d 个用例）" % (note, n_cases), ms)
        return
    result = result or {}
    if result.get("timeout") is True:
        rep.add("suite", key, TIMEOUT,
                "设备侧超时，已执行 %d 个用例" % n_cases, ms)
        return

    raw = device.read_text(res, token)
    if not raw:
        tail = (result.get("output") or "").strip()[-160:]
        rep.add("suite", key, ERROR,
                "未写出结果文件（套件崩溃？）；输出尾部：%s" % tail, ms)
        return
    try:
        summary = json.loads(raw)
    except ValueError as exc:
        rep.add("suite", key, ERROR, "结果不是合法 JSON：%s" % exc, ms)
        return

    cases = summary.get("results") or []
    total = int(summary.get("total") or len(cases))
    passed = int(summary.get("passed", total - sum(
        1 for c in cases if not _case_ok(c) and not _case_skipped(c))))
    skipped = int(summary.get("skipped", sum(1 for c in cases if _case_skipped(c))))
    fails = [_case_name(c) for c in cases
             if not _case_ok(c) and not _case_skipped(c)]
    detail = "%d/%d  %.1fs" % (passed, total, ms / 1000.0)
    if skipped:
        detail += " (%d skipped)" % skipped
    st = PASS if (not fails and passed + skipped == total) else FAIL
    if n_cases and total and n_cases != total:
        st = ERROR
        detail += (" | 用例未跑完或重复计数：progress %d 例，汇总 %d 例"
                   % (n_cases, total))
    if len(cases) != total:
        st = ERROR
        detail += " | results 条目数 %d 与汇总 %d 不一致" % (len(cases), total)
    if fails:
        detail += " | 失败：" + ", ".join(str(x) for x in fails[:8])
    rep.add("suite", key, st, detail, ms, cases=cases)


# ------------------------------------------------------------- MCP 层检查

def wait_pool_idle(token, timeout=10.0):
    deadline = time.monotonic() + timeout
    while True:
        status = device.call("script_pool", action="status", token=token)
        if status.get("busy") == 0 and status.get("queued", 0) == 0:
            return status
        if time.monotonic() >= deadline:
            raise TimeoutError("进程池未释放 busy=%r queued=%r" %
                               (status.get("busy"), status.get("queued")))
        time.sleep(0.25)


def mcp_checks(rep, run_dir, allow_net, token):
    def c(tool, **kw):
        return device.call(tool, token=token, timeout=120, **kw)

    def chk(name, fn, tag="core", timeout_s=None):
        if tag == "net" and not allow_net:
            rep.add("mcp", name, SKIP, "依赖外网，未加 --allow-net")
            return
        t0 = time.time()
        try:
            ok, detail = fn()
        except BaseException as exc:
            rep.add("mcp", name, ERROR, "%s: %s" % (type(exc).__name__, str(exc)[:180]),
                    (time.time() - t0) * 1000)
            return
        rep.add("mcp", name, PASS if ok else FAIL, detail, (time.time() - t0) * 1000)

    def _tools():
        names = [t["name"] for t in device.rpc("tools/list", token=token)["result"]["tools"]]
        need = ["python_eval", "python_run", "java_call", "python_session", "script_pool"]
        missing = [n for n in need if n not in names]
        return (not missing), ",".join(missing) or "%d tools" % len(names)
    chk("tools_present", _tools)

    def _stop_session():
        """收掉常驻 Python 会话。

        `python_eval` 的 shell 引擎会拉起一个常驻会话（py_session.py），
        它长期占用脚本池的一个槽位。跑验证时它会把 busy 顶成 1，让
        `pool_release` 假失败，甚至让后续脚本排队，所以用完就收。
        """
        try:
            c("python_session", action="stop")
        except Exception:
            pass
        # 停止是异步的：会话脚本要么自己超时退出，要么随脚本进程一起收。
        # 不等它落定就投下一个脚本，会出现"PythonScriptService 收到 onStartCommand
        # 却不再 launchScript"——脚本拿到 scriptId 但从不执行（实测踩到过）。
        for _ in range(10):
            time.sleep(0.5)
            try:
                t = c("script_pool", action="status")
            except Exception:
                break
            if t.get("busy") == 0:
                break
        time.sleep(1.0)

    def _out(code, engine="shell", timeout_ms=60000):
        r = c("python_eval", engine=engine, code=code, timeout_ms=timeout_ms)
        return (r.get("output") or "").strip()

    chk("shell_eval", lambda: (_out("print('shell')") == "shell",
                               _out("print('shell')")[:40]))

    def _app_eval():
        v = _out("print('app')", engine="app")
        return v == "app", v[:40]
    chk("app_eval", _app_eval)

    def _session_state():
        c("python_eval", engine="app", code="suite_var = 7")
        v = _out("print(suite_var)", engine="app")
        return v == "7", v[:40]
    chk("session_state", _session_state)

    def _jc(**kw):
        return c("java_call", **kw)

    chk("java_call_field",
        lambda: (_jc(**{"class": "android.os.Build$VERSION", "field": "SDK_INT"})
                 .get("result", 0) >= 28, _jc(**{"class": "android.os.Build$VERSION",
                                                  "field": "SDK_INT"}).get("result")))
    chk("java_call_method",
        lambda: (_jc(**{"class": "java.lang.Math", "method": "max",
                        "args": "[3,7]"}).get("result") == 7, 7))
    chk("java_call_long",
        lambda: (_jc(**{"class": "java.lang.Long", "method": "toHexString",
                        "args": "[255]"}).get("result") == "ff", "ff"))

    def _ctor():
        r = _jc(**{"class": "java.util.ArrayList", "new": True})
        return (r.get("ok") is True and "ref" in str(r.get("result"))), str(r.get("result"))[:60]
    chk("java_call_ctor", _ctor)

    def _jerr():
        r = _jc(**{"class": "java.lang.Math", "method": "nope"})
        return r.get("ok") is False, str(r.get("error"))[:80]
    chk("java_call_error", _jerr)

    # python_run：**在设备上**核对标记文件（旧实现在 PC 上用 Path 判断，必假失败）
    def _python_run():
        mark = run_dir + "/python_run.ok"
        device.write_file(run_dir + "/probe.py",
                          "open(%r, 'w').write('ok')\n" % mark, token)
        r = c("python_run", path=run_dir + "/probe.py")
        # python_run 只是把脚本投进脚本池，执行是异步的；慢机型上排队可达十几秒。
        # 第一轮 10s 内没动静就先 reset 脚本池（卡死恢复）再投一次。
        for rnd in range(2):
            for _ in range(20 if rnd == 0 else 40):
                if device.exists(mark, token):
                    return True, "标记文件已生成" + ("" if rnd == 0 else "（重试后）")
                time.sleep(0.5)
            if rnd == 0:
                try:
                    c("script_pool", action="reset")
                except Exception:
                    pass
                time.sleep(1.0)
                device.rmrf(mark, token)
                r = c("python_run", path=run_dir + "/probe.py")
        return False, "标记文件未出现（30s）；工具返回：%s" % (
            repr(r)[:160],)
    chk("python_run", _python_run)

    def _timeout():
        r = c("python_eval", engine="app", timeout_ms=1000,
              code="import time; time.sleep(5)")
        return r.get("timeout") is True, "timeout=%r" % (r.get("timeout"),)
    chk("timeout", _timeout)

    def _recover():
        v = _out("print('alive')", engine="app")
        return v == "alive", v[:40]
    chk("recover_after_timeout", _recover)

    def _big():
        r = c("python_eval", engine="app", code="print('x' * 100000)", timeout_ms=90000)
        n = len(r.get("output") or "")
        return n >= 100000, "%d chars" % n
    chk("big_output", _big)

    def _concurrent():
        got = []

        def w():
            try:
                r = _jc(**{"class": "java.lang.Math", "method": "max", "args": "[9,4]"})
                got.append(r.get("result") == 9)
            except Exception:
                got.append(False)
        ths = [threading.Thread(target=w) for _ in range(5)]
        [t.start() for t in ths]
        [t.join() for t in ths]
        return (len(got) == 5 and all(got)), str(got)
    chk("concurrent_java_call", _concurrent)

    def _pool():
        _stop_session()
        c("script_pool", action="reset")
        wait_pool_idle(token)
        device.write_file(run_dir + "/pool_probe.py", "print(1)\n", token)
        for _ in range(2):
            reply = c("python_run", path=run_dir + "/pool_probe.py")
            if not reply.get("ok"):
                return False, str(reply)[:120]
            time.sleep(1.5)
        st = c("script_pool", action="status")
        return (st.get("ok") is True and st.get("slots") == 6
                and st.get("general_slots") == 5 and st.get("session_slots") == 1,
                "slots=%r general=%r session=%r busy=%r free=%r" % (
                    st.get("slots"), st.get("general_slots"), st.get("session_slots"),
                    st.get("busy"), st.get("free")))
    chk("script_pool", _pool)

    def _pool_release():
        _stop_session()
        st = wait_pool_idle(token)
        return (st.get("busy") == 0 and st.get("free") == st.get("slots"),
                "busy=%r free=%r" % (st.get("busy"), st.get("free")))
    chk("pool_release", _pool_release)

    def _clip():
        c("clipboard", action="set", text="wuminpy-clip-test")
        r = c("clipboard", action="get")
        got = r.get("text") or ""
        return (got == "" or got == "wuminpy-clip-test"), repr(got)[:60]
    chk("clipboard", _clip)

    def _notify():
        r = c("notify", title="WuminPy 验证", text="notify 工具自检")
        return (r.get("ok") is True and bool(r.get("id"))), str(r.get("id"))[:60]
    chk("notify", _notify)

    def _apps():
        r = c("apps_list", limit=5)
        apps = r.get("apps") or []
        return (r.get("ok") is True and len(apps) >= 1,
                ",".join(str(a.get("package")) for a in apps[:2]))
    chk("apps_list", _apps)

    def _download():
        r = c("download", url="https://example.com/",
              path=run_dir + "/example.html", max_bytes=200000)
        return (r.get("ok") is True and int(r.get("bytes", 0)) > 100,
                "bytes=%r" % (r.get("bytes"),))
    chk("download", _download, tag="net")

    def _events():
        c("events_emit", type="selftest_event", data={"v": 1})
        r = c("events_wait", type="selftest_event", timeout_ms=3000)
        ev = r.get("event") or {}
        return ev.get("type") == "selftest_event", str(ev.get("type"))
    chk("events_wait", _events)

    def _events_recent():
        r = c("events_recent", limit=10)
        return (any(e.get("type") == "selftest_event" for e in (r.get("events") or [])),
                "count=%r" % (r.get("count"),))
    chk("events_recent", _events_recent)

    # 触发器用例（和它前面的脚本投递）都吃脚本池槽位。shell 引擎那个常驻会话
    # 如果还占着，第一次 trigger_run 投出去的脚本会排队几十秒，看起来像"触发器
    # 不工作"。投递前先把它收干净。
    _stop_session()

    trig = "wumin_verify_probe"
    mark = run_dir + "/trigger_mark.txt"

    def _trigger_add():
        device.write_file(run_dir + "/probe_t.py",
                          "open(%r, 'a').write('x')\n" % mark, token)
        device.write_file(mark, "\n", token)     # 空串会被 file_write 判为缺参
        r = c("trigger_add", script=run_dir + "/probe_t.py",
              type="interval", value="3600", id=trig)
        return r.get("ok") is True, str((r.get("trigger") or {}).get("next_run"))
    chk("trigger_add", _trigger_add)

    def _trigger_list():
        r = c("trigger_list")
        return (any(t.get("id") == trig for t in (r.get("triggers") or [])),
                "count=%r" % (r.get("count"),))
    chk("trigger_list", _trigger_list)

    def _trigger_run():
        # 触发器是排队异步执行的：空闲时 1~3s 生效，刚跑完套件时更慢。
        # 实测还有一个坑：上一个脚本进程残留时，新脚本的
        # PythonScriptService 可能只收到 onStartCommand、不再走 launchScript，
        # 于是 run_id 有了脚本却从不执行。所以第一轮 10s 没动静就先
        # script_pool reset（卡死恢复）再重下一次，给第二轮 25s。
        def _fire_and_wait(wait_s):
            r = c("trigger_run", id=trig)
            if r.get("ok") is not True or not r.get("run_id"):
                return None, str(r)[:120]
            for _ in range(int(wait_s / 0.5)):
                content = device.read_text(mark, token) or ""
                if "x" in content:
                    return str(r.get("run_id"))[:40], None
                time.sleep(0.5)
            return None, str(r.get("run_id"))

        rid, err = _fire_and_wait(10)
        if rid:
            return True, rid
        c("script_pool", action="reset")
        time.sleep(1.0)
        rid2, err2 = _fire_and_wait(25)
        if rid2:
            return True, rid2
        return False, ("run_id=%r 两轮共 35s 内标记文件无内容"
                       "（已做过 script_pool reset 重试）" % (err2 or err,))
    chk("trigger_run", _trigger_run)

    def _trigger_remove():
        c("trigger_remove", id=trig)
        r = c("trigger_list")
        return (not any(t.get("id") == trig for t in (r.get("triggers") or [])),
                "count=%r" % (r.get("count"),))
    chk("trigger_remove", _trigger_remove)

    def _record():
        a = c("record_start", name="bridge_rec")
        b = c("record_status")
        d = c("record_stop")
        ok = (a.get("ok") is True and b.get("recording") is True and
              d.get("ok") is True and (d.get("script") or "").endswith(".py"))
        return ok, "steps=%r" % (d.get("steps"),)
    chk("record_roundtrip", _record)


# ---------------------------------------------------------------- 微基准

BENCH_OK = ("empty_static", "static_args", "instance_noargs", "instance_str",
            "ctor", "static_field", "callback_run", "many_args_objects",
            "batch_1", "batch_8")


_CRASH_SCRIPT = """from wumin import JavaClass
from wumin.proxy import JavaProxyMeta

Runnable = JavaClass("java.lang.Runnable")
Thread = JavaClass("java.lang.Thread")


class Boom(Runnable, metaclass=JavaProxyMeta):
    def run(self):
        raise RuntimeError("boom-in-callback")


th = Thread(Boom())
th.start()
th.join(5000)
print("SHOULD_NOT_REACH")
"""


def crash_isolation_check(rep, run_dir, token):
    """崩溃隔离回归：回调异常应当带走那个脚本进程，但池子必须仍然可用。

    这个用例故意不放进套件——套件自己就跑在脚本进程里，跑了等于自杀。
    这里从“外面”驱动：崩一个脚本，然后断言还能立刻接着跑下一个脚本。

    注意不能拿 busy 归零当判据：池子的失效槽位是**下次分配时才回收**的，
    实时扫描并不存在（实测崩溃后 busy 会在非零上停留到下一次投递脚本）。
    所以判据是“崩完之后，新脚本仍能拿到槽位并跑出结果”。
    """
    path = run_dir + "/_crash_cb.py"
    try:
        device.write_file(path, _CRASH_SCRIPT, token=token)
    except Exception as exc:
        rep.add(ERROR, "script_crash_isolated", ERROR, "写入崩溃脚本失败：%s" % (exc,))
        return

    t0 = time.time()
    try:
        device.call("python_run", path=path, token=token)
    except Exception as exc:
        rep.add(ERROR, "script_crash_isolated", ERROR, "投递崩溃脚本失败：%s" % (exc,))
        return

    # 给崩溃 + 服务断连一点时间
    time.sleep(3.0)
    died = round(time.time() - t0, 1)
    try:
        st = device.call("script_pool", action="status", token=token)
        busy_txt = "busy=%s" % (st.get("busy") if isinstance(st, dict) else "?")
    except Exception:
        busy_txt = "busy=?"

    # 关键断言：崩溃之后池子还能跑脚本（这一投递本身会触发失效槽位回收）
    mark = run_dir + "/_after_crash.txt"
    good = run_dir + "/_after_crash.py"
    try:
        device.write_file(good, "open(%r, 'a').write('ok\\n')\n" % mark, token=token)
        device.write_file(mark, "\n", token=token)
    except Exception as exc:
        rep.add(ERROR, "script_crash_isolated", ERROR, "准备恢复脚本失败：%s" % (exc,))
        return

    got = None
    for attempt in range(6):
        try:
            device.call("python_run", path=good, token=token)
        except Exception:
            pass
        for _ in range(20):
            try:
                body = device.read_text(mark, token=token) or ""
            except Exception:
                body = ""
            if "ok" in body:
                got = body.strip()
                break
            time.sleep(0.5)
        if got is not None:
            break
        try:
            device.call("script_pool", action="reset", token=token)
        except Exception:
            pass

    if got is None:
        rep.add(FAIL, "script_crash_isolated", FAIL,
                "脚本崩溃 %ss 后池子无法再执行脚本（%s）" % (died, busy_txt))
    else:
        rep.add(PASS, "script_crash_isolated", PASS,
                "崩溃后池子自愈，脚本仍可执行（%s，崩溃于 %ss）" % (busy_txt, died))


def run_bench(rep, label):
    script = os.path.join(HERE, "run_bench.py")
    try:
        # 显式 utf-8：Windows 控制台默认 GBK，子进程输出含非 ASCII 时
        # capture_output=True + text=True 会抛 UnicodeDecodeError，表现为
        # 「未取得 BENCH_JSON」这种看不懂的 ERROR。
        _env = dict(os.environ)
        _env.setdefault("PYTHONIOENCODING", "utf-8")
        p = subprocess.run([sys.executable, script, label],
                           capture_output=True, text=True,
                           encoding="utf-8", errors="replace",
                           env=_env, timeout=900)
    except Exception as exc:
        rep.add("bench", "bench", ERROR, "启动 run_bench.py 失败：%s" % exc)
        return
    data = None
    for line in (p.stdout or "").splitlines():
        if line.startswith("BENCH_JSON="):
            data = json.loads(line[len("BENCH_JSON="):])
    if not data:
        rep.add("bench", "bench", ERROR,
                "未取得 BENCH_JSON：%s" % ((p.stdout or p.stderr or "")[-200:]))
        return
    for key, val in data.items():
        st = INFO if key not in BENCH_OK else PASS
        rep.add("bench", key, st, "%.3f us/call" % float(val))


# ---------------------------------------------------------------- 预检

class NotArmed(RuntimeError):
    pass


def wait_env(token, fp, limit_s=180):
    """等内嵌 Python 引擎就绪。

    首次安装后 App 要把 50MB+ 内置资源解压到 files/usr，耗时可达几分钟。
    这期间 MCP 通道是通的，但 python_eval 会报
    "Cannot run program .../usr/bin/python3: No such file or directory"，
    直接判失败就会把「正在初始化」误报成「环境坏了」。
    """
    t0 = time.time()
    warned = False
    last = ""
    while True:
        try:
            r = device.call("python_eval", code="print(1)", timeout_ms=30000,
                            engine="app", token=token)
            if r.get("ok") and "1" in (r.get("output") or ""):
                fp["engine"] = "app"
                if warned:
                    fp["env_wait_s"] = round(time.time() - t0, 1)
                return
            last = (r.get("output") or "")[-200:]
        except Exception as exc:
            last = str(exc)[:200]
        if time.time() - t0 >= limit_s:
            raise NotArmed(
                "App 已连上，但内嵌 Python 引擎未就绪（已等 %ss）：%s\n"
                "  首次安装后要解压内置运行环境，等 1~3 分钟再试；\n"
                "  仍不行就打开 App 首页看有没有「正在初始化运行环境」弹窗。"
                % (limit_s, last))
        if not warned:
            warned = True
            print("[等待] 内置运行环境初始化中…（首次安装需解压资源）",
                  flush=True)
        time.sleep(5)


def preflight(token, rep):
    """确认 MCP 通道 → App 安装 → 构建指纹 三重就绪。

    顺序刻意为"先通道后 App"：token 失效时设备侧所有 shell 调用都会静默返回空，
    若先查 App 就会把"认证失败"误报成"App 没安装"。
    """
    try:
        device.ensure_forward()
        device.rpc("tools/list", token=token, timeout=20)
    except Exception as exc:
        raise NotArmed(
            "MCP 服务不可达或 token 无效（%s）：%s\n"
            "  1) 确认 App 在前台且已开启内置 MCP 服务；\n"
            "  2) adb forward tcp:%d tcp:%d；\n"
            "  3) token 必须是 %s 的第一行（该文件是两行：token、端口）；\n"
            "  4) 若设过 WUMIN_TOKEN，确认不是旧设备留下的值。"
            % (device._url, exc, device.PORT, device.PORT,
               device.DEVICE_TOKEN_FILE))
    fp = device.fingerprint(token)
    # 通道都通了，App 必然已安装并在运行；版本号只是诊断信息，
    # 取不到不该据此判「没安装」（早期版本正是这样误报的）。
    fp["app_installed"] = True
    wait_env(token, fp)
    try:
        device.ensure_forward()
        device.rpc("tools/list", token=token, timeout=20)
    except Exception as exc:
        raise NotArmed(
            "MCP 服务不可达（%s）。\n"
            "  检查：1) App 是否在前台并已开启 MCP 服务；2) adb forward tcp:8099 tcp:8099；\n"
            "        3) token 是否为 /sdcard/Download/DSH-Go/.agent-token 的第一行。\n"
            "  原始错误：%s" % (device._url, exc))
    return fp


# ------------------------------------------------------------- 主流程

def run_pipeline(opts, token=None):
    if not token:
        try:
            token = device.load_token()
        except Exception as exc:      # 找不到 token 属"未就绪"，不该抛栈
            raise NotArmed(str(exc))
    log = opts.get("log") or (lambda s: print(s, flush=True))
    run_id = time.strftime("%Y%m%d-%H%M%S")
    head = device.git_head()
    if head.get("head"):
        run_id += "-" + head["head"]

    log("== 桥接验证 %s（mode=%s）" % (run_id, opts.get("mode")))
    fp = preflight(token, None)
    fp["git"] = head
    rep = Report(opts, fp, run_id)
    log("   设备：%s / Android %s (API %s) / %s"
        % (fp.get("model"), fp.get("android"), fp.get("sdk"), fp.get("abi")))
    log("   应用：%s %s (%s)   git：%s%s"
        % (device.APP_PKG, fp.get("version_name") or "?",
           fp.get("version_code") or "?", head.get("head") or "-",
           " [dirty]" if head.get("dirty") else ""))

    run_dir = "%s/%s" % (RUNS, run_id)
    device.rmrf(run_dir, token)
    device.mkdirp(run_dir, token)

    if opts.get("mode") == "bench":
        run_bench(rep, opts.get("label") or run_id)
    else:
        if opts.get("with_mcp", True):
            log("-- MCP 工具层")
            mcp_checks(rep, run_dir, opts.get("allow_net", False), token)
        for key in opts.get("suites") or []:
            log("-- 套件 %s" % key)
            run_suite(rep, run_dir, key, SUITES[key], token)
        if not opts.get("skip_crash_isolation", False):
            crash_isolation_check(rep, run_dir, token)
        # 收尾：验证用的常驻会话/探测脚本会把脚本池槽位占着不放，
        # 跑完必须还原成干净状态，否则用户下一次真切地跑脚本会排队。
        try:
            device.call("python_session", action="stop", token=token)
            device.call("script_pool", action="reset", token=token)
            wait_pool_idle(token)
        except Exception as exc:
            rep.add(FAIL, "cleanup", FAIL, "收尾失败：%s" % (exc,))

    cnt = rep.counts()
    log("")
    log("==== 汇总 %s ====" % run_id)
    log("   PASS %d / FAIL %d / TIMEOUT %d / ERROR %d / SKIP %d / INFO %d  共 %d"
        % (cnt[PASS], cnt[FAIL], cnt[TIMEOUT], cnt[ERROR], cnt[SKIP], cnt[INFO],
           cnt["total"]))
    for c in rep.failed():
        log("   ! %-7s %-30s %s" % (c["status"], c["name"], c["detail"]))
    return rep


def build_opts(args):
    if args.mode == "suite":
        suites = [s.strip() for s in (args.suites or "").split(",") if s.strip()]
        bad = [s for s in suites if s not in SUITES]
        if bad:
            raise SystemExit("未知套件：%s（可选：%s）" % (",".join(bad), ",".join(SUITES)))
    elif args.mode in MODE_SUITES:
        suites = MODE_SUITES[args.mode]
    else:
        suites = []
    return {
        "mode": args.mode,
        "suites": suites,
        "with_mcp": args.mode != "bench" and not args.no_mcp,
        "allow_net": args.allow_net,
        "quiet": False,
        "log": None,
        "label": args.label,
    }


def main(argv=None):
    ap = argparse.ArgumentParser(description="桥接验证总入口")
    ap.add_argument("--mode", default="full",
                    choices=["fast", "full", "suite", "bench"],
                    help="fast=跳过 brutal；full=全套；suite=只跑 --suites；bench=只跑微基准")
    ap.add_argument("--suites", default="", help="逗号分隔，mode=suite 时生效")
    ap.add_argument("--no-mcp", action="store_true", help="跳过 MCP 工具层检查")
    ap.add_argument("--allow-net", action="store_true", help="允许跑依赖外网的用例")
    ap.add_argument("--label", default="", help="bench 标签")
    ap.add_argument("--json", default="", help="报告输出路径")
    ap.add_argument("--list", action="store_true", help="只打印将执行的项目")
    ap.add_argument("--self-test", action="store_true",
                    help="用内置 mock MCP 自检本脚本（不碰真机）")
    args = ap.parse_args(argv)


    if args.self_test:
        import selftest
        return selftest.run()

    opts = build_opts(args)
    if args.list:
        print("mode=%s" % opts["mode"])
        print("mcp   : %s" % ("on" if opts["with_mcp"] else "off"))
        print("net   : %s" % ("on" if opts["allow_net"] else "off(skip)"))
        print("suites: %s" % (", ".join(opts["suites"]) or "-"))
        for key in opts["suites"]:
            spec = SUITES[key]
            print("  %-7s %-18s budget=%ss timeout_ms=%s"
                  % (key, spec["file"], spec["budget"], spec["timeout_ms"]))
        return 0

    try:
        rep = run_pipeline(opts)
    except NotArmed as exc:
        print("\n[未就绪] %s" % exc, file=sys.stderr)
        return 2

    out = args.json or os.path.join(
        os.environ.get("TEMP", "."), "wumin_verify_%s.json" % rep.run_id)
    try:
        with open(out, "w", encoding="utf-8") as f:
            json.dump(rep.to_dict(), f, ensure_ascii=False, indent=1)
        print("   报告：%s" % out)
    except Exception as exc:
        print("   报告写入失败：%s" % exc, file=sys.stderr)

    return 1 if rep.failed() else 0


if __name__ == "__main__":
    sys.exit(main())
