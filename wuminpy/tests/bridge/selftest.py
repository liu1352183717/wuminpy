#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""verify.py 的自检：用 mock MCP 验证"调度管道"本身，不碰真机、不需要 App。

为什么要有它：验证脚本自己出错是最贵的错——它会把"设备正常"报成 FAIL，或者把
"设备死住"报成 PASS。这里把 verify.py 最容易出错的三条路径钉死：

  1. ok      正常套件：progress 逐用例可见、汇总可解析、判 PASS。
  2. hang    卡死套件：宿主到点判 TIMEOUT，**并且继续跑后面的套件**（不整轮废掉）。
  3. trunc   套件在用例没跑完时就写出汇总：必须判 ERROR（旧 suite_core.py 的 bug）。
  4. stale   结果文件启动前就存在：必须判 ERROR（旧 harness 会 cat 到旧 JSON）。

用法：
    python selftest.py
    python verify.py --self-test      # 等价
"""
import io
import json
import os
import re
import sys
import tempfile
import threading
from contextlib import redirect_stdout
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HERE = os.path.dirname(os.path.abspath(__file__))
if HERE not in sys.path:
    sys.path.insert(0, HERE)

import device      # noqa: E402
import verify      # noqa: E402

TOOL_NAMES = ["python_eval", "python_run", "java_call", "python_session", "script_pool"]


def _unq(token):
    return token.strip().strip("'\"")


class MockMCP(object):
    """最小 MCP stub：只实现 verify.py 会用到的那几个工具。"""

    def __init__(self):
        self.fs = {}          # path -> 文本内容
        self.dirs = set()
        self.lock = threading.Lock()
        self.requests = []
        self.pool_polls = 0

    # ------------------------------------------------- 虚拟文件系统
    def _put(self, path, content):
        with self.lock:
            self.fs[path] = content

    def _get(self, path):
        with self.lock:
            return self.fs.get(path)

    def _append(self, path, content):
        with self.lock:
            self.fs[path] = self.fs.get(path, "") + content

    def _rmrf(self, path):
        with self.lock:
            for key in [k for k in self.fs if k == path or k.startswith(path + "/")]:
                del self.fs[key]

    def shell(self, cmd):
        cmd = cmd.strip()

        m = re.match(r"test -e (\S+) && echo __YES__", cmd)
        if m:
            path = _unq(m.group(1))
            # stale 场景：任何结果 json 都"已存在"
            if "suite_stale.py" in cmd or path.endswith(".json"):
                if path.endswith(".json"):
                    with self.lock:
                        if any(k.endswith("suite_stale.py") for k in self.fs):
                            return "__YES__"
            return "__YES__" if path in self.fs else "__NO__"

        m = re.match(r"mkdir -p (\S+)", cmd)
        if m:
            self.dirs.add(_unq(m.group(1)))
            return ""

        m = re.match(r"rm -rf (\S+)", cmd)
        if m:
            self._rmrf(_unq(m.group(1)))
            return ""

        m = re.match(r"tail -n \+(\d+) (\S+)", cmd)
        if m:
            start, path = int(m.group(1)), _unq(m.group(2))
            text = self._get(path) or ""
            lines = text.splitlines()[start - 1:]
            return "\n".join(lines)

        m = re.match(r"cat (\S+)", cmd)
        if m:
            return self._get(_unq(m.group(1))) or ""

        if cmd.startswith("getprop "):
            prop = cmd.split(None, 1)[1].strip()
            return {
                "ro.product.model": "MockDevice",
                "ro.build.version.release": "14",
                "ro.build.version.sdk": "34",
                "ro.product.cpu.abi": "arm64-v8a",
            }.get(prop, "")

        if cmd.startswith("dumpsys package"):
            return "    versionCode=26400 minSdk=24 targetSdk=34\n    versionName=2.6.4\n"
        return ""

    # ------------------------------------------------- 工具分发
    def tools_call(self, name, args):
        if name == "script_pool" and args.get("action") == "status":
            self.pool_polls += 1
            busy = int(self.pool_polls == 1)
            return {"ok": True, "busy": busy, "free": 6 - busy, "slots": 6, "queued": 0}
        if name == "shell_exec":
            return {"output": self.shell(args.get("cmd") or "")}
        if name == "file_write":
            self._put(args.get("path"), args.get("content") or "")
            return {"ok": True}
        if name == "file_read":
            return {"content": self._get(args.get("path")) or ""}
        if name == "python_eval":
            return self.python_eval(args.get("code") or "")
        return {"ok": True}

    def python_eval(self, code):
        """按注入代码里出现的套件名，模拟设备侧行为。"""
        m = re.search(r"SUITE = (['\"])(.+?)\1", code)
        suite = m.group(2) if m else ""
        paths = {}
        for key in ("RUN", "RES", "PROG"):
            mm = re.search(r"^%s = (['\"])(.+?)\1" % key, code, re.M)
            paths[key] = mm.group(2) if mm else ""
        prog, res = paths.get("PROG") or "", paths.get("RES") or ""

        def pulse(msg):
            self._append(prog, "0.10\t%s\n" % msg)

        if suite == "suite_ok.py":
            pulse("start")
            for nm in ("static_method_int", "static_field", "ctor_instance_method"):
                pulse("%s ok 0.4ms" % nm)
            self._put(res, json.dumps({
                "total": 3, "passed": 3, "failed": 0,
                "results": [{"name": nm, "ok": True} for nm in
                            ("static_method_int", "static_field", "ctor_instance_method")]}))
            pulse("end ok")
            return {"output": "RUNNER_DONE ok"}

        if suite == "suite_trunc.py":
            pulse("start")
            for nm in ("a", "b", "c", "d"):
                pulse("%s ok 0.1ms" % nm)
            self._put(res, json.dumps({
                "total": 2, "passed": 2, "failed": 0,
                "results": [{"name": "a", "ok": True}, {"name": "b", "ok": True}]}))
            pulse("end ok")
            return {"output": "RUNNER_DONE ok"}

        if suite == "suite_stale.py":
            pulse("start")
            pulse("a ok 0.1ms")
            pulse("end ok")
            return {"output": "RUNNER_DONE ok"}

        if suite == "suite_hang.py":
            pulse("start")
            pulse("== run first_case")
            pulse("first_case ok 0.1ms")
            # 模拟"设备侧死住"：超过宿主预算，且不再产生新用例
            threading.Event().wait(8.0)
            return {"output": "RUNNER_DONE ok"}

        return {"output": ""}


def _make_handler(mock):
    class Handler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, *_a):      # 静音
            pass

        def do_POST(self):
            n = int(self.headers.get("Content-Length") or 0)
            body = json.loads(self.rfile.read(n).decode("utf-8"))
            method = body.get("method")
            if method == "tools/list":
                payload = {"jsonrpc": "2.0", "id": body.get("id"),
                           "result": {"tools": [{"name": t} for t in TOOL_NAMES]}}
            elif method == "tools/call":
                params = body.get("params") or {}
                out = mock.tools_call(params.get("name"),
                                      params.get("arguments") or {})
                payload = {"jsonrpc": "2.0", "id": body.get("id"),
                           "result": {"content": [
                               {"type": "text", "text": json.dumps(out)}]}}
            else:
                payload = {"jsonrpc": "2.0", "id": body.get("id"),
                           "error": {"code": -32601, "message": "no " + str(method)}}
            raw = json.dumps(payload).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)

    return Handler


def run():
    mock = MockMCP()
    srv = ThreadingHTTPServer(("127.0.0.1", 0), _make_handler(mock))
    th = threading.Thread(target=srv.serve_forever, daemon=True)
    th.start()
    port = srv.server_address[1]

    tmp = tempfile.mkdtemp(prefix="wumin_selftest_")
    for name in ("suite_ok.py", "suite_hang.py", "suite_trunc.py", "suite_stale.py"):
        with open(os.path.join(tmp, name), "w", encoding="utf-8") as f:
            f.write("# mock suite\n")

    old_here, old_suites = verify.HERE, verify.SUITES
    old_hb = verify._HEARTBEAT_S
    old_wait = verify.wait_env
    old_ensure_forward = device.ensure_forward
    verify.HERE = tmp
    verify._HEARTBEAT_S = 0.8   # 3s 预算内也要触发心跳，才能验证"仍在跑"提示
    # 环境等待（首次安装解压）与本次要验证的调度机制无关，mock 也不必实现引擎探针
    verify.wait_env = lambda token=None, fp=None, limit_s=0: None
    device.ensure_forward = lambda: None
    verify.SUITES = {
        "ok":    {"file": "suite_ok.py",    "budget": 20, "timeout_ms": 15000},
        "hang":  {"file": "suite_hang.py",  "budget": 3,  "timeout_ms": 3000},
        "trunc": {"file": "suite_trunc.py", "budget": 20, "timeout_ms": 15000},
        "stale": {"file": "suite_stale.py", "budget": 20, "timeout_ms": 15000},
    }
    opts = {"mode": "suite", "suites": ["ok", "hang", "trunc", "stale"],
            "with_mcp": False, "allow_net": False, "quiet": False,
            "log": None, "label": "selftest", "skip_crash_isolation": True}

    device.set_endpoint("http://127.0.0.1:%d/mcp" % port, "mock-token")
    buf = io.StringIO()
    try:
        with redirect_stdout(buf):
            rep = verify.run_pipeline(opts, token="mock-token")
    finally:
        srv.shutdown()
        device.set_endpoint(device.URL, None)
        device._token = None
        verify.HERE, verify.SUITES = old_here, old_suites
        verify._HEARTBEAT_S = old_hb
        verify.wait_env = old_wait
        device.ensure_forward = old_ensure_forward

    text = buf.getvalue()
    got = {c["name"]: c for c in rep.cases if c["kind"] == "suite"}
    checks = []

    def chk(name, cond, detail=""):
        checks.append((name, bool(cond), detail))

    chk("收尾等待异步释放", mock.pool_polls >= 2 and
        not any(case.get("name") == "cleanup" for case in rep.cases))
    chk("ok 判 PASS", got.get("ok", {}).get("status") == verify.PASS,
        got.get("ok", {}).get("detail"))
    chk("ok 汇总 3/3", "3/3" in (got.get("ok", {}).get("detail") or ""),
        got.get("ok", {}).get("detail"))
    chk("hang 判 TIMEOUT", got.get("hang", {}).get("status") == verify.TIMEOUT,
        got.get("hang", {}).get("detail"))
    chk("hang 后仍继续执行", "trunc" in got and "stale" in got,
        "已执行：%s" % ",".join(got))
    chk("trunc 判 ERROR（汇总早写）",
        got.get("trunc", {}).get("status") == verify.ERROR
        and "未跑完" in (got.get("trunc", {}).get("detail") or ""),
        got.get("trunc", {}).get("detail"))
    chk("stale 判 ERROR（陈旧污染）",
        got.get("stale", {}).get("status") == verify.ERROR
        and "陈旧" in (got.get("stale", {}).get("detail") or ""),
        got.get("stale", {}).get("detail"))
    chk("进度逐用例可见",
        text.count("static_method_int") >= 1 and "[ok]" in text,
        "progress 行命中")
    chk("超时有心跳提示", "无新用例" in text, "")
    chk("心跳点名最后启动的用例", "最后启动：first_case" in text, "")
    chk("报告可序列化", len(json.dumps(rep.to_dict(), ensure_ascii=False)) > 200, "")

    print("==== verify.py 自检 ====")
    bad = 0
    for name, ok, detail in checks:
        print(("  PASS " if ok else "  FAIL ") + name + ("  " + str(detail)[:90] if detail else ""))
        if not ok:
            bad += 1
    print("---- %d/%d ----" % (len(checks) - bad, len(checks)))
    if bad:
        print("\n---- 捕获输出 ----\n" + text[-2500:])
    return 0 if bad == 0 else 1


if __name__ == "__main__":
    sys.exit(run())
