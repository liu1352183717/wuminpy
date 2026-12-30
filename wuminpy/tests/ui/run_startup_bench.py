"""Drive the real-window startup benchmark on a connected Android device.

Usage:
    python tests/ui/run_startup_bench.py --serial 4306def2 --scene texts \
        --modes sync,progressive --runs 20 --warmup 1

For every scenario the script pushes `bench_ui_startup.ui.py`, writes
`/sdcard/PYScripts/ui_startup_cfg.json`, launches the script through the device
MCP server (port 8099) and collects `/sdcard/PYScripts/ui_startup_runs.jsonl`.
Cold runs force-stop the app before launching; warm runs reuse the host app (each UI script has its own process).
Prewarmed runs also wait for an idle interpreter and require confirmation from
the child process. Check the prewarmed count when comparing other phases.
The summary (median/p95/max/min) is written to tests/ui/results/.
"""
import argparse
import json
import math
import os
import statistics
import subprocess
import sys
import tempfile
import time

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
sys.path.insert(0, os.path.join(ROOT, "tests", "bridge"))
import device  # noqa: E402

PKG = "com.wumin.wuminpy"
MAIN = PKG + "/.MainActivity"
SCRIPT_LOCAL = os.path.join(HERE, "bench_ui_startup.ui.py")
SCRIPT_DEVICE = "/sdcard/PYScripts/bench_ui_startup.ui.py"
CFG_DEVICE = "/sdcard/PYScripts/ui_startup_cfg.json"
OUT_DEVICE = "/sdcard/PYScripts/ui_startup_runs.jsonl"

METRICS = [
    "app_init", "run_enter", "host_created", "back_ready", "host_ready",
    "mount_start", "state_restored", "builder_start", "root_built", "prepare", "probe_prepared",
        "bind", "lp_ready", "attach_lp", "attach", "attach_probe", "frame_scheduled", "probe_started",
    "first_frame", "first_draw", "first_interactive", "mount_done",
    ]

HOST_INIT_KEYS = [
    "context", "handler", "density", "proxy_class", "proxy_instances",
    "choreographer", "set_sink", "total",
]

DELTA_PAIRS = [
    ("app_init", "run_enter", "imports_theme_scope"),
    ("run_enter", "host_created", "host_ctor"),
    ("host_created", "back_ready", "enable_back"),
    ("back_ready", "host_ready", "scope_bind"),
    ("host_ready", "mount_start", "loop_boot"),
    ("mount_start", "state_restored", "restore_state"),
    ("state_restored", "builder_start", "router_pre"),
    ("builder_start", "root_built", "builder_and_host"),
    ("root_built", "prepare", "prepare_tree"),
    ("prepare", "probe_prepared", "probe_prepare"),
    ("probe_prepared", "bind", "bind_reactive"),
        ("bind", "lp_ready", "lp_build"),
        ("lp_ready", "attach", "set_content"),
        ("bind", "attach_lp", "attach_lp_sync"),
        ("attach_lp", "attach", "set_content_sync"),
    ("attach", "attach_probe", "frame_and_probe_start"),
    ("attach_probe", "first_frame", "wait_first_frame"),
    ("attach_probe", "first_draw", "wait_first_draw"),
    ("first_draw", "first_interactive", "post_draw"),
    ("first_interactive", "mount_done", "mount_tail"),
]


def _sh(adb, cmd, timeout=30):
    return subprocess.run(
        adb + ["shell", cmd], capture_output=True, text=True,
        encoding="utf-8", errors="replace", timeout=timeout, check=True,
    ).stdout


def _push(adb, local, remote):
    subprocess.run(adb + ["push", local, remote], capture_output=True, timeout=60, check=True)


def _read_result(adb, run_id):
    txt = _sh(adb, "if [ -f " + OUT_DEVICE + " ]; then tail -n 1 " + OUT_DEVICE + "; fi")
    try:
        rec = json.loads(txt)
    except json.JSONDecodeError:
        return None  # The script may still be appending this line.
    return rec if isinstance(rec, dict) and rec.get("run") == run_id else None


def _write_cfg(adb, mode, scene, run_id, budget_ms, async_probe):
    payload = json.dumps(
        {"mode": mode, "scene": scene, "run": run_id, "budget_ms": budget_ms, "async_probe": async_probe}
    )
    with tempfile.TemporaryDirectory() as tmp:
        path = os.path.join(tmp, "cfg.json")
        with open(path, "w", encoding="utf-8") as f:
            f.write(payload)
        _push(adb, path, CFG_DEVICE)


