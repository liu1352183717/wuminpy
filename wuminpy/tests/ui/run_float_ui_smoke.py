#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""悬浮 Activity 宿主（mode=float，交互主入口）的固定冒烟（宿主机运行，需 adb + 宿主 MCP）。

    python -B tests/ui/run_float_ui_smoke.py --serial 4306def2

覆盖：MCP vdisplay_run(mode=float) → tree/click/tap/capture（虚拟屏坐标换算）→ chrome 的 ＋ 改大小 →
拖标题移动窗口 → 重跑（新 pid）→ 原生 confirm/prompt 弹窗（uiautomator 点确定）+ 输入法输入 →
vdisplay_stop。
"""
import argparse
import json
import os
import re
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "bridge"))

import device  # noqa: E402

COUNTER_LOCAL = Path(__file__).resolve().parent / "virtual_ui" / "smoke_counter.ui.py"
COUNTER_DEVICE = "/sdcard/PYScripts/_vd_float_counter.ui.py"
DIALOG_LOCAL = Path(__file__).resolve().parent / "virtual_ui" / "smoke_float_dialog.ui.py"
DIALOG_DEVICE = "/sdcard/PYScripts/_vd_float_dialog.ui.py"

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


def wait_text_contains(needle, timeout=12.0):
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


def ui_xml(serial):
    """uiautomator dump（含悬浮 Activity 的对话框/输入法窗口）。"""
    subprocess.run(["adb", "-s", serial, "shell", "uiautomator", "dump", "/sdcard/ui.xml"],
                   capture_output=True, timeout=60)
    return adb(serial, "exec-out", "cat", "/sdcard/ui.xml").stdout.decode("utf-8", "replace")


def ui_center(xml, predicate):
    """在 uiautomator XML 里找第一个 text 满足 predicate 的节点中心。"""
    for m in re.finditer(r"<node[^>]*>", xml):
        tag = m.group(0)
        tm = re.search(r'text="([^"]*)"', tag)
        if not tm or not predicate(tm.group(1)):
            continue
        bm = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
        if bm:
            a, b, c, d = map(int, bm.groups())
            return ((a + c) // 2, (b + d) // 2)
    return None


def ui_wait(serial, predicate, timeout=6.0):
    deadline = time.time() + timeout
    last = ""
    while time.time() < deadline:
        last = ui_xml(serial)
        center = ui_center(last, predicate)
        if center:
            return center, last
        time.sleep(0.35)
    return None, last


def ui_wait_desc(serial, desc, timeout=6.0):
    """按 content-desc 找不可见拖拽区（无可见缩放手柄图标）。"""
    deadline = time.time() + timeout
    last = ""
    while time.time() < deadline:
        last = ui_xml(serial)
        for m in re.finditer(r"<node[^>]*>", last):
            tag = m.group(0)
            if ('content-desc="%s"' % desc) in tag:
                bm = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', tag)
                if bm:
                    a, b, c, d = map(int, bm.groups())
                    return ((a + c) // 2, (b + d) // 2), last
        time.sleep(0.35)
    return None, last


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--serial", default=os.environ.get("ANDROID_SERIAL", "4306def2"))
    parser.add_argument("--keep", action="store_true", help="结束后不停止会话")
    args = parser.parse_args()
    serial = args.serial

    adb(serial, "forward", "tcp:8099", "tcp:8099")
    for local, remote in ((COUNTER_LOCAL, COUNTER_DEVICE), (DIALOG_LOCAL, DIALOG_DEVICE)):
        push = adb(serial, "push", str(local), remote, capture=True)
        check("push_" + Path(remote).name, push.returncode == 0,
              push.stderr.decode("utf-8", "replace")[-200:])

    device.set_endpoint("http://127.0.0.1:8099/mcp", device.load_token())
    try:
        call("vdisplay_stop", timeout=30)
    except Exception:
        pass

    first = call("vdisplay_run", timeout=90, path=COUNTER_DEVICE, mode="float")
    check("run_ok", bool(first.get("ok")), json.dumps(first, ensure_ascii=False)[:300])
    sess = first.get("session") or {}
    check("run_mode_float", sess.get("mode") == "float", str(sess.get("mode")))
    check("run_backend_activity", sess.get("backend") == "activity", str(sess.get("backend")))
    check("run_session_running", bool(sess.get("running")), str(sess.get("running")))
    check("run_has_window", bool((sess.get("window") or {}).get("width")), str(sess.get("window"))[:200])
    old_id = sess.get("scriptId")
    old_pid = sess.get("pid")
    old_w = (sess.get("window") or {}).get("width", 0)

    ok, texts = wait_text_contains("VD_SMOKE")
    check("tree_has_header", ok, str(texts[:20]))
    ok, texts = wait_text_contains("TASK:ok")
    check("android_context_resources_task", ok, str(texts[:20]))
    ok, _ = wait_text_contains("0")
    check("tree_initial_zero", ok)

    click = call("vdisplay_click", timeout=40, target="text:+1")
    check("click_ok", bool(click.get("ok")), json.dumps(click, ensure_ascii=False)[:200])
    ok, texts = wait_text_contains("1")
    check("click_increments", ok, str(texts[:20]))

    tree = call("vdisplay_tree", timeout=40, maxDepth=14)
    node = find_node(data_of(tree).get("tree") or {}, "+1")
    check("find_plus_button", node is not None)
    if node is not None:
        b = node.get("bounds") or [0, 0, 0, 0]
        x = (b[0] + b[2]) // 2
        y = (b[1] + b[3]) // 2
        tap = call("vdisplay_action", timeout=40, command="tap %d %d" % (x, y))
        check("tap_ok", bool(tap.get("ok")), json.dumps(tap, ensure_ascii=False)[:200])
        ok, texts = wait_text_contains("2")
        check("tap_increments", ok, str(texts[:20]))

    cap = call("vdisplay_capture", timeout=40)
    cd = data_of(cap) or {}
    check("capture_ok", bool(cap.get("ok")) and bool(cd.get("path")),
          json.dumps(cap, ensure_ascii=False)[:300])
    check("capture_has_size", (cd.get("width") or 0) > 200 and (cd.get("height") or 0) > 200,
          str(cd.get("width")) + "x" + str(cd.get("height")))
    if cd.get("path"):
        probe = adb(serial, "shell", "stat", "-c", "%s", cd["path"], capture=True)
        size = probe.stdout.decode("utf-8", "replace").strip()
        check("capture_file_exists", probe.returncode == 0 and size.isdigit() and int(size) > 1000, size)

    # 右下角不可见拖拽区（无可见缩放手柄）：拖它 → 窗口真实变宽
    handle, xml = ui_wait_desc(serial, "拖拽缩放")
    if handle:
        adb(serial, "shell", "input", "swipe", str(handle[0]), str(handle[1]),
            str(handle[0] + 70), str(handle[1] + 40), "400")
        time.sleep(0.6)
        st = data_of(call("vdisplay_status", timeout=30)) or {}
        win = ((st.get("session") or {}).get("window") or {})
        check("chrome_handle_resizes", (win.get("width") or 0) > old_w,
              "old=%s new=%s" % (old_w, win.get("width")))
    else:
        check("chrome_handle_resizes", False, "uiautomator 没找到拖拽区: " + ",".join(
            t for t in re.findall(r'text="([^"]+)"', xml) if t)[:200])

    # 真最小化：点 — 后窗口缩到只剩标题栏（内容隐藏），再点恢复原高度
    before_min = ((data_of(call("vdisplay_status", timeout=30)) or {}).get("session") or {}).get("window") or {}
    minus, xml = ui_wait(serial, lambda t: t == "—")
    if minus:
        adb(serial, "shell", "input", "tap", str(minus[0]), str(minus[1]))
        time.sleep(0.6)
        mw = ((data_of(call("vdisplay_status", timeout=30)) or {}).get("session") or {}).get("window") or {}
        check("minimize_collapses_to_header", (mw.get("height") or 9999) < (before_min.get("height") or 0) // 3,
              "before=%s after=%s" % (before_min.get("height"), mw.get("height")))
        minus2, _ = ui_wait(serial, lambda t: t == "—")
        if minus2:
            adb(serial, "shell", "input", "tap", str(minus2[0]), str(minus2[1]))
            time.sleep(0.6)
        rw = ((data_of(call("vdisplay_status", timeout=30)) or {}).get("session") or {}).get("window") or {}
        check("minimize_restores_height", (rw.get("height") or 0) == (before_min.get("height") or -1),
              "restore=%s want=%s" % (rw.get("height"), before_min.get("height")))
    else:
        check("minimize_collapses_to_header", False, "uiautomator 没找到 —: " + ",".join(
            t for t in re.findall(r'text="([^"]+)"', xml) if t)[:200])

    # 拖标题栏：窗口 x/y 改变
    before = ((data_of(call("vdisplay_status", timeout=30)) or {}).get("session") or {}).get("window") or {}
    title, xml = ui_wait(serial, lambda t: "悬浮界面" in t)
    if title and before.get("x") is not None:
        adb(serial, "shell", "input", "swipe", str(title[0]), str(title[1]),
            str(title[0] + 50), str(title[1] + 130), "500")
        time.sleep(0.6)
        after = ((data_of(call("vdisplay_status", timeout=30)) or {}).get("session") or {}).get("window") or {}
        check("drag_changes_position", (after.get("x") != before.get("x")) or (after.get("y") != before.get("y")),
              "before=%s after=%s" % (before, after))
    else:
        check("drag_changes_position", False, "no title/" + str(title))

    # 重跑 = 全新解释器进程：新 session + 新 pid
    second = call("vdisplay_run", timeout=90, path=COUNTER_DEVICE, mode="float")
    check("rerun_ok", bool(second.get("ok")), json.dumps(second, ensure_ascii=False)[:300])
    s2 = second.get("session") or {}
    check("rerun_new_session", bool(s2.get("running")) and s2.get("scriptId") != old_id,
          "%s -> %s" % (old_id, s2.get("scriptId")))
    check("rerun_new_process", bool(s2.get("running")) and s2.get("pid") != old_pid,
          "%s -> %s" % (old_pid, s2.get("pid")))
    ok, _ = wait_text_contains("0")
    check("rerun_initial_zero", ok)

    # 原生弹窗：float 模式下 confirm()/prompt()+输入法必须真的能用
    dlg = call("vdisplay_run", timeout=90, path=DIALOG_DEVICE, mode="float")
    check("dialog_run_ok", bool(dlg.get("ok")), json.dumps(dlg, ensure_ascii=False)[:200])
    ok, texts = wait_text_contains("FLOAT_DIALOG_PROBE")
    check("dialog_tree_ready", ok, str(texts[:10]))

    click = call("vdisplay_click", timeout=40, target="text:OPEN_CONFIRM")
    check("open_confirm_click", bool(click.get("ok")), json.dumps(click, ensure_ascii=False)[:200])
    ok_btn, xml = ui_wait(serial, lambda t: t == "确定")
    has_dialog = "PROBE_CONFIRM" in xml
    check("native_confirm_dialog_shown", has_dialog and ok_btn is not None, str(ok_btn))
    if ok_btn:
        adb(serial, "shell", "input", "tap", str(ok_btn[0]), str(ok_btn[1]))
        ok, texts = wait_text_contains("confirm_ok")
        check("confirm_callback_state", ok, str(texts[:12]))

    click = call("vdisplay_click", timeout=40, target="text:OPEN_PROMPT")
    check("open_prompt_click", bool(click.get("ok")), json.dumps(click, ensure_ascii=False)[:200])
    time.sleep(0.8)
    xml = ui_xml(serial)
    m = re.search(r'class="android\.widget\.EditText"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml)
    if not m:
        m = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"[^>]*class="android\.widget\.EditText"', xml)
    check("prompt_has_edittext", m is not None and "PROBE_PROMPT" in xml)
    if m:
        a, b, c, dd = map(int, m.groups())
        adb(serial, "shell", "input", "tap", str((a + c) // 2), str((b + dd) // 2))
        time.sleep(0.8)
        adb(serial, "shell", "input", "text", "abc")
        time.sleep(0.4)
        ok_btn = ui_center(ui_xml(serial), lambda t: t == "确定")
        if ok_btn:
            adb(serial, "shell", "input", "tap", str(ok_btn[0]), str(ok_btn[1]))
        ok, texts = wait_text_contains("prompt:abc", timeout=10)
        check("prompt_callback_with_ime", ok, str(texts[:14]))

    if not args.keep:
        stop = call("vdisplay_stop", timeout=60)
        check("stop_ok", bool(stop.get("ok")) and bool(stop.get("stopped")),
              json.dumps(stop, ensure_ascii=False)[:200])
        time.sleep(0.6)
        st = call("vdisplay_status", timeout=30)
        check("stopped_no_session", (data_of(st) or {}).get("session") is None, str(st)[:300])

    print("SUMMARY passed=%d failed=%d" % (len(PASS), len(FAIL)))
    if FAIL:
        print("FAILED:", ", ".join(FAIL))
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
