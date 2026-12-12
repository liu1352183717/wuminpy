#!/usr/bin/env python
"""Example directory syntax checker and safe smoke runner.

This runner avoids UI, accessibility gestures and network calls by default. It
is useful before packaging assets into the APK.
"""

import argparse
import ast
import runpy
from pathlib import Path


ROOT = Path(__file__).resolve().parent.parent

SAFE_RUN = [
    "01_basics/00_smoke_basic.py",
    "01_basics/01_thread_timer.py",
    "01_basics/07_errors_logging.py",
    "06_packaging/50_packaging_requirements.py",
]

SKIP_COMPILE_DIRS = {"__pycache__", "testlib"}


def iter_python_files():
    for path in sorted(ROOT.rglob("*.py")):
        if any(part in SKIP_COMPILE_DIRS for part in path.parts):
            continue
        yield path


def compile_all():
    failures = []
    for path in iter_python_files():
        try:
            ast.parse(path.read_text(encoding="utf-8"), filename=str(path))
            print("compile ok:", path.relative_to(ROOT), flush=True)
        except Exception as exc:
            failures.append((path, exc))
            print("compile fail:", path.relative_to(ROOT), repr(exc), flush=True)
    return failures


def run_safe_examples():
    failures = []
    for name in SAFE_RUN:
        try:
            print("\n--- run %s ---" % name, flush=True)
            runpy.run_path(str(ROOT / name), run_name="__main__")
        except Exception as exc:
            failures.append((name, exc))
            print("run fail:", name, repr(exc), flush=True)
    return failures


def main():
    parser = argparse.ArgumentParser(description="WuminPy example checker")
    parser.add_argument("--compile-only", action="store_true")
    parser.add_argument("--run-safe", action="store_true")
    args = parser.parse_args()

    compile_failures = compile_all()
    run_failures = [] if args.compile_only else run_safe_examples() if args.run_safe else []

    if compile_failures or run_failures:
        raise SystemExit("example checks failed")
    print("EXAMPLE_CHECKS_OK", flush=True)


if __name__ == "__main__":
    main()
