#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""桥接微基准回归门禁：三轮取中位数，再与签入基线比较。

用法:
    python3 check_bench_regression.py --self-test
    python3 check_bench_regression.py --current bench1.json bench2.json bench3.json --out check.json

阈值默认来自 bench_baseline.json 的 max_regression_pct（20% = ±15% 设备抖动
+ 5% 余量）。只把「中位数明显变慢」当失败；变快不阻断。
"""
import argparse
import json
import statistics
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
DEFAULT_BASELINE = HERE / "bench_baseline.json"


def metrics_of(data):
    if isinstance(data, dict) and "metrics" in data and isinstance(data["metrics"], dict):
        data = data["metrics"]
    if not isinstance(data, dict):
        raise ValueError("bench 数据必须是 dict")
    out = {}
    for k, v in data.items():
        if isinstance(v, bool):
            continue
        if isinstance(v, (int, float)):
            out[str(k)] = float(v)
    return out


def load(path):
    return metrics_of(json.loads(Path(path).read_text(encoding="utf-8")))


def median_metrics(paths):
    per_metric = {}
    for p in paths:
        for k, v in load(p).items():
            per_metric.setdefault(k, []).append(v)
    return {k: statistics.median(vals) for k, vals in per_metric.items()}, per_metric


def compare(baseline, current, max_regression_pct):
    missing = sorted(set(baseline) - set(current))
    rows = []
    for name, base in sorted(baseline.items()):
        if base <= 0:
            raise ValueError("基线值必须为正: %s=%r" % (name, base))
        now = current.get(name)
        if now is None:
            continue
        delta_pct = (now - base) / base * 100.0
        rows.append({
            "name": name,
            "baseline_us": round(base, 3),
            "current_us": round(now, 3),
            "delta_pct": round(delta_pct, 2),
            "regression": delta_pct > max_regression_pct,
        })
    failed = [r for r in rows if r["regression"]]
    return {
        "ok": not failed and not missing,
        "max_regression_pct": max_regression_pct,
        "missing_metrics": missing,
        "failed": failed,
        "rows": rows,
    }


def self_test():
    base = {"static_noargs": 1.888, "static_int2": 1.610, "constructor": 4.166}
    good_runs = [
        {"static_noargs": 1.950, "static_int2": 1.620, "constructor": 4.300},
        {"static_noargs": 1.910, "static_int2": 1.630, "constructor": 4.280},
        {"static_noargs": 1.930, "static_int2": 1.615, "constructor": 4.310},
    ]
    bad_runs = [
        {"static_noargs": 2.500, "static_int2": 1.620, "constructor": 4.300},
        {"static_noargs": 2.520, "static_int2": 1.630, "constructor": 4.280},
        {"static_noargs": 2.510, "static_int2": 1.615, "constructor": 4.310},
    ]
    good, _ = median_of_dicts(good_runs)
    bad, _ = median_of_dicts(bad_runs)
    ok_good = compare(base, good, 20.0)["ok"]
    ok_bad = compare(base, bad, 20.0)["ok"]
    if not ok_good or ok_bad:
        print("FAIL self-test: good=%s bad=%s" % (ok_good, ok_bad))
        return 1
    print("PASS self-test: 三轮正常波动放行，中位数 +33% 回归拦截")
    return 0


def median_of_dicts(dicts):
    per_metric = {}
    for d in dicts:
        for k, v in d.items():
            per_metric.setdefault(k, []).append(float(v))
    return {k: statistics.median(vals) for k, vals in per_metric.items()}, per_metric


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--baseline", default=str(DEFAULT_BASELINE))
    ap.add_argument("--current", nargs="+", default=[])
    ap.add_argument("--max-regression", type=float, default=None)
    ap.add_argument("--out", default="")
    ap.add_argument("--self-test", action="store_true")
    args = ap.parse_args()

    if args.self_test:
        return self_test()
    if not args.current:
        print("需要 --current 或 --self-test")
        return 2
    try:
        baseline_doc = json.loads(Path(args.baseline).read_text(encoding="utf-8"))
        base = metrics_of(baseline_doc)
        current, per_metric = median_metrics(args.current)
        threshold = args.max_regression
        if threshold is None:
            threshold = float(baseline_doc.get("max_regression_pct", 20))
        result = compare(base, current, threshold)
        result["baseline"] = args.baseline
        result["current_files"] = args.current
        result["runs_count"] = len(args.current)
        result["current_median_us"] = {k: round(v, 3) for k, v in current.items()}
        result["per_metric_runs"] = {k: [round(x, 3) for x in vals]
                                      for k, vals in per_metric.items()}
    except (OSError, ValueError, json.JSONDecodeError) as exc:
        print("bench 检查失败: %r" % (exc,))
        return 2

    print("bench gate: runs=%d threshold=%.1f%%" % (result["runs_count"], threshold))
    for r in result["rows"]:
        flag = "REGRESSION" if r["regression"] else "ok"
        print("  %-16s base=%7.3f median=%7.3f %+6.2f%% %s" % (
            r["name"], r["baseline_us"], r["current_us"], r["delta_pct"], flag))
    if result["missing_metrics"]:
        print("缺失指标: %s" % ", ".join(result["missing_metrics"]))
    print("bench gate: %s" % ("PASS" if result["ok"] else "FAIL"))
    if args.out:
        Path(args.out).write_text(json.dumps(result, ensure_ascii=False, indent=1) + "\n",
                                  encoding="utf-8")
        print("saved: " + args.out)
    return 0 if result["ok"] else 1


if __name__ == "__main__":
    sys.exit(main())
