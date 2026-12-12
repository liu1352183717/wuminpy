#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""UI 套件入口：推送三个套件到设备，逐个运行并汇总。"""
import json
import os
import shutil
import sys
import time
import urllib.request

TOKEN_FILE = "/sdcard/Download/DSH-Go/.agent-token"
DEVICE_DIR = "/sdcard/PYScripts/ui_tests"
HOST_DIR = os.path.dirname(os.path.abspath(__file__))
URL = "http://127.0.0.1:8099/mcp"
SUITES = [
    ("suite_ui_core.ui.py", "/sdcard/PYScripts/ui_suite_core.json"),
    ("suite_ui_brutal.ui.py", "/sdcard/PYScripts/ui_suite_brutal.json"),
    ("suite_ui_lazy.ui.py", "/sdcard/PYScripts/ui_suite_lazy.json"),
    ("suite_ui_stress.ui.py", "/sdcard/PYScripts/ui_suite_stress.json"),
]


def token():
    # 文件格式：第一行 token，第二行端口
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
    for filename, result_path in SUITES:
        shutil.copy(os.path.join(HOST_DIR, filename), os.path.join(DEVICE_DIR, filename))
        try:
            os.remove(result_path)
        except OSError:
            pass
        call_tool("script_pool", action="reset")
        time.sleep(1.0)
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
        p = len(data.get("passed", []))
        f = data.get("failed", [])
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
