#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""无障碍套件入口：自动准备前台界面，依次跑 core / ipc / events / vision / apps / perf。"""
import json
import os
import shutil
import sys
import time
import urllib.request

TOKEN_FILES = (
    "/sdcard/Android/data/com.wumin.wuminpy/files/agent-token",
    "/sdcard/Download/DSH-Go/.agent-token",
)
DEVICE_DIR = "/sdcard/PYScripts/auto_tests"
HOST_DIR = os.path.dirname(os.path.abspath(__file__))
URL = "http://127.0.0.1:8099/mcp"

# (套件, 结果文件, 预热界面)
SUITES = [
    ("suite_auto_core.py", "/sdcard/PYScripts/auto_suite_core.json",
     "/sdcard/PYScripts/auto_tests/target_ui.ui.py"),
    ("suite_auto_ipc.py", "/sdcard/PYScripts/auto_suite_ipc.json",
     "/sdcard/PYScripts/auto_tests/target_ui.ui.py"),
    ("suite_auto_review.py", "/sdcard/PYScripts/auto_suite_review.json",
     "/sdcard/PYScripts/auto_tests/review_target.ui.py"),
    ("suite_auto_events.py", "/sdcard/PYScripts/auto_suite_events.json",
     "/sdcard/PYScripts/auto_tests/events_target.ui.py"),
    ("suite_auto_vision.py", "/sdcard/PYScripts/auto_suite_vision.json",
     "/sdcard/PYScripts/auto_tests/target_ui.ui.py"),
    ("suite_auto_apps.py", "/sdcard/PYScripts/auto_suite_apps.json", None),
    ("suite_auto_perf.py", "/sdcard/PYScripts/auto_suite_perf.json",
     "/sdcard/PYScripts/auto_tests/perf_target.ui.py"),
]


if os.environ.get("WUMIN_FAST"):
    SUITES = [s for s in SUITES if s[0] in ("suite_auto_core.py", "suite_auto_events.py")]


def token():
    for path in TOKEN_FILES:
        try:
            with open(path) as f:
                return f.read().splitlines()[0].strip()
        except OSError:
            continue
    raise RuntimeError("找不到 MCP token: " + " / ".join(TOKEN_FILES))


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
    total_skip = 0
    failed_suites = []
    for filename, result_path, warmup in SUITES:
        shutil.copy(os.path.join(HOST_DIR, filename), os.path.join(DEVICE_DIR, filename))
        if warmup:
            warmup_name = os.path.basename(warmup)
            warmup_src = os.path.join(HOST_DIR, warmup_name)
            if os.path.isfile(warmup_src):
                shutil.copy(warmup_src, os.path.join(DEVICE_DIR, warmup_name))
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
        sk = data.get("skipped", [])
        if not isinstance(sk, list):
            sk = [] if not sk else [{"name": "skipped", "reason": str(sk)}]
        total_pass += p
        total_fail += len(f)
        total_skip += len(sk)
        status = "PASS" if not f else "FAIL"
        print("%s %-24s %d/%d%s" % (status, filename, p, p + len(f),
                                    (" skip=%d" % len(sk)) if sk else ""))
        for item in sk:
            if isinstance(item, dict):
                print("   ~ SKIP %s: %s" % (item.get("name"), item.get("reason")))
            else:
                print("   ~ SKIP %s" % item)
        for item in f:
            print("   - %s: %s" % (item.get("name"), item.get("err")))
        if f:
            failed_suites.append(filename)
    print("---- %d passed, %d failed, %d skipped ----"
          % (total_pass, total_fail, total_skip))
    return 0 if not failed_suites else 1


if __name__ == "__main__":
    sys.exit(main())
