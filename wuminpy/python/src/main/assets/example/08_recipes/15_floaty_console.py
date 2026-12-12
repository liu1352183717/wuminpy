# -*- coding: utf-8 -*-
"""配方：悬浮窗控制台——开始/停止一个后台循环任务。"""
import threading
import time

import wumin_ui.floaty as floaty
from wumin_ui import LinearLayout, TextView

INTERVAL = 1.0
state = {"running": False, "count": 0, "thread": None}


def _loop():
    while state["running"]:
        state["count"] += 1
        time.sleep(INTERVAL)


def start():
    if state["running"]:
        return
    state["running"] = True
    state["thread"] = threading.Thread(target=_loop, daemon=True)
    state["thread"].start()


def stop():
    state["running"] = False


def build(ctx):
    box = LinearLayout(ctx, "vertical")
    box.padding(24, 16)
    box.background_color(0xF01F2933)

    label = TextView(ctx, "空闲")
    label.text_size(15)
    label.text_color(0xFFFFFFFF)
    box.add_child(label)

    def refresh():
        label.text("运行中 · 已循环 %d 次" % state["count"]
                   if state["running"] else "已停止 · 共 %d 次" % state["count"])

    start_btn = TextView(ctx, "开始")
    start_btn.text_size(15)
    start_btn.text_color(0xFF64B5F6)
    start_btn.on_click(lambda: (start(), refresh()))
    box.add_child(start_btn)

    stop_btn = TextView(ctx, "停止")
    stop_btn.text_size(15)
    stop_btn.text_color(0xFFEF9A9A)
    stop_btn.on_click(lambda: (stop(), refresh()))
    box.add_child(stop_btn)

    refresh()
    return box


def main():
    if not floaty.check_permission():
        print("缺少悬浮窗权限，请在系统设置里授权后重跑")
        floaty.request_permission()
        return
    win = floaty.panel(build, title="任务控制台", x=60, y=300)
    print("控制台已显示，20 秒后自动关闭")
    time.sleep(20)
    stop()
    win.close()
    print("循环次数:", state["count"])


if __name__ == "__main__":
    main()
