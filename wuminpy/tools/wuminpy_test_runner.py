#!/usr/bin/env python3
"""Local WuminPy test orchestrator.

This script wraps the adb, Gradle, remote bridge, and report helpers into a
small set of repeatable commands for connected-device testing.
"""

from __future__ import annotations

import argparse
import json
import shutil
import subprocess
import sys
import time
from pathlib import Path
from typing import Any


ROOT = Path(__file__).resolve().parents[1]
REMOTE = ROOT / "tools" / "wuminpy_remote.py"
PLAN = ROOT / "docs" / "archive" / "local-test-plan.md"
MANIFEST = ROOT / "tools" / "example_manifest.json"
APK = ROOT / "app" / "build" / "outputs" / "apk" / "debug" / "app-debug.apk"
EXAMPLE = ROOT / "python" / "src" / "main" / "assets" / "example" / "01_basics" / "00_smoke_basic.py"
EXAMPLE_DIR = ROOT / "python" / "src" / "main" / "assets" / "example"
PACKAGE = "com.wumin.wuminpy"
ACTIVITY = "com.wumin.wuminpy.MainActivity"
ACCESSIBILITY = "com.wumin.wuminpy/com.wumin.auto.PythonAccessibilityService"


def load_example_group(name: str) -> dict[str, Any]:
    manifest = json.loads(MANIFEST.read_text(encoding="utf-8"))
    return manifest.get("groups", {}).get(name, {})


def run(command: list[str], *, check: bool = True) -> subprocess.CompletedProcess:
    print(f"\n$ {' '.join(command)}", flush=True)
    completed = subprocess.run(
        command,
        cwd=ROOT,
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
    )
    if completed.stdout:
        print(completed.stdout.strip())
    if completed.stderr:
        print(completed.stderr.strip(), file=sys.stderr)
    if check and completed.returncode != 0:
        raise RuntimeError(f"command failed: {' '.join(command)}")
    return completed


def adb(*args: str, check: bool = True) -> str:
    completed = run(["adb", *args], check=check)
    return completed.stdout.strip()


def adb_quiet(*args: str, check: bool = True) -> str:
    completed = subprocess.run(
        ["adb", *args],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
    )
    if check and completed.returncode != 0:
        raise RuntimeError(f"adb command failed: adb {' '.join(args)}")
    return completed.stdout.strip()


def require_adb() -> None:
    if shutil.which("adb") is None:
        raise RuntimeError("adb is not available on PATH")
    devices = adb("devices")
    if "\tdevice" not in devices:
        raise RuntimeError("no authorized adb device attached")


def device_check() -> None:
    require_adb()
    model = adb("shell", "getprop", "ro.product.model")
    android = adb("shell", "getprop", "ro.build.version.release")
    abi = adb("shell", "getprop", "ro.product.cpu.abilist")
    print(f"\ndevice: model={model} android={android} abi={abi}")


def gradle_build() -> None:
    run([str(ROOT / "gradlew.bat"), ":app:assembleDebug", "--console=plain"])
    if not APK.exists():
        raise RuntimeError(f"APK was not generated: {APK}")


def install_debug() -> None:
    require_adb()
    run(["adb", "install", "-r", str(APK)])


def prepare_device() -> None:
    require_adb()
    adb("forward", "tcp:8080", "tcp:8080")
    adb(
        "shell",
        "pm",
        "grant",
        PACKAGE,
        "android.permission.READ_EXTERNAL_STORAGE",
        check=False,
    )
    adb(
        "shell",
        "pm",
        "grant",
        PACKAGE,
        "android.permission.WRITE_EXTERNAL_STORAGE",
        check=False,
    )
    adb(
        "shell",
        "settings",
        "put",
        "secure",
        "enabled_accessibility_services",
        ACCESSIBILITY,
    )
    adb("shell", "settings", "put", "secure", "accessibility_enabled", "1")
    adb("shell", "am", "start", "-n", f"{PACKAGE}/{ACTIVITY}")
    time.sleep(1)


def remote(command: str, *args: str) -> dict[str, Any]:
    completed = run(
        [sys.executable, str(REMOTE), "--launch-app", command, *args],
        check=False,
    )
    if completed.returncode != 0:
        raise RuntimeError(f"remote command failed: {command} {' '.join(args)}")
    stdout = completed.stdout.strip()
    if not stdout:
        raise RuntimeError(f"remote command produced no output: {command}")
    decoder = json.JSONDecoder()
    offset = 0
    while offset < len(stdout) and stdout[offset].isspace():
        offset += 1
    try:
        value, _ = decoder.raw_decode(stdout[offset:])
        return value
    except json.JSONDecodeError as exc:
        raise RuntimeError(f"invalid remote output for {command}: {stdout[offset:offset+300]}") from exc


