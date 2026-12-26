#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""桥接压力测试运行器：把 stress_code.py 下发到 App 内嵌解释器执行。

用法:
    python run_stress.py                     # 默认 4 线程 / 10 万次回调 / 5000 对象
    python run_stress.py --threads 8 --callbacks 200000 --objects 8000
    python run_stress.py --out stress.json

前置同 run_bench.py：App 开着 MCP 服务、PC 已 `adb forward tcp:8099 tcp:8099`。
"""
import argparse
import json
import os
import sys
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import device  # noqa: E402

HERE = os.path.dirname(os.path.abspath(__file__))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--threads", type=int, default=4)
    ap.add_argument("--callbacks", type=int, default=100000)
    ap.add_argument("--objects", type=int, default=5000)
    ap.add_argument("--out", default=None)
    ap.add_argument("--no-restart", action="store_true",
                    help="复用现有会话，不重启 App 或停止会话")
    args = ap.parse_args()

    code = open(os.path.join(HERE, "stress_code.py"), encoding="utf-8").read()
    code = (code.replace("__THREADS__", str(args.threads))
                .replace("__CALLBACKS__", str(args.callbacks))
                .replace("__OBJECTS__", str(args.objects)))

    device.ensure_forward()
    if not args.no_restart:
        device.adb_shell("am force-stop com.wumin.wuminpy")
        time.sleep(1)
        device.adb_shell("am start -W -n com.wumin.wuminpy/.MainActivity")
        time.sleep(12)
        device.ensure_forward()
    try:
        return run_stress(args, code)
    finally:
        if not args.no_restart:
            stopped = device.call("python_session", action="stop")
            if not stopped.get("stopped"):
                raise RuntimeError("压力测试会话清理失败")


def run_stress(args, code):
    r = device.call("python_eval", engine="app", code=code,
                    timeout_ms=600000)
    out = (r.get("output") or "").strip()
    payload = ""
    for line in out.splitlines():
        if line.startswith("STRESS_JSON="):
            payload = line[len("STRESS_JSON="):]
    if not payload:
        print("未取得压力结果，原始输出：\n" + out[:2000])
        return 1

    data = json.loads(payload)
    cb = data.get("callback", {})
    st = data.get("native_refs", {})
    print("\n==== BRIDGE STRESS (%d threads, %d callbacks, %d objects) ===="
          % (args.threads, args.callbacks, args.objects))
    print("  回调吞吐      %8.1f ms / %6.1f us/call / %d calls/s"
          % (cb.get("wall_ms", 0), cb.get("per_call_us", 0), cb.get("calls_per_sec", 0)))
    print("  回调投递      %d / lost=%d errors=%s"
          % (cb.get("delivered", 0), cb.get("lost", 0), cb.get("errors")))
    print("  回调 RSS      %+d KB" % (cb.get("rss_after_kb", 0) - cb.get("rss_before_kb", 0)))
    print("  原生引用      %s 个，释放后剩余 %s 个，RSS 变化 %+d KB"
          % (st["live"], st["remaining"], st["rss_retained_after_gc_kb"]))

    out_path = args.out or os.path.join(HERE, ".bench", "last_stress.json")
    os.makedirs(os.path.dirname(out_path), exist_ok=True)
    json.dump(data, open(out_path, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    print("saved: " + out_path)
    print("STRESS_JSON=" + json.dumps(data, ensure_ascii=False))

    refs_ok = st["live"] == args.objects and st["remaining"] == 0
    before = st["diag_before"].get("jni_live_refs")
    if before is not None:
        refs_ok &= (st["diag_peak"]["jni_live_refs"] == before + args.objects
                    and st["diag_after_gc"]["jni_live_refs"] == before)
    rss_ok = (st.get("rss_growth_kb") or 0) < 51200
    ok = (cb.get("lost") == 0 and not cb.get("errors")
          and refs_ok and rss_ok)
    return 0 if ok else 2


if __name__ == "__main__":
    sys.exit(main())
