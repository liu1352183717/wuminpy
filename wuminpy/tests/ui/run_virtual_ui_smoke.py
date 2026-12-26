#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""虚拟屏 Python UI 调试的固定冒烟（宿主机运行，需 adb 设备 + 宿主 App 的 MCP）。

    python -B tests/ui/run_virtual_ui_smoke.py --serial 4306def2

覆盖：MCP vdisplay_run → vdisplay_tree（文本出现）→ vdisplay_click（+1 生效）→
vdisplay_action tap（真实触摸，按 bounds 中心）→ vdisplay_capture（PNG 落盘）→
全新解释器进程重启（vdisplay_run 二次）→ vdisplay_stop。
"""
import argparse
import io
import json
import os
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "bridge"))

import device  # noqa: E402

SCRIPT_LOCAL = Path(__file__).resolve().parent / "virtual_ui" / "smoke_counter.ui.py"
SCRIPT_DEVICE = "/sdcard/PYScripts/_vd_smoke_counter.ui.py"
CRASH_LOCAL = Path(__file__).resolve().parent / "virtual_ui" / "smoke_crash.ui.py"
CRASH_DEVICE = "/sdcard/PYScripts/_vd_smoke_crash.ui.py"
DIALOG_LOCAL = Path(__file__).resolve().parent / "virtual_ui" / "smoke_dialog_guard.ui.py"
DIALOG_DEVICE = "/sdcard/PYScripts/_vd_smoke_dialog_guard.ui.py"
HELPER_MAIN_LOCAL = Path(__file__).resolve().parent / "virtual_ui" / "smoke_helper_main.ui.py"
HELPER_MAIN_DEVICE = "/sdcard/PYScripts/_vd_smoke_helper_main.ui.py"
HELPER_DEVICE = "/sdcard/PYScripts/_vd_smoke_helper.py"

PASS = []
FAIL = []


def check(name, cond, detail=""):
    if cond:
        PASS.append(name)
        print("PASS", name)
    else:
        FAIL.append(name)
        print("FAIL", name, detail)


def adb(serial, *args, capture=False):
    cmd = ["adb"]
    if serial:
        cmd += ["-s", serial]
    cmd += list(args)
    if capture:
        return subprocess.run(cmd, capture_output=True, timeout=60)
    return subprocess.run(cmd, capture_output=True, timeout=60)


def call(tool, timeout=90, **args):
    return device.call(tool, timeout=timeout, **args)


def data_of(resp):
    return resp.get("data") if isinstance(resp, dict) else None


def collect_texts(node, out):
    if isinstance(node, dict):
        text = node.get("text")
        if text:
            out.append(str(text))
        for child in node.get("children") or []:
            collect_texts(child, out)


def texts_from_tree(resp):
    data = resp.get("data") or {}
    out = []
    collect_texts(data.get("tree") or {}, out)
    return out


def wait_texts(expect, timeout=10.0):
    deadline = time.time() + timeout
    last = []
    while time.time() < deadline:
        try:
            resp = call("vdisplay_tree", timeout=40, maxDepth=14)
        except Exception as exc:  # noqa: BLE001
            last = [repr(exc)]
            time.sleep(0.3)
            continue
        if not resp.get("ok"):
            last = [resp.get("error", "tree not ok")]
            time.sleep(0.3)
            continue
        last = texts_from_tree(resp)
        if expect in last:
            return True, last
        time.sleep(0.3)
    return False, last


def wait_text_contains(needle, timeout=10.0):
    deadline = time.time() + timeout
    last = []
    while time.time() < deadline:
        try:
            resp = call("vdisplay_tree", timeout=40, maxDepth=14)
        except Exception as exc:  # noqa: BLE001
            last = [repr(exc)]
            time.sleep(0.3)
            continue
        if resp.get("ok"):
            last = texts_from_tree(resp)
            if any(needle in t for t in last):
                return True, last
        time.sleep(0.3)
    return False, last


def find_node(node, text):
    if isinstance(node, dict):
        if str(node.get("text", "")) == text:
            return node
        for child in node.get("children") or []:
            hit = find_node(child, text)
            if hit is not None:
                return hit
    return None


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--serial", default=os.environ.get("ANDROID_SERIAL", "4306def2"))
    parser.add_argument("--keep", action="store_true", help="结束后不停止会话")
    args = parser.parse_args()

    serial = args.serial
    adb(serial, "forward", "tcp:8099", "tcp:8099")
    push = adb(serial, "push", str(SCRIPT_LOCAL), SCRIPT_DEVICE, capture=True)
    check("push_script", push.returncode == 0, push.stderr.decode("utf-8", "replace")[-200:])
    adb(serial, "push", str(CRASH_LOCAL), CRASH_DEVICE, capture=True)
    adb(serial, "push", str(DIALOG_LOCAL), DIALOG_DEVICE, capture=True)

    device.set_endpoint("http://127.0.0.1:8099/mcp", device.load_token())

    # 清理可能残留的旧会话（失败不致命）
    try:
        call("vdisplay_stop", timeout=30)
    except Exception:
        pass

    first = call("vdisplay_run", timeout=90, path=SCRIPT_DEVICE, mode="virtual")
    check("run_ok", bool(first.get("ok")), json.dumps(first, ensure_ascii=False)[:300])
    sess = first.get("session") or {}
    check("run_session_running", bool(sess.get("running")), json.dumps(sess, ensure_ascii=False)[:300])
    check("run_backend_inapp", sess.get("backend") == "in-app", str(sess.get("backend")))
    check("run_size", sess.get("size") == "1080x1920@420", str(sess.get("size")))
    check("run_preview_showing", bool(sess.get("previewShowing")), str(sess.get("previewShowing")))
    old_id = sess.get("scriptId")
    old_pid = sess.get("pid")

    ok, texts = wait_texts("VD_SMOKE")
    check("tree_has_header", ok, str(texts[:20]))
    ok, texts = wait_texts("0")
    check("tree_initial_zero", ok, str(texts[:20]))
    ok, texts = wait_text_contains("CTX:VirtualUiWindow TASK:ok")
    check("android_context_is_virtual_window", ok, str(texts[:20]))

    click = call("vdisplay_click", timeout=40, target="text:+1")
    check("click_ok", bool(click.get("ok")), json.dumps(click, ensure_ascii=False)[:300])
    ok, texts = wait_texts("1")
    check("click_increments", ok, str(texts[:20]))

    # 真实触摸 tap：按树里 +1 按钮的虚拟屏 bounds 中心
    tree = call("vdisplay_tree", timeout=40, maxDepth=14)
    node = find_node(data_of(tree).get("tree") or {}, "+1")
    check("find_plus_button", node is not None)
    if node is not None:
        b = node.get("bounds") or [0, 0, 0, 0]
        x = (b[0] + b[2]) // 2
        y = (b[1] + b[3]) // 2
        tap = call("vdisplay_action", timeout=40, command="tap %d %d" % (x, y))
        check("tap_ok", bool(tap.get("ok")), json.dumps(tap, ensure_ascii=False)[:300])
        ok, texts = wait_texts("2")
        check("tap_increments", ok, str(texts[:20]))

    cap = call("vdisplay_capture", timeout=40)
    cd = data_of(cap) or {}
    check("capture_ok", bool(cap.get("ok")) and bool(cd.get("path")), json.dumps(cap, ensure_ascii=False)[:300])
    check("capture_size", cd.get("width") == 1080 and cd.get("height") == 1920, str(cd)[:200])
    if cd.get("path"):
        probe = adb(serial, "shell", "stat", "-c", "%s", cd["path"], capture=True)
        size = probe.stdout.decode("utf-8", "replace").strip()
        check("capture_file_exists", probe.returncode == 0 and size.isdigit() and int(size) > 1000, size)

    # 重启 = 全新解释器进程：新 sessionId / 新 pid 与计数归零（helper 重载另测）
    second = call("vdisplay_run", timeout=90, path=SCRIPT_DEVICE, mode="virtual")
    check("rerun_ok", bool(second.get("ok")), json.dumps(second, ensure_ascii=False)[:300])
    s2 = second.get("session") or {}
    check("rerun_new_session", bool(s2.get("running")) and s2.get("scriptId") != old_id,
          "%s -> %s" % (old_id, s2.get("scriptId")))
    check("rerun_new_process", bool(s2.get("running")) and s2.get("pid") != old_pid,
          "%s -> %s" % (old_pid, s2.get("pid")))
    ok, texts = wait_texts("0", timeout=12)
    check("rerun_initial_zero", ok, str(texts[:20]))

    if not args.keep:
        stop = call("vdisplay_stop", timeout=60)
        check("stop_ok", bool(stop.get("ok")) and bool(stop.get("stopped")),
              json.dumps(stop, ensure_ascii=False)[:300])
        time.sleep(0.6)
        st = call("vdisplay_status", timeout=30)
        session = (data_of(st) or {}).get("session")
        check("stopped_no_session", session is None, str(st)[:300])

        # 快速崩溃的脚本：进程被结束后仍能在 status 里看到真实错误（不是超时/连不上）
        crash = call("vdisplay_run", timeout=90, path=CRASH_DEVICE, mode="virtual")
        boom_ok = False
        last_info = None
        deadline = time.time() + 12
        while time.time() < deadline:
            time.sleep(0.4)
            st = call("vdisplay_status", timeout=30)
            info = (data_of(st) or {}).get("info") or {}
            last_info = info
            if "VD_SMOKE_BOOM" in str(info.get("lastError", "")):
                boom_ok = True
                break
        check("crash_error_retained", boom_ok,
              "run=%s info=%s" % (json.dumps(crash, ensure_ascii=False)[:160],
                                  json.dumps(last_info, ensure_ascii=False)[:200]))

        # 系统弹窗在虚拟模式里必须快速、明确地拒绝（而不是 BadTokenException 崩溃）
        guard = call("vdisplay_run", timeout=90, path=DIALOG_DEVICE, mode="virtual")
        check("dialog_guard_run_ok", bool(guard.get("ok")),
              json.dumps(guard, ensure_ascii=False)[:300])
        ok, texts = wait_text_contains("DIALOG_GUARD:", timeout=12)
        check("dialog_guard_message", ok and any("暂不支持系统弹窗" in t for t in texts),
              str(texts[:10]))
        check("snackbar_ok", any("SNACK:ok" in t for t in texts), str(texts[:10]))
        stop2 = call("vdisplay_stop", timeout=60)
        check("stop_after_dialog_guard", bool(stop2.get("ok")) and bool(stop2.get("stopped")),
              json.dumps(stop2, ensure_ascii=False)[:200])

        # 模块重载：重写同名 helper 模块后重跑，界面必须拿到新值（每次运行都是新解释器）
        import tempfile
        adb(serial, "push", str(HELPER_MAIN_LOCAL), HELPER_MAIN_DEVICE, capture=True)
        for tag in ("A", "B"):
            with tempfile.NamedTemporaryFile("w", suffix=".py", delete=False, encoding="utf-8") as fh:
                fh.write('VALUE = "%s"\n' % tag)
                tmp_path = fh.name
            adb(serial, "push", tmp_path, HELPER_DEVICE, capture=True)
            os.unlink(tmp_path)
            rr = call("vdisplay_run", timeout=90, path=HELPER_MAIN_DEVICE, mode="virtual")
            ok, texts = wait_text_contains("HELPER:" + tag, timeout=12)
            check("helper_reload_" + tag, bool(rr.get("ok")) and ok,
                  "run=%s texts=%s" % (json.dumps(rr, ensure_ascii=False)[:160], texts[:10]))
        stop3 = call("vdisplay_stop", timeout=60)
        check("stop_after_helper_reload", bool(stop3.get("ok")) and bool(stop3.get("stopped")),
              json.dumps(stop3, ensure_ascii=False)[:200])

    print("SUMMARY passed=%d failed=%d" % (len(PASS), len(FAIL)))
    if FAIL:
        print("FAILED:", ", ".join(FAIL))
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