def assert_ok(message: dict[str, Any], label: str) -> None:
    if not message.get("ok"):
        raise RuntimeError(f"{label} failed: {message.get('error') or message}")
    print(f"{label}: ok")


def smoke() -> None:
    require_adb()
    prepare_device()

    assert_ok(remote("ping"), "ping")
    assert_ok(remote("device"), "device")
    assert_ok(remote("list"), "list_scripts")
    assert_ok(remote("push", str(EXAMPLE), "smoke_basic.py"), "push_file")

    run_result = remote("run", "smoke_basic.py")
    assert_ok(run_result, "run_script")

    time.sleep(2)
    logs = remote("logs", "--lines", "50")
    assert_ok(logs, "script_logs")
    log_text = json.dumps(logs, ensure_ascii=False)
    if "SMOKE_BASIC_OK" not in log_text:
        raise RuntimeError("smoke marker SMOKE_BASIC_OK was not found in script logs")
    print("smoke marker: ok")

    out_dir = ROOT / "build" / "reports"
    out_dir.mkdir(parents=True, exist_ok=True)
    ui_file = out_dir / "ui_tree_smoke.json"
    ui_result = remote("ui-tree", "--file", str(ui_file))
    if ui_result.get("ok"):
        print("ui_tree: ok")
    else:
        print(f"ui_tree warning: {ui_result.get('error')}")


def reports() -> None:
    run([sys.executable, str(ROOT / "tools" / "wuminpy_permission_audit.py")])
    run([sys.executable, str(ROOT / "tools" / "wuminpy_apk_report.py")])
    run([sys.executable, str(ROOT / "tools" / "wuminpy_script_inventory.py")])


def regression() -> None:
    stages = [
        ("python_quality", lambda: run([sys.executable, str(ROOT / "tools" / "wuminpy_quality_gate.py"), "python"])),
        ("packaging_policy", lambda: run([sys.executable, str(ROOT / "tools" / "check_packaging_policy.py")])),
        ("smoke", smoke),
        ("examples", device_examples),
        ("extended", device_extended_examples),
        ("optional", device_optional_examples),
        ("ui", device_ui_smoke),
        ("ui_gallery", device_ui_gallery),
        ("reports", reports),
        ("stop_all", lambda: remote("stop-all")),
    ]
    results = []
    started = time.time()
    for name, callback in stages:
        stage_started = time.time()
        try:
            callback()
            results.append({"name": name, "ok": True, "duration_seconds": round(time.time() - stage_started, 2)})
        except Exception as exc:
            results.append(
                {
                    "name": name,
                    "ok": False,
                    "duration_seconds": round(time.time() - stage_started, 2),
                    "error": str(exc),
                }
            )
    summary = {
        "total": len(results),
        "passed": sum(1 for item in results if item["ok"]),
        "failed": sum(1 for item in results if not item["ok"]),
        "duration_seconds": round(time.time() - started, 2),
        "stages": results,
    }
    out_dir = ROOT / "build" / "reports"
    out_dir.mkdir(parents=True, exist_ok=True)
    json_path = out_dir / "regression_summary.json"
    json_path.write_text(json.dumps(summary, ensure_ascii=False, indent=2), encoding="utf-8")
    md_path = out_dir / "regression_summary.md"
    md_path.write_text(
        "\n".join(
            [
                "# WuminPy Regression Summary",
                "",
                f"- Total stages: {summary['total']}",
                f"- Passed: {summary['passed']}",
                f"- Failed: {summary['failed']}",
                f"- Duration: {summary['duration_seconds']}s",
                "",
            ]
        ),
        encoding="utf-8",
    )
    print(f"regression_summary: {summary}")
    if summary["failed"]:
        raise RuntimeError("regression failed: " + ", ".join(item["name"] for item in results if not item["ok"]))


def device_examples() -> None:
    require_adb()
    prepare_device()
    example_dir = EXAMPLE_DIR
    remote_prefix = "_wuminpy_examples"
    group = load_example_group("examples")

    testlib_rel = group.get("testlib_jar")
    if testlib_rel:
        assert_ok(remote("push", str(example_dir / testlib_rel), f"{remote_prefix}/{testlib_rel}"), "push testlib.jar")
    run_device_example_set(group.get("scripts", []), example_dir, remote_prefix)


def device_extended_examples() -> None:
    require_adb()
    prepare_device()
    example_dir = EXAMPLE_DIR
    remote_prefix = "_wuminpy_extended"
    group = load_example_group("extended")

    testlib_rel = group.get("testlib_jar")
    if testlib_rel:
        assert_ok(remote("push", str(example_dir / testlib_rel), f"{remote_prefix}/{testlib_rel}"), "push testlib.jar")
    run_device_example_set(group.get("scripts", []), example_dir, remote_prefix)