def _wait_host(adb, require_warmup=False):
    # Retry only a read. A lost response to python_run must not start a duplicate.
    deadline = time.monotonic() + 15.0
    refresh_at = time.monotonic() + 2.0
    refreshed = False
    while True:
        try:
            snapshot = device.call("runtime_list_processes", timeout=3)
            roles = snapshot["roles"]
        except Exception:
            if time.monotonic() >= deadline:
                raise
        else:
            if not roles.get("ui_script") and (not require_warmup or snapshot.get("uiWarmup") == "ready"):
                # This snapshot precedes python_run. The child may finish
                # preparing before Activity.onCreate actually claims it.
                return snapshot.get("uiWarmup", "unknown")
            # The idle lease expires after 60 s. Starting an already foreground
            # Activity again does not deliver a new visibility transition.
            if (require_warmup and not refreshed and time.monotonic() >= refresh_at
                    and not roles.get("ui_script") and snapshot.get("uiWarmup") == "idle"):
                refreshed = True
                _sh(adb, "input keyevent KEYCODE_HOME")
                try:
                    while time.monotonic() < deadline:
                        processes = device.call("runtime_list_processes", timeout=3)["processes"]
                        if any(p["role"] == "main" and p["importance"] > 100 for p in processes):
                            break
                        time.sleep(.15)
                finally:
                    _sh(adb, "am start -W -n " + MAIN)
            if time.monotonic() >= deadline:
                raise RuntimeError("UI unavailable, warmup=%s roles=%s" % (snapshot.get("uiWarmup"), roles))
        time.sleep(0.2)


def _wait_exit(script_id):
    deadline = time.monotonic() + 6
    while time.monotonic() < deadline:
        tasks = device.call("runtime_list_tasks", limit=8, timeout=4)["tasks"]
        task = next((t for t in tasks if t["id"] == script_id), None)
        if task and task.get("finishedAtMs"):
            if task.get("state") != "FINISHED":
                raise RuntimeError("script %s exited with %s" % (script_id, task.get("state")))
            return task
        time.sleep(0.15)
    raise RuntimeError("script did not exit: %s" % script_id)


def _launch_timings(task, rec):
    # The runtime timestamps and script markers share the device wall clock.
    # The app's own stage durations use a monotonic clock relative to App().
    created = task.get("createdAtMs")
    ready = task.get("startedAtMs")
    entry = rec.get("script_entry_ms")
    app = rec.get("app_entry_ms")
    if not all((created, ready, entry, app)) or not created <= ready <= entry <= app:
        raise ValueError("missing or unordered device timestamps")
    launch = {
        "task_to_ready": ready - created,
        "ready_to_script": entry - ready,
        "task_to_script": entry - created,
        "script_to_app": app - entry,
        "ui_import": rec["ui_import_ms"],
    }
    for stage in ("first_draw", "first_interactive", "mount_done"):
        launch["task_to_" + stage] = app - created + rec["timings_ms"][stage]
        launch["script_to_" + stage] = app - entry + rec["timings_ms"][stage]
    if rec["scene"] in ("scroll_form", "lazy_form", "batch_form", "auto_form"):
        launch["task_to_viewport_ready"] = app - created + rec["timings_ms"]["viewport_ready"]
    return launch


def _one_run(adb, mode, scene, run_id, budget_ms, phase, async_probe):
    if phase == "cold":
        _sh(adb, "am force-stop " + PKG)
        time.sleep(0.2)
        _sh(adb, "am start -n " + MAIN)
    _write_cfg(adb, mode, scene, run_id, budget_ms, async_probe)
    started = time.monotonic()
    warmup_before_run = _wait_host(adb, phase == "prewarmed")
    resp = device.call("python_run", path=SCRIPT_DEVICE, timeout=10)
    if not resp.get("scriptId"):
        return {"error": "launch failed: " + str(resp)[:300]}
    deadline = started + 25.0
    while time.monotonic() < deadline:
        rec = _read_result(adb, run_id)
        if rec is not None:
            rec["phase"] = phase
            rec["wall_ms"] = (time.monotonic() - started) * 1000.0
            task = _wait_exit(resp["scriptId"])
            rec["prewarmed"] = task.get("uiPrewarmed")
            rec["warmup_before_run"] = warmup_before_run
            if phase == "prewarmed" and rec["prewarmed"] is not True:
                rec.setdefault("error", "prewarmed process was not claimed")
            if (rec.get("scene") != scene or rec.get("mode") != mode or rec.get("async_probe") != async_probe
                    or rec.get("progressive") != (mode != "sync")
                    or (mode != "sync" and rec.get("mount_stats", {}).get("adaptive") != (mode == "adaptive"))
                    or not rec.get("frame_stats", {}).get("complete")
                    or not all(isinstance(rec.get("timings_ms", {}).get(k), (int, float))
                               for k in METRICS if k != "lp_ready")):
                rec.setdefault("error", "unexpected or incomplete startup sample")
            if not rec.get("error"):
                rec["launch_ms"] = _launch_timings(task, rec)
            return rec
        time.sleep(0.1)
    return {"error": "timeout waiting result", "phase": phase}


