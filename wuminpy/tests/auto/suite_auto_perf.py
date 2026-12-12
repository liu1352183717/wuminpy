# -*- coding: utf-8 -*-
"""无障碍性能：1200+ 节点页面上的选择器与等待耗时。"""
import json
import time

import wumin_auto as auto

RESULT = "/sdcard/PYScripts/auto_suite_perf.json"
out = {"checks": [], "metrics": {}}


def metric(name, fn, repeats=1):
    ts = []
    for _ in range(repeats):
        t = time.perf_counter()
        fn()
        ts.append((time.perf_counter() - t) * 1000)
    val = round(sum(ts) / len(ts), 1) if ts else 0
    out["metrics"][name] = val
    return val


def check(name, ok, detail=""):
    out["checks"].append({"name": name, "ok": bool(ok), "detail": str(detail)[:120]})


try:
    check("service", auto.is_service_ready())
    time.sleep(1.5)

    nodes = auto.classContains("").find()
    out["nodes"] = len(nodes)
    check("nodes_1000+", len(nodes) >= 1000, "nodes=%d" % len(nodes))

    metric("find_all_ms", lambda: auto.classContains("").find(), 3)
    metric("find_one_exact_ms", lambda: auto.text("PERF_ITEM_150").findOne(), 3)
    metric("find_contains_ms", lambda: auto.textContains("PERF_ITEM_15").findOne(), 3)
    metric("find_many_ms", lambda: auto.textStartsWith("PERF_ITEM_").find(), 1)
    metric("find_class_ms", lambda: auto.classContains("TextView").find(), 1)

    t0 = time.time()
    found = auto.text("PERF_ITEM_299").findOne(timeout=1500)
    out["metrics"]["wait_found_ms"] = round((time.time() - t0) * 1000, 1)
    check("wait_found", found is not None)

    t0 = time.time()
    missing = auto.text("NOT_EXIST_PERF").findOne(timeout=500)
    elapsed = (time.time() - t0) * 1000
    out["metrics"]["wait_missing_ms"] = round(elapsed, 1)
    check("wait_timeout_accuracy", missing is None and 400 <= elapsed <= 1500,
          "elapsed=%.0f" % elapsed)

    out["ok_count"] = sum(1 for c in out["checks"] if c["ok"])
    out["total"] = len(out["checks"])
except Exception as e:
    out["error"] = "%s: %s" % (type(e).__name__, str(e)[:200])

try:
    open(RESULT, "w").write(json.dumps(out, ensure_ascii=False))
except Exception:
    pass
print(json.dumps({"nodes": out.get("nodes"), "metrics": out.get("metrics")}, ensure_ascii=False))
