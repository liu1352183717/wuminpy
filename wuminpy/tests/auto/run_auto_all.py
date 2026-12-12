#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""无障碍套件入口：自动准备前台界面，依次跑 core / events / vision。"""
import json
import os
import shutil
import sys
import time
import urllib.request

TOKEN_FILE = "/sdcard/Download/DSH-Go/.agent-token"
DEVICE_DIR = "/sdcard/PYScripts/auto_tests"
HOST_DIR = os.path.dirname(os.path.abspath(__file__))
URL = "http://127.0.0.1:8099/mcp"

# (套件, 结果文件, 预热界面)
SUITES = [
    ("suite_auto_core.py", "/sdcard/PYScripts/auto_suite_core.json",
     "/sdcard/PYScripts/auto_tests/target_ui.ui.py"),
    ("suite_auto_events.py", "/sdcard/PYScripts/auto_suite_events.json",
     "/sdcard/PYScripts/示例/05_任务看板.ui.py"),
    ("suite_auto_vision.py", "/sdcard/PYScripts/auto_suite_vision.json",
     "/sdcard/PYScripts/auto_tests/target_ui.ui.py"),
    ("suite_auto_apps.py", "/sdcard/PYScripts/auto_suite_apps.json", None),
    ("suite_auto_perf.py", "/sdcard/PYScripts/auto_suite_perf.json",
     "/sdcard/PYScripts/auto_tests/perf_target.ui.py"),
]


if os.environ.get("WUMIN_FAST"):
    SUITES = [s for s in SUITES if s[0] in ("suite_auto_core.py", "suite_auto_events.py")]


def token():
    with open(TOKEN_FILE) as f:
        return f.read().splitlines()[0].strip()


def rpc(method, params):
    body = json.dumps({"jsonrpc": "2.0", "id": 1, "method": method,
                       "params": params}).encode()
    req = urllib.request.Request(URL + "?token=" + token(), data=body,
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=180) as resp:
        return json.loads(resp.read().decode())


def call_tool(name, **args):
    res = rpc("tools/call", {"name": name, "arguments": args})
    return res.get("result", {})


def main():
    os.makedirs(DEVICE_DIR, exist_ok=True)
    total_pass = 0
    total_fail = 0
    failed_suites = []
    for filename, result_path, warmup in SUITES:
        shutil.copy(os.path.join(HOST_DIR, filename), os.path.join(DEVICE_DIR, filename))
        try:
            os.remove(result_path)
        except OSError:
            pass
        call_tool("script_pool", action="reset")
        time.sleep(1.0)
        if warmup:
            call_tool("python_run", path=warmup)
            time.sleep(4.0)
        call_tool("python_run", path=os.path.join(DEVICE_DIR, filename))
        deadline = time.time() + 90
        data = None
        while time.time() < deadline:
            time.sleep(1.5)
            if os.path.exists(result_path):
                try:
                    with open(result_path) as f:
                        data = json.load(f)
                    break
                except (ValueError, OSError):
                    continue
        if not data:
            print("FAIL %-24s no result" % filename)
            failed_suites.append(filename)
            continue
        if "ok_count" in data:  # perf 格式
            p = int(data.get("ok_count", 0))
            data = {"passed": [""] * p, "failed": [] if p == data.get("total") else
                    [{"name": "perf", "err": "failed"}]}
        passed = data.get("passed", [])
        p = passed if isinstance(passed, int) else len(passed)
        f = data.get("failed", [])
        if isinstance(f, int):
            f = [] if f == 0 else [{"name": "unknown", "err": "failed=%d" % f}]
        total_pass += p
        total_fail += len(f)
        status = "PASS" if not f else "FAIL"
        print("%s %-24s %d/%d" % (status, filename, p, p + len(f)))
        for item in f:
            print("   - %s: %s" % (item.get("name"), item.get("err")))
        if f:
            failed_suites.append(filename)
    print("---- %d passed, %d failed ----" % (total_pass, total_fail))
    return 0 if not failed_suites else 1


if __name__ == "__main__":
    sys.exit(main())
