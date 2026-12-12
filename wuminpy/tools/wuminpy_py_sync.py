#!/usr/bin/env python3
"""Sync Python source assets to the connected device without rebuilding.

Usage:
  python tools\\wuminpy_py_sync.py --all
  python tools\\wuminpy_py_sync.py --ui
  python tools\\wuminpy_py_sync.py --example --restart
"""

from __future__ import annotations

import argparse
import subprocess
import sys
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "com.wumin.wuminpy"
DEVICE_STAGE = "/data/local/tmp/wuminpy_dev"

SYNC_ITEMS = {
    "ui": ("python/src/main/assets/python/wumin_ui", "files/usr/lib/python3.14/wumin_ui"),
    "ui2": ("python/src/main/assets/python/wumin_ui2", "files/usr/lib/python3.14/wumin_ui2"),
    "core": ("python/src/main/assets/python/wumin", "files/usr/lib/python3.14/wumin"),
    "auto": ("python/src/main/assets/python/wumin_auto", "files/usr/lib/python3.14/wumin_auto"),
    "ai": ("python/src/main/assets/python/wumin_ai", "files/usr/lib/python3.14/wumin_ai"),
    "plugin": ("python/src/main/assets/python/wumin_plugin", "files/usr/lib/python3.14/wumin_plugin"),
    "inspector": (
        "python/src/main/assets/python/wumin_auto_inspector",
        "files/usr/lib/python3.14/wumin_auto_inspector",
    ),
    "example": ("python/src/main/assets/example", "files/usr/example"),
}


def run(command: list[str], *, check: bool = True) -> subprocess.CompletedProcess:
    print(f"$ {' '.join(command)}", flush=True)
    completed = subprocess.run(command, cwd=ROOT, capture_output=True, text=True, encoding="utf-8", errors="replace")
    if completed.stdout:
        print(completed.stdout.strip())
    if completed.stderr:
        print(completed.stderr.strip(), file=sys.stderr)
    if check and completed.returncode != 0:
        raise RuntimeError(f"command failed: {' '.join(command)}")
    return completed


def sync_item(name: str) -> None:
    source_rel, dest_rel = SYNC_ITEMS[name]
    source = ROOT / source_rel
    leaf = source.name
    if not source.exists():
        raise RuntimeError(f"source does not exist: {source}")

    remote_item = f"{DEVICE_STAGE}/{name}"
    run(["adb", "shell", "rm", "-rf", remote_item], check=False)
    run(["adb", "shell", "mkdir", "-p", remote_item])
    run(["adb", "push", str(source), f"{DEVICE_STAGE}/{name}"])
    run(
        [
            "adb",
            "shell",
            f"find {remote_item} -type d -name __pycache__ -exec rm -rf {{}} +",
        ],
        check=False,
    )

    # adb push creates either DEVICE_STAGE/name/<dirname> or DEVICE_STAGE/name
    # depending on the host directory name, so copy from the known leaf name.
    check = run(["adb", "shell", f"test -d {remote_item}/{leaf}"], check=False)
    remote_source = f"{remote_item}/{leaf}" if check.returncode == 0 else remote_item
    run(["adb", "shell", "run-as", PACKAGE, "rm", "-rf", dest_rel])
    run(["adb", "shell", "run-as", PACKAGE, "mkdir", "-p", dest_rel])
    run(
        [
            "adb",
            "shell",
            "run-as",
            PACKAGE,
            "cp",
            "-R",
            f"{remote_source}/.",
            f"{dest_rel}/",
        ]
    )
    run(
        [
            "adb",
            "shell",
            "run-as",
            PACKAGE,
            "rm",
            "-rf",
            f"{dest_rel}/__pycache__",
        ],
        check=False,
    )
    print(f"{name}: synced", flush=True)


def restart_app() -> None:
    run(["adb", "shell", "am", "force-stop", PACKAGE])
    run(["adb", "shell", "am", "start", "-n", f"{PACKAGE}/com.wumin.wuminpy.MainActivity"])


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--all", action="store_true", help="sync all Python source categories")
    parser.add_argument("--ui", action="store_true", help="sync wumin_ui only")
    parser.add_argument("--ui2", action="store_true", help="sync wumin_ui2 only")
    parser.add_argument("--core", action="store_true", help="sync wumin core only")
    parser.add_argument("--auto", action="store_true", help="sync wumin_auto only")
    parser.add_argument("--ai", action="store_true", help="sync wumin_ai only")
    parser.add_argument("--plugin", action="store_true", help="sync wumin_plugin only")
    parser.add_argument("--inspector", action="store_true", help="sync wumin_auto_inspector only")
    parser.add_argument("--example", action="store_true", help="sync example scripts only")
    parser.add_argument("--restart", action="store_true", help="restart WuminPy after sync")
    args = parser.parse_args()

    names = []
    if args.all:
        names = list(SYNC_ITEMS)
    else:
        if args.ui:
            names.append("ui")
        if args.ui2:
            names.append("ui2")
        if args.core:
            names.append("core")
        if args.example:
            names.append("example")
        if args.auto:
            names.append("auto")
        if args.ai:
            names.append("ai")
        if args.plugin:
            names.append("plugin")
        if args.inspector:
            names.append("inspector")

    if not names:
        parser.error("choose at least one sync target, or use --all")

    try:
        run(["adb", "shell", "mkdir", "-p", DEVICE_STAGE])
        for name in names:
            sync_item(name)
        run(["adb", "shell", "rm", "-rf", DEVICE_STAGE], check=False)
        if args.restart:
            restart_app()
        return 0
    except Exception as exc:
        print(f"\nERROR: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
