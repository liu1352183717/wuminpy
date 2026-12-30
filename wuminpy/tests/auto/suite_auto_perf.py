# -*- coding: utf-8 -*-
"""无障碍性能：1200+ 节点页面上的选择器与等待耗时。"""
import json
import time

import wumin.auto as auto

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

    # 大靶子全量列表多次调用：节点数量稳定，抽查节点 text/bounds 可访问
    counts = []
    last_nodes = []
    for _ in range(3):
        all_nodes = auto.classContains("").find()
        counts.append(len(all_nodes))
        last_nodes = all_nodes
    out["find_all_counts"] = counts
    check("find_all_stable", len(set(counts)) == 1 and counts[0] >= 1000,
          "counts=%r" % (counts,))
    sample = None
    for n in last_nodes:
        if n.text().startswith("PERF_ITEM_"):
            sample = n
            break
    sample_ok = False
    if sample is not None:
        b = sample.bounds()
        sample_ok = (isinstance(sample.text(), str)
                     and isinstance(b, dict)
                     and all(k in b for k in ("left", "top", "right", "bottom")))
    check("find_all_sample_usable", sample_ok,
          "text=%r" % (sample.text() if sample is not None else None))

    metric("find_all_ms", lambda: auto.classContains("").find(), 3)
    metric("find_one_exact_ms", lambda: auto.text("PERF_ITEM_150").findOne(), 3)
    metric("find_contains_ms", lambda: auto.textContains("PERF_ITEM_15").findOne(), 3)
    metric("find_many_ms", lambda: auto.textStartsWith("PERF_ITEM_").find(), 1)
    metric("find_class_ms", lambda: auto.classContains("TextView").find(), 1)

    bounds_ms = metric(
        "find_one_bounds_ms",
        lambda: auto.text("PERF_ITEM_150").bounds(0, 0, 1080, 3000).findOne(), 3)
    check("find_one_bounds_fast", bounds_ms < 150, "ms=%.1f" % bounds_ms)

    counter = []
    auto.textStartsWith("PERF_ITEM_").filter(
        lambda n: (counter.append(1) is None) or True).findOne()
    check("filter.short_circuit", len(counter) == 1,
          "calls=%d" % len(counter))

    t0 = time.time()
    filtered = auto.classContains("").filter(lambda n: False).findOne(timeout=80)
    filter_elapsed = time.time() - t0
    check("filter.timeout_budget",
          filtered is None and 0.03 <= filter_elapsed <= 0.30,
          "elapsed=%.3f" % filter_elapsed)

    snap_nodes = auto.classContains("").snapshot().find()
    snap_ok = len(snap_nodes) >= 1000
    snap_detail = "nodes=%d" % len(snap_nodes)
    if snap_ok:
        samples = (snap_nodes[0], snap_nodes[len(snap_nodes) // 2],
                   snap_nodes[-1])
        for idx, n in enumerate(samples):
            t = n.text()
            b = n.bounds()
            if not isinstance(t, str) or not isinstance(b, dict) or n.id is not None:
                snap_ok = False
                snap_detail = ("sample%d text_type=%s bounds_type=%s id=%r"
                               % (idx, type(t).__name__, type(b).__name__, n.id))
                break
    check("snapshot_full", snap_ok, snap_detail)

    late_counter = []

    def late_match(x):
        late_counter.append(1)
        return x.text() == "PERF_ITEM_250"

    t0 = time.time()
    late = auto.textStartsWith("PERF_ITEM_").filter(
        late_match).findOne()
    late_elapsed = time.time() - t0
    out["metrics"]["filter_pagination_late_ms"] = round(late_elapsed * 1000, 1)
    check("filter.pagination_late_match",
          late is not None and late.text() == "PERF_ITEM_250"
          and len(late_counter) == 251 and late_elapsed < 1.0,
          "text=%r calls=%d elapsed=%.3f"
          % (late.text() if late is not None else None,
             len(late_counter), late_elapsed))

    t0 = time.time()
    rejected = auto.textStartsWith("PERF_ITEM_").filter(
        lambda x: False).findOne(timeout=100)
    reject_elapsed = time.time() - t0
    check("filter.pagination_reject_timeout",
          rejected is None and 0.04 <= reject_elapsed <= 0.40,
          "elapsed=%.3f" % reject_elapsed)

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