def _summarize(runs, name, source="timings_ms"):
    vals = []
    for run in runs:
        v = (run.get(source) or {}).get(name)
        if isinstance(v, (int, float)):
            vals.append(float(v))
    if not vals:
        return None
    vals.sort()
    return {
        "n": len(vals), "median": statistics.median(vals), "min": min(vals),
        "max": max(vals),
        "p95": vals[math.ceil(0.95 * len(vals)) - 1],
    }


def _group(runs, source, keys):
    return {k: stat for k in keys if (stat := _summarize(runs, k, source))}


def _delta_summary(runs):
    per_run = []
    for run in runs:
        t = run.get("timings_ms") or {}
        if not all(isinstance(t.get(k), (int, float)) for k in
                   {a for a, _, _ in DELTA_PAIRS} | {b for _, b, _ in DELTA_PAIRS}):
            continue
        per_run.append({"timings_ms": {
            name: float(t[b]) - float(t[a]) for a, b, name in DELTA_PAIRS
        }})
    return _group(per_run, "timings_ms", [name for _, _, name in DELTA_PAIRS])


def _print_deltas(deltas):
    for name, stat in deltas.items():
        print("  delta %-22s median=%7.2f p95=%7.2f max=%7.2f" % (
            name, stat["median"], stat["p95"], stat["max"]))


