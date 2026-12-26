#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""共享缓冲区原型运行器：把 shared_buffer_code.py 下发到 App 内嵌解释器执行。

用法:
    python tests/bridge/run_shared_buffer.py

前置同 run_bench.py（App 已开 MCP、adb forward 8099、token 可由 device.py 读到）。
"""
import json
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import device  # noqa: E402


def main():
    device.ensure_forward()
    code = open(os.path.join(HERE, "shared_buffer_code.py"), encoding="utf-8").read()
    r = device.call("python_eval", engine="app", code=code, timeout_ms=300000, timeout=360)
    out = (r.get("output") or "").strip()
    payload = ""
    for line in out.splitlines():
        if line.startswith("SHARED_JSON="):
            payload = line[len("SHARED_JSON="):]
    if not payload:
        print("没有拿到结果，原始输出:\n" + out[:2000] + "\n" + str(r.get("error")))
        return 1
    data = json.loads(payload)
    print(json.dumps(data, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    sys.exit(main())
