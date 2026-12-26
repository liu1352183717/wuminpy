#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""设备端 UI 套件入口，逐个运行并汇总。"""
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
    ("suite_ui_controls2.ui.py", "/sdcard/PYScripts/ui_suite_controls2.json"),
    ("suite_ui_rebuild.ui.py", "/sdcard/PYScripts/ui_suite_rebuild.json"),
    ("suite_ui_updates.ui.py", "/sdcard/PYScripts/ui_suite_updates.json"),
    ("suite_ui_roadmap.ui.py", "/sdcard/PYScripts/ui_suite_roadmap.json"),
    ("suite_ui_stats.ui.py", "/sdcard/PYScripts/ui_suite_stats.json"),
    ("suite_ui_stability.ui.py", "/sdcard/PYScripts/ui_suite_stability.json"),
    ("suite_ui_frames.ui.py", "/sdcard/PYScripts/ui_suite_frames.json"),
    ("suite_ui_templates.ui.py", "/sdcard/PYScripts/ui_suite_templates.json"),
    ("suite_ui_ownership.ui.py", "/sdcard/PYScripts/ui_suite_ownership.json"),
    ("suite_ui_shizuku.ui.py", "/sdcard/PYScripts/ui_suite_shizuku.json"),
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
    shutil.copytree(os.path.join(HOST_DIR, "res"), os.path.join(DEVICE_DIR, "res"),
                    dirs_exist_ok=True)
    total_pass = 0
    total_fail = 0
    total_skip = 0
    failed_suites = []
    for filename, result_path in SUITES:
        shutil.copy(os.path.join(HOST_DIR, filename), os.path.join(DEVICE_DIR, filename))
        try:
            os.remove(result_path)
        except OSError:
            pass
        call_tool("script_pool", action="reset")
        time.sleep(1.0)
        reply = call_tool("python_run", path=os.path.join(DEVICE_DIR, filename))
        if reply.get("isError"):
            print("FAIL %-24s MCP rejected launch" % filename)
            failed_suites.append(filename)
            total_fail += 1
            continue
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
            total_fail += 1
            continue
        results = data if isinstance(data, list) else data.get("results")
        if results is not None:
            p = sum(r["ok"] is True for r in results)
            skips = [r for r in results if r["ok"] is None and r.get("note")]
            for item in skips:
                print("SKIP %s %s %s" % (filename, item.get("name"), item["note"]))
            total_skip += len(skips)
            f = [r for r in results if r["ok"] is not True and r not in skips]
        else:
            p = len(data["passed"])
            f = data["failed"]
        if not p and not f:
            f = [{"name": filename, "err": "empty test report"}]
        total_pass += p
        total_fail += len(f)
        status = "PASS" if not f else "FAIL"
        print("%s %-24s %d/%d" % (status, filename, p, p + len(f)))
        for item in f:
            print("   - %s: %s" % (item.get("name"), item.get("err") or item.get("error")))
        if f:
            failed_suites.append(filename)
    print("---- %d passed, %d failed, %d skipped ----" % (total_pass, total_fail, total_skip))
    return 0 if not failed_suites else 1


if __name__ == "__main__":
    sys.exit(main())