def device_optional_examples() -> None:
    require_adb()
    prepare_device()
    example_dir = EXAMPLE_DIR
    remote_prefix = "_wuminpy_optional"
    group = load_example_group("optional")

    demo_apk = group.get("demo_apk")
    if demo_apk:
        demo_remote_dir = Path(group["scripts"][0]["name"]).parent.as_posix()
        assert_ok(
            remote("push", str(ROOT / demo_apk), f"{remote_prefix}/{demo_remote_dir}/demo.apk"),
            "push demo.apk",
        )
    run_device_example_set(group.get("scripts", []), example_dir, remote_prefix)


def device_ui_smoke() -> None:
    require_adb()
    prepare_device()
    run_ui_group("ui", "_wuminpy_ui")


def device_ui_gallery() -> None:
    require_adb()
    prepare_device()
    run_ui_group("ui_gallery", "_wuminpy_ui_gallery")


def run_ui_group(group_name: str, remote_prefix: str) -> None:
    example_dir = EXAMPLE_DIR
    group = load_example_group(group_name)
    entries = group.get("scripts", [])
    if not entries:
        raise RuntimeError(f"{group_name} manifest has no scripts")
    expected_activity = group.get("activity", "com.wumin.ui.PythonUIActivity")
    failures = []

    for entry in entries:
        script = entry["name"]
        print(f"\n=== ui example {script} ===")
        remote_name = f"{remote_prefix}/{script}"
        try:
            assert_ok(remote("push", str(example_dir / script), remote_name), f"push {script}")
            assert_ok(remote("run", remote_name), f"run {script}")
            time.sleep(float(entry.get("timeout", 3)))

            activity_state = adb_quiet("shell", "dumpsys", "activity", "activities")
            resumed = [
                line
                for line in activity_state.splitlines()
                if "topResumedActivity" in line or "mResumedActivity" in line
            ]
            if not any(expected_activity in line for line in resumed):
                failures.append(f"{script}: PythonUIActivity was not resumed")
                continue
            print("ui activity: ok")

            marker = entry.get("marker")
            if marker:
                search = remote("search-logs", "--text", marker, "--lines", "1000")
                if search.get("ok") and search.get("data", {}).get("found"):
                    print(f"{script}: marker ok")
                else:
                    failures.append(f"{script}: marker {marker} not found")
        except Exception as exc:
            failures.append(f"{script}: {exc}")
        finally:
            remote("stop-all")
            adb_quiet("shell", "input", "keyevent", "4", check=False)

    if failures:
        raise RuntimeError("device UI failures: " + "; ".join(failures))
    print(f"{group_name}: {len(entries)} UI examples passed")


def run_device_example_set(entries: list[dict[str, Any]], example_dir: Path, remote_prefix: str) -> None:
    failures = []

    for entry in entries:
        name = entry["name"]
        marker = entry.get("marker")
        print(f"\n=== example {name} ===")
        local = example_dir / name
        remote_name = f"{remote_prefix}/{name}"
        assert_ok(remote("push", str(local), remote_name), f"push {name}")
        run_result = remote("run", remote_name)
        assert_ok(run_result, f"run {name}")
        time.sleep(float(entry.get("timeout", 3)))
        if not marker:
            print(f"{name}: no marker configured")
            continue
        search = remote("search-logs", "--text", marker, "--lines", "1000")
        if search.get("ok") and search.get("data", {}).get("found"):
            print(f"{name}: marker ok")
        else:
            failures.append(name)
            print(f"{name}: marker {marker} not found")

    if failures:
        raise RuntimeError("device example failures: " + ", ".join(failures))
    print("DEVICE_EXAMPLES_OK")


def full() -> None:
    device_check()
    gradle_build()
    install_debug()
    regression()


def plan() -> None:
    if not PLAN.exists():
        raise RuntimeError(f"plan file not found: {PLAN}")
    print(PLAN.read_text(encoding="utf-8"))


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument(
        "command",
        choices=["plan", "device-check", "build-install", "prepare", "smoke", "examples", "extended", "optional", "ui", "ui-gallery", "reports", "regression", "full"],
    )
    args = parser.parse_args()
    commands = {
        "plan": plan,
        "device-check": device_check,
        "build-install": lambda: (gradle_build(), install_debug()),
        "prepare": prepare_device,
        "smoke": smoke,
        "examples": device_examples,
        "extended": device_extended_examples,
        "optional": device_optional_examples,
        "ui": device_ui_smoke,
        "ui-gallery": device_ui_gallery,
        "reports": reports,
        "regression": regression,
        "full": full,
    }
    try:
        commands[args.command]()
        return 0
    except Exception as exc:
        print(f"\nERROR: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
