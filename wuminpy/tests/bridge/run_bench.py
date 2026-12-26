#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""桥接微基准运行器：把 bench_code.py 下发到 App 内嵌解释器执行并打印结果。

用法:
    python run_bench.py                # 标签自动取当前 .so 大小
    python run_bench.py old            # 自定义标签（便于新旧对比）
    python run_bench.py old --out old.json

前置：
    - App 已开启 MCP 服务
    - PC 上已 `adb forward tcp:8099 tcp:8099`
    - token 见 device.py 的解析顺序（可设 WUMIN_TOKEN）

对比两次结果:
    python run_bench.py new
    python run_bench.py old
    # 输出会另存为 %TEMP%/bench_<label>.json，可直接 diff
"""
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import device  # noqa: E402


def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    label = args[0] if args else "run"
    out_path = None
    for i, a in enumerate(sys.argv):
        if a == "--out" and i + 1 < len(sys.argv):
            out_path = sys.argv[i + 1]

    device.ensure_forward()
    code = open(os.path.join(os.path.dirname(os.path.abspath(__file__)),
                             "bench_code.py"), encoding="utf-8").read()

    r = device.call("python_eval", engine="app", code=code, timeout_ms=300000)
    out = (r.get("output") or "").strip()
    payload = ""
    for line in out.splitlines():
        if line.startswith("BENCH_JSON="):
            payload = line[len("BENCH_JSON="):]
    if not payload:
        print("未取得基准结果，原始输出：\n" + out[:2000])
        return 1

    data = json.loads(payload)
    print("\n==== BRIDGE BENCH [%s]  (us/call) ====" % label)
    for k, v in data.items():
        print("  %-16s %8.3f" % (k, v))

    if not out_path:
        out_path = os.path.join(HERE, ".bench", "last.json")
    os.makedirs(os.path.dirname(out_path), exist_ok=True)
    json.dump(data, open(out_path, "w", encoding="utf-8"), ensure_ascii=False, indent=1)
    print("saved: " + out_path)
    # 供 verify.py 之类的上层脚本机器读取（人类看的表格在上面）
    print("BENCH_JSON=" + json.dumps(data, ensure_ascii=False))
    return 0


if __name__ == "__main__":
    sys.exit(main())
