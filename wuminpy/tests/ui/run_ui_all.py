#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""Run UI suites locally on Android or from a PC with --serial."""
import argparse
from contextlib import contextmanager
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import time
import urllib.request

TOKEN_FILES = (
    "/sdcard/Android/data/com.wumin.wuminpy/files/agent-token",
    "/sdcard/Download/DSH-Go/.agent-token",
)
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
    ("suite_ui_host.ui.py", "/sdcard/PYScripts/ui_suite_host.json"),
    ("suite_ui_float.ui.py", "/sdcard/PYScripts/ui_suite_float.json"),
    ("suite_ui_boundaries.ui.py", "/sdcard/PYScripts/ui_suite_boundaries.json"),
    ("suite_ui_route_lifetime.ui.py", "/sdcard/PYScripts/ui_suite_route_lifetime.json"),
    ("suite_ui_listeners.ui.py", "/sdcard/PYScripts/ui_suite_listeners.json"),
]


def token():
    # 文件格式：第一行 token，第二行端口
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
    if "error" in res:
        raise RuntimeError(res["error"])
    return json.loads(res["result"]["content"][-1]["text"])


def run_task(call, path, timeout=90, *, on_poll=None):
    """Do not treat a report written before cleanup or a crash as success."""
    sid = call("python_run", path=path).get("scriptId")
    if not sid:
        raise RuntimeError("MCP rejected launch")
    deadline = time.monotonic() + timeout
    try:
        while time.monotonic() < deadline:
            tasks = call("runtime_list_tasks", limit=32)["tasks"]
            task = next((t for t in tasks if t["id"] == sid), None)
            if task and task.get("finishedAtMs"):
                sid = None
                if task["state"] != "FINISHED":
                    raise RuntimeError("%s %s" % (task["state"], task.get("error", "")))
                return
            if on_poll is not None:
                on_poll()
            time.sleep(.25)
        raise TimeoutError("no terminal state within %ds" % timeout)
    finally:
        if sid:
            call("runtime_cancel", script_id=sid)


def exercise(filename, result_path, remote=None):
    source = Path(HOST_DIR, filename)
    if remote is None:
        target = Path(DEVICE_DIR, filename)
        shutil.copy(source, target)
        result = Path(result_path)
        result.unlink(missing_ok=True)
        run_task(call_tool, str(target))
        return json.loads(result.read_text("utf-8"))

    device, folder = remote
    target = folder + "/" + filename
    output = folder + "/" + Path(result_path).name
    code = source.read_text("utf-8")
    if result_path not in code:
        raise RuntimeError("missing suite output path")
    device.write_file(target, code.replace(result_path, output))
    run_task(device.call, target)
    return device.read_json(output)


def require_idle(call):
    if any(t.get("type") == "ui_script" and not t.get("finishedAtMs")
           for t in call("runtime_list_tasks", limit=64)["tasks"]):
        raise RuntimeError("Device already has an active UI script")


def run_suites(suites, remote=None):
    require_idle(remote[0].call if remote else call_tool)
    total_pass = 0
    total_fail = 0
    total_skip = 0
    failed_suites = []
    for filename, result_path in suites:
        try:
            data = exercise(filename, result_path, remote)
        except (OSError, RuntimeError, ValueError, KeyError) as exc:
            print("FAIL %-24s %s" % (filename, exc), flush=True)
            failed_suites.append(filename)
            total_fail += 1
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
            print("   -", item)
        if f:
            failed_suites.append(filename)
    print("---- %d passed, %d failed, %d skipped ----" % (total_pass, total_fail, total_skip))
    return 0 if not failed_suites else 1


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", help="ADB serial when running from a PC")
    names = {name[len("suite_ui_"):-len(".ui.py")]: (name, path) for name, path in SUITES}
    parser.add_argument("--suites", nargs="+", choices=names, help="default: all suites")
    args = parser.parse_args()
    suites = [names[k] for k in dict.fromkeys(args.suites)] if args.suites else SUITES
    if not args.serial:
        os.makedirs(DEVICE_DIR, exist_ok=True)
        shutil.copytree(os.path.join(HOST_DIR, "res"), os.path.join(DEVICE_DIR, "res"),
                        dirs_exist_ok=True)
        return run_suites(suites)

    with device_session(args.serial) as remote:
        adb = ["adb", "-s", args.serial]
        subprocess.run(adb + ["push", str(Path(HOST_DIR, "res")), remote[1] + "/res"], check=True)
        return run_suites(suites, remote)


@contextmanager
def device_session(serial):
    """Use a private forward and device directory for one CLI invocation."""
    os.environ["ANDROID_SERIAL"] = serial
    sys.path.insert(0, str(Path(HOST_DIR).parent / "bridge"))
    import device
    adb = ["adb", "-s", serial]
    port = subprocess.check_output(adb + ["forward", "tcp:0", "tcp:8099"], text=True).strip()
    device.set_endpoint(url="http://127.0.0.1:%s/mcp" % port)
    folder = "/sdcard/PYScripts/_ui_checks_%d" % time.time_ns()
    try:
        device.mkdirp(folder)
        try:
            yield device, folder
        finally:
            device.rmrf(folder)
    finally:
        subprocess.run(adb + ["forward", "--remove", "tcp:" + port], check=False)


if __name__ == "__main__":
    sys.exit(main())
