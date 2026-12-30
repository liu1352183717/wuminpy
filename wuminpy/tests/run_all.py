#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""WuminPy 全量测试入口（Windows 主机 / 手机 proot 都能跑）。

依赖：手机 App 已安装并开启 MCP，token 在 /sdcard/Android/data/com.wumin.wuminpy/files/agent-token
（旧版 /sdcard/Download/DSH-Go/.agent-token 仍作为回退）。

    python3 tests/run_all.py            # 全部
    python3 tests/run_all.py --fast     # bridge 用 fast、auto 跳过 apps/perf

Windows 主机上 ui / auto / 单脚本用例通过 adb push 到设备，再用应用内嵌 python3 执行；
bridge 套件仍由 verify.py 在主机侧经 MCP 驱动。退出码：0 全通过；1 有失败。
"""
import json
import os
import subprocess
import sys
import time
import urllib.request

TOKEN_FILES = (
    "/sdcard/Android/data/com.wumin.wuminpy/files/agent-token",
    "/sdcard/Download/DSH-Go/.agent-token",
)
URL = "http://127.0.0.1:8099/mcp"
HERE = os.path.dirname(os.path.abspath(__file__))
APP_PKG = "com.wumin.wuminpy"
PY_HOME = "/data/data/com.wumin.wuminpy/files/usr"
PY_BIN = PY_HOME + "/bin/python3"

# 单脚本测试：(名称, 源文件, 设备路径, 结果文件, 校验函数)
SINGLE_TESTS = [
    ("device_check",
     os.path.join(HERE, "auto", "device_check.py"),
     "/sdcard/PYScripts/auto_tests/device_check.py",
     "/sdcard/PYScripts/device_check.json",
     lambda d: all(v.get("ok") for v in d.get("checks", {}).values()) and bool(d.get("checks"))),
    ("adapt_test",
     os.path.join(HERE, "auto", "adapt_test.py"),
     "/sdcard/PYScripts/auto_tests/adapt_test.py",
     "/sdcard/PYScripts/adapt_test.json",
     lambda d: not d.get("failed") and bool(d.get("passed")),
     os.path.join(HERE, "auto", "target_ui.ui.py")),
    ("floaty_lifecycle",
     os.path.join(HERE, "auto", "floaty_lifecycle.py"),
     "/sdcard/PYScripts/auto_tests/floaty_lifecycle.py",
     "/sdcard/PYScripts/floaty_lifecycle.json",
     lambda d: not d.get("error") and d.get("error_visible")
     and d.get("native_before", 0) >= 1 and d.get("native_after_close_all") == 0),
    ("trigger_test",
     os.path.join(HERE, "auto", "trigger_test.py"),
     "/sdcard/PYScripts/auto_tests/trigger_test.py",
     "/sdcard/PYScripts/trigger_test.json",
     lambda d: not d.get("failed") and not d.get("error") and d.get("passed", 0) >= 7),
    ("recipes",
     os.path.join(HERE, "auto", "recipes_test.py"),
     "/sdcard/PYScripts/recipes_test.py",
     "/sdcard/PYScripts/recipes_test.json",
     lambda d: all(v.get("ok") for v in d.values()) and bool(d)),
    ("util_api",
     os.path.join(HERE, "util", "util_api_test.py"),
     "/sdcard/PYScripts/util_tests/util_api_test.py",
     "/sdcard/PYScripts/util_api_test.json",
     lambda d: bool(d.get("checks")) and not d.get("failed")),
]


def token():
    env = (os.environ.get("WUMIN_TOKEN") or "").strip()
    if env:
        return env
    for path in TOKEN_FILES:
        try:
            with open(path) as f:
                return f.read().splitlines()[0].strip()
        except OSError:
            continue
    for path in TOKEN_FILES:
        try:
            out = subprocess.check_output(["adb", "shell", "cat", path], text=True)
        except Exception:
            continue
        token = out.splitlines()[0].strip() if out else ""
        if token and "No such file" not in token:
            return token
    raise RuntimeError("找不到 MCP token: " + " / ".join(TOKEN_FILES))


def rpc(method, params, timeout=1800):
    body = json.dumps({"jsonrpc": "2.0", "id": 1, "method": method,
                       "params": params}).encode()
    req = urllib.request.Request(URL + "?token=" + token(), data=body,
                                 headers={"Content-Type": "application/json"})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode())


def call(tool, **args):
    res = rpc("tools/call", {"name": tool, "arguments": args})
    if "error" in res:
        return {"_err": res["error"]}
    return json.loads(res["result"]["content"][-1]["text"])


def adb(*args, **kw):
    return subprocess.run(["adb", *args], **kw)


def device_python_env():
    ap = subprocess.check_output(
        ["adb", "shell", "pm", "path", APP_PKG], text=True
    ).strip().splitlines()[0].replace("package:", "")
    lib = os.path.dirname(ap) + "/lib/arm64"
    return ("LD_LIBRARY_PATH=%s PYTHONHOME=%s "
            "PYTHONPATH=%s/lib/python3.14:%s/lib/python3.14/site-packages"
            % (lib, PY_HOME, PY_HOME, PY_HOME))


def run_device_side(name, host_dir, runner, extra_env=""):
    dst = "/sdcard/PYScripts/%s" % name
    print("\n=== %s（设备侧 python3）===" % name, flush=True)
    adb("push", host_dir, dst, check=True, stdout=subprocess.DEVNULL)
    env = (extra_env + " " if extra_env else "") + device_python_env()
    cmd = "run-as %s env %s %s %s/%s" % (APP_PKG, env, PY_BIN, dst, runner)
    return adb("shell", cmd).returncode == 0


def prepare_device_test_env(auto_dir, assets_root):
    """补齐设备侧测试前置：无障碍靶子/事件靶子、配方脚本与 wumin.util.adapt 模块。"""
    adb("shell", "mkdir -p /sdcard/PYScripts/auto_tests /sdcard/PYScripts/示例/08_recipes",
        check=True, stdout=subprocess.DEVNULL)
    for src, dst in [
        (os.path.join(auto_dir, "target_ui.ui.py"),
         "/sdcard/PYScripts/auto_tests/target_ui.ui.py"),
        (os.path.join(auto_dir, "perf_target.ui.py"),
         "/sdcard/PYScripts/auto_tests/perf_target.ui.py"),
        (os.path.join(auto_dir, "events_target.ui.py"),
         "/sdcard/PYScripts/auto_tests/events_target.ui.py"),
        (os.path.join(auto_dir, "review_target.ui.py"),
         "/sdcard/PYScripts/auto_tests/review_target.ui.py"),
        (os.path.join(assets_root, "python", "wumin", "util", "adapt.py"),
         "/sdcard/PYScripts/wumin/util/adapt.py"),
    ]:
        adb("push", src, dst, check=True, stdout=subprocess.DEVNULL)
    adb("push", os.path.join(assets_root, "example", "08_recipes"),
        "/sdcard/PYScripts/示例/08_recipes", check=True, stdout=subprocess.DEVNULL)
    # python_run 的 PYTHONPATH 指向应用内 lib/python3.14；把设备适配模块放进去，
    # 否则 device_check / adapt_test 会 ModuleNotFoundError: wumin.util.adapt。
    adb("shell", f"run-as {APP_PKG} cp /sdcard/PYScripts/wumin/util/adapt.py "
            f"{PY_HOME}/lib/python3.14/wumin/util/adapt.py",
        check=True, stdout=subprocess.DEVNULL)


def optional_modules_available():
    """设备侧是否有 numpy / wumin.util.images；缺它们时部分 auto 单测只能 SKIP。"""
    env = device_python_env()
    cmd = "run-as %s env %s %s -c 'import numpy, wumin.util.images'" % (APP_PKG, env, PY_BIN)
    return adb("shell", cmd, capture_output=True).returncode == 0


def wait_file(path, timeout=120):
    end = time.time() + timeout
    while time.time() < end:
        p = adb("shell", "cat", path, capture_output=True, text=True)
        raw = (p.stdout or "").strip()
        if raw:
            try:
                return json.loads(raw)
            except ValueError:
                pass
        time.sleep(1)
    return None


def wait_accessibility(timeout=90):
    """等无障碍服务重绑（重装/进程被杀后系统有时要几十秒）。"""
    if call("app_status").get("accessibility"):
        return True
    print("无障碍未连接，等待重绑（最多 %ds）..." % timeout, flush=True)
    end = time.time() + timeout
    while time.time() < end:
        time.sleep(3)
        if call("app_status").get("accessibility"):
            print("无障碍已恢复", flush=True)
            return True
    print("⚠ 无障碍仍未连接：设置 → 无障碍 → WuminPy 关掉再打开", flush=True)
    return False


def run_host(name, script, env=None, args=None):
    cmd = [sys.executable, os.path.join(HERE, script)] + (args or [])
    print("\n=== %s ===" % name, flush=True)
    proc = subprocess.run(cmd, env=env)
    return proc.returncode == 0


def run_single(name, src, dst, result, check, warmup=None):
    print("\n=== %s ===" % name, flush=True)
    adb("shell", "mkdir -p " + os.path.dirname(dst), check=True, stdout=subprocess.DEVNULL)
    adb("push", src, dst, check=True, stdout=subprocess.DEVNULL)
    if warmup:
        warm_dst = "/sdcard/PYScripts/auto_tests/" + os.path.basename(warmup)
        adb("push", warmup, warm_dst, check=True, stdout=subprocess.DEVNULL)
        call("script_pool", action="reset")
        time.sleep(1)
        call("python_run", path=warm_dst)
        time.sleep(4)
    adb("shell", "rm -f " + result, check=True, stdout=subprocess.DEVNULL)
    call("script_pool", action="reset")
    time.sleep(1)
    run = call("python_run", path=dst)
    if isinstance(run, dict) and run.get("_err"):
        print("  python_run 失败，重试：%r" % run, flush=True)
        time.sleep(2)
        call("script_pool", action="reset")
        time.sleep(1)
        run = call("python_run", path=dst)
    data = wait_file(result, 180)
    if data is None:
        print("FAIL %-20s no result（python_run=%r）" % (name, run))
        return False
    try:
        ok = bool(check(data))
    except Exception as exc:  # noqa: BLE001
        print("FAIL %-20s check raised %r" % (name, exc))
        return False
    print("%s %-20s %s" % ("PASS" if ok else "FAIL", name,
                           json.dumps(data, ensure_ascii=False)[:180]))
    return ok


def main():
    fast = "--fast" in sys.argv
    print("WuminPy 全量测试", flush=True)
    try:
        st = call("app_status")
        print("设备：%s %s | 版本 %s | 无障碍 %s | %sx%s" % (
            st.get("model"), st.get("sdk"), st.get("versionName"),
            st.get("accessibility"), st.get("width"), st.get("height")), flush=True)
        if not st.get("accessibility"):
            print("⚠ 无障碍未开启，自动化用例会失败：设置 → 无障碍 → WuminPy", flush=True)
    except Exception as exc:  # noqa: BLE001
        print("MCP 连不上：%r" % exc, flush=True)
        print("请确认 App 在前台/已启动，token 文件正确。", flush=True)
        return 1

    prepare_device_test_env(os.path.join(HERE, "auto"),
                            os.path.join(os.path.dirname(HERE), "python", "src", "main", "assets"))
    wait_accessibility()
    def status(ok):
        return "PASS" if ok else "FAIL"

    results = []
    bridge_args = ["--mode", "fast"] if fast else []
    bridge_ok = run_host("bridge", os.path.join("bridge", "verify.py"), args=bridge_args)
    results.append(("bridge", status(bridge_ok)))
    runtime_ok = run_host("runtime", os.path.join("runtime", "run_runtime_all.py"))
    results.append(("runtime", status(runtime_ok)))
    ui_ok = run_device_side("ui", os.path.join(HERE, "ui"), "run_ui_all.py")
    results.append(("ui", status(ui_ok)))
    wait_accessibility()
    auto_extra = "WUMIN_FAST=1" if fast else ""
    auto_ok = run_device_side("auto", os.path.join(HERE, "auto"), "run_auto_all.py", auto_extra)
    results.append(("auto", status(auto_ok)))
    wait_accessibility()
    optional_ok = optional_modules_available()
    if not optional_ok:
        print("\nSKIP 可选依赖未安装（numpy / wumin.util.images）：device_check / adapt_test / recipes",
              flush=True)
    for entry in SINGLE_TESTS:
        name, src, dst, result, check = entry[:5]
        warmup = entry[5] if len(entry) > 5 else None
        if not optional_ok and name in ("device_check", "adapt_test", "recipes"):
            results.append((name, "SKIP"))
            continue
        results.append((name, status(run_single(name, src, dst, result, check, warmup))))

    print("\n================ 汇总 ================")
    failed = sum(1 for _, st in results if st == "FAIL")
    skipped = sum(1 for _, st in results if st == "SKIP")
    for name, st in results:
        print("%-18s %s" % (name, st))
    print("--------------------------------------")
    print("%d 组，%d 失败，%d 跳过" % (len(results), failed, skipped))
    return 0 if failed == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