def _print_slices(slices):
    if not slices:
        return
    top = sorted(slices, key=lambda s: s.get("ms", 0.0), reverse=True)[:4]
    print("  slice_count=%d top_slices=" % len(slices) + ", ".join(
        "#%s@%sms:%.1fms(w%s,b%s)" % (
            s.get("i"), s.get("at_ms"), s.get("ms", 0.0),
            s.get("widgets"), s.get("batch_calls"))
        for s in top))
    print("  first_slices=" + ", ".join(
        "#%s:%.1fms(w%s)" % (s.get("i"), s.get("ms", 0.0), s.get("widgets"))
        for s in slices[:4]))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--serial", required=True)
    ap.add_argument("--scene", default="texts", choices=(
 "texts", "form", "mixed", "scroll_form", "lazy_form", "batch_form", "auto_form"))
    ap.add_argument("--phases", default="cold,warm")
    ap.add_argument("--modes", default="sync,progressive")
    ap.add_argument("--runs", type=int, default=20)
    ap.add_argument("--warmup", type=int, default=1)
    ap.add_argument("--budget-ms", type=float, default=8.0)
    ap.add_argument("--async-probe", action="store_true", help="exercise coroutine startup with a polling task")
    ap.add_argument("--out-dir", default=os.path.join(HERE, "results"))
    args = ap.parse_args()
    modes = args.modes.split(",")
    phases = args.phases.split(",")
    budgets = {"sync": 0.0, "progressive": args.budget_ms, "adaptive": args.budget_ms}
    if not set(modes) <= budgets.keys() or not set(phases) <= {"cold", "warm", "prewarmed"}:
        ap.error("use sync,progressive,adaptive and cold,warm,prewarmed")
    if args.runs < 1 or args.warmup < 0 or not math.isfinite(args.budget_ms) or args.budget_ms <= 0:
        ap.error("invalid run count, warmup or budget")
    os.environ["ANDROID_SERIAL"] = args.serial
    adb = ["adb", "-s", args.serial]
    os.makedirs(args.out_dir, exist_ok=True)
    subprocess.run(adb + ["forward", "tcp:%d" % device.PORT, "tcp:%d" % device.PORT], check=True)
    _push(adb, SCRIPT_LOCAL, SCRIPT_DEVICE)
    if phases[0] != "cold":
        _sh(adb, "am start -n " + MAIN)
    run_id = time.time_ns() // 1_000_000
    results = {}
    for mode in modes:
        for phase in phases:
            runs = []
            errors = []
            for i in range(args.warmup + args.runs):
                run_id += 1
                try:
                    rec = _one_run(adb, mode, args.scene, run_id, budgets[mode], phase, args.async_probe)
                except Exception as exc:
                    rec = {"error": str(exc), "run": run_id, "phase": phase}
                if rec.get("cfg_error") or "error" in rec:
                    print("failed", rec, flush=True)
                    errors.append(rec)
                    continue
                if i < args.warmup:
                    continue
                runs.append(rec)
            summary = _group(runs, "timings_ms", METRICS + ["viewport_ready"])
            launch_summary = _group(runs, "launch_ms", (
                "task_to_ready", "ready_to_script", "task_to_script", "script_to_app", "ui_import",
                "script_to_first_draw", "script_to_first_interactive", "script_to_mount_done",
                "task_to_first_draw", "task_to_first_interactive", "task_to_mount_done",
                "task_to_viewport_ready"))
            mount_summary = _group(runs, "mount_stats", (
                "widgets_built", "text_batched", "text_batch_calls",
                "tree_batched", "tree_batch_calls", "predicted_yields",
                "slices", "frames",
                "over_budget_slices", "dropped_frames", "max_unit_ms", "over_budget_units",
                "max_slice_ms", "total_ms", "root_build_ms", "attach_ms", "budget_yields",
                "containers", "atomic_subtrees"))
            frame_summary = _group(runs, "frame_stats", (
                "frame_callbacks", "missed_vsync_intervals", "max_frame_gap_ms", "refresh_hz",
                "viewport_max_gap_ms"))
            host_init_summary = _group(runs, "host_init", HOST_INIT_KEYS)
            deltas = _delta_summary(runs)
            slices = next((r.get("mount_stats", {}).get("slice_log", [])
                           for r in runs if r.get("mount_stats", {}).get("slice_log")), [])
            build_trace = next((r.get("build_trace", []) for r in runs if r.get("build_trace")), [])
            results[mode + "_" + phase] = {
                "n": len(runs), "summary": summary, "mount": mount_summary,
                "prewarmed": sum(r.get("prewarmed") is True for r in runs),
                "warmup_before_run": {state: sum(r["warmup_before_run"] == state for r in runs)
                                       for state in sorted({r["warmup_before_run"] for r in runs})},
                "launch_ms": launch_summary,
                "frame_stats": frame_summary, "errors": errors, "runs": runs,
                "host_init": host_init_summary, "deltas": deltas,
                "slice_log": slices, "build_trace": build_trace,
                "slow_units": next((r.get("mount_stats", {}).get("slow_units", [])
                                    for r in runs
                                    if r.get("mount_stats", {}).get("slow_units")), []),
            }
            print("%s %s %s: n=%d errors=%d" % (
                args.scene, mode, phase, len(runs), len(errors)))
            for k, v in summary.items():
                print("  %s median=%.2f p95=%.2f max=%.2f" % (k, v["median"], v["p95"], v["max"]))
            for group in (launch_summary, mount_summary, frame_summary):
                if group:
                    print("  " + ", ".join("%s=%.2f" % (k, v["median"]) for k, v in group.items()))
            if host_init_summary:
                print("  host_init: " + ", ".join(
                    "%s=%.2f" % (k, v["median"]) for k, v in host_init_summary.items()))
            if deltas:
                _print_deltas(deltas)
            if build_trace:
                print("  build_trace=" + json.dumps(build_trace, ensure_ascii=False))
            _print_slices(slices)
            slow = results[mode + "_" + phase]["slow_units"]
            if slow:
                print("  slow_units=" + ", ".join(
                    "%s(%s)=%.1fms" % (u.get("kind", "?"), u.get("label", "?"), u.get("ms", 0.0))
                    for u in slow[:8]))
            sys.stdout.flush()

    stamp = time.strftime("%Y%m%d_%H%M%S")
    out_path = os.path.join(args.out_dir, "startup_%s_%s.json" % (args.scene, stamp))
    with open(out_path, "w", encoding="utf-8", newline="\n") as f:
        json.dump({"scene": args.scene, "serial": args.serial, "async_probe": args.async_probe,
                   "budget_ms": args.budget_ms, "results": results}, f,
                  ensure_ascii=False, indent=2)
    print("wrote " + out_path)

    for phase in phases:
        baseline = results.get("sync_" + phase, {}).get("summary", {})
        for mode in modes:
            if mode == "sync":
                continue
            current = results[mode + "_" + phase]["summary"]
            for metric in ("first_frame", "first_draw", "first_interactive", "mount_done"):
                ref = baseline.get(metric, {}).get("median")
                if ref and metric in current:
                    change = (current[metric]["median"] / ref - 1) * 100
                    print("%s %s %s vs sync: %+.1f%%" % (phase, mode, metric, change))

    if any(item["errors"] for item in results.values()):
        raise SystemExit(1)


if __name__ == "__main__":
    main()
