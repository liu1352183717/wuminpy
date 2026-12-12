#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""桥接长稳 soak 运行器：把 soak_code.py 下发到 App 内嵌解释器执行。

用法:
    python3 run_soak.py --rounds 30 --proxies 50 --out soak.json

前置：App 已开启 MCP 服务，PC 上已 adb forward tcp:8099 tcp:8099。
"""
import argparse
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
if HERE not in sys.path:
    sys.path.insert(0, HERE)
import device  # noqa: E402


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--rounds", type=int, default=20)
    ap.add_argument("--proxies", type=int, default=50)
    ap.add_argument("--label", default="soak")
    ap.add_argument("--out", default="")
    ap.add_argument("--timeout-ms", type=int, default=600000)
    args = ap.parse_args()

    device.ensure_forward()
    with open(os.path.join(HERE, "soak_code.py"), encoding="utf-8") as f:
        code = f.read()
    code = code.replace("__ROUNDS__", str(args.rounds)).replace("__PROXIES__", str(args.proxies))

    r = device.call("python_eval", engine="app", code=code, timeout_ms=args.timeout_ms)
    out = (r.get("output") or "").strip()
    payload = ""
    for line in out.splitlines():
        if line.startswith("SOAK_JSON="):
            payload = line[len("SOAK_JSON="):]
            break
    if not payload:
        print("未取得 soak 结果，原始输出：\n" + out[:2000])
        return 1
    data = json.loads(payload)
    print("==== BRIDGE SOAK [%s] ====" % args.label)
    print("rounds=%d proxies_per_round=%d total=%d ok=%s" % (
        data["rounds"], data["proxies_per_round"], data["total_proxies"], data["ok"]))
    for k, v in data["maxima"].items():
        print("  %-20s max=%-6d limit=%d" % (k, v, data["limits"][k]))
    if args.out:
        with open(args.out, "w", encoding="utf-8") as f:
            json.dump(data, f, ensure_ascii=False, indent=1)
        print("saved: " + args.out)
    return 0 if data.get("ok") else 1


if __name__ == "__main__":
    sys.exit(main())
