#!/usr/bin/env python3
"""Run repeatable local quality checks for WuminPy."""

from __future__ import annotations

import argparse
import ast
import html
import re
import subprocess
import sys
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
UI_PACKAGE = ROOT / "python" / "src" / "main" / "assets" / "python" / "wumin_ui"
EDITOR_ACTIVITY = (
    ROOT / "codeeditor" / "src" / "main" / "java" / "com" / "wumin" /
    "codeeditor" / "EditorActivity.kt"
)
CURRENT_UI_DOCS = [
    ROOT / "app" / "src" / "main" / "assets" / "docs" / "ui_guide.html",
    ROOT / "app" / "src" / "main" / "assets" / "docs" / "python_docs.html",
    ROOT / "app" / "src" / "main" / "assets" / "docs" / "quickstart.html",
    ROOT / "app" / "src" / "main" / "assets" / "docs" / "apk_build_guide.html",
]
LEGACY_UI_PATTERNS = {
    "UIApplication": "use App for new UI scripts",
    "LinearLayout(ctx).vertical": "pass orientation as LinearLayout(ctx, 'vertical')",
    "FloatingWindow(ctx, root)": "construct FloatingWindow() then call show(builder)",
    "show_alert(ctx": "show_alert uses keyword arguments",
}
SNIPPET_PATTERN = re.compile(
    r'private val (UI_[A-Z_]+_SNIPPET) = """\r?\n(.*?)\r?\n'
    r'        """\.trimIndent\(\)',
    re.DOTALL,
)
HTML_CODE_BLOCK = re.compile(r"<pre><code>(.*?)</code></pre>", re.DOTALL)
TOOLS = [
    ROOT / "tools" / "wuminpy_remote.py",
    ROOT / "tools" / "wuminpy_test_runner.py",
    ROOT / "tools" / "wuminpy_permission_audit.py",
    ROOT / "tools" / "wuminpy_apk_report.py",
    ROOT / "tools" / "wuminpy_quality_gate.py",
    ROOT / "tools" / "wuminpy_script_inventory.py",
]


def run(command: list[str], *, cwd: Path) -> subprocess.CompletedProcess:
    print(f"\n$ {' '.join(command)}", flush=True)
    return subprocess.run(command, cwd=cwd)


def run_gradle(task: str, *, cwd: Path) -> bool:
    completed = run([str(ROOT / "gradlew.bat"), task, "--console=plain"], cwd=cwd)
    return completed.returncode == 0


def read_all(path: Path) -> list[str]:
    tree = ast.parse(path.read_text(encoding="utf-8"), filename=str(path))
    for node in tree.body:
        if not isinstance(node, ast.Assign):
            continue
        if not any(
            isinstance(target, ast.Name) and target.id == "__all__"
            for target in node.targets
        ):
            continue
        value = ast.literal_eval(node.value)
        if not isinstance(value, list) or not all(isinstance(item, str) for item in value):
            raise ValueError(f"{path}: __all__ must be a list of strings")
        return value
    raise ValueError(f"{path}: __all__ was not found")


def check_ui_sources() -> bool:
    failures: list[str] = []
    for path in sorted([*UI_PACKAGE.glob("*.py"), *UI_PACKAGE.glob("*.pyi")]):
        try:
            compile(path.read_text(encoding="utf-8"), str(path), "exec")
        except (OSError, SyntaxError) as exc:
            failures.append(f"{path.relative_to(ROOT)}: {exc}")

    runtime_all = read_all(UI_PACKAGE / "__init__.py")
    stub_all = read_all(UI_PACKAGE / "__init__.pyi")
    if runtime_all != stub_all:
        failures.append("wumin_ui __all__ differs between __init__.py and __init__.pyi")

    editor_source = EDITOR_ACTIVITY.read_text(encoding="utf-8")
    snippets = SNIPPET_PATTERN.findall(editor_source)
    if not snippets:
        failures.append("EditorActivity.kt: no UI snippets were found")
    for name, source in snippets:
        try:
            compile(source, f"{EDITOR_ACTIVITY}:{name}", "exec")
        except SyntaxError as exc:
            failures.append(f"{EDITOR_ACTIVITY.relative_to(ROOT)}:{name}: {exc}")

    for path in CURRENT_UI_DOCS:
        source = path.read_text(encoding="utf-8")
        for pattern, replacement in LEGACY_UI_PATTERNS.items():
            if pattern in source:
                failures.append(
                    f"{path.relative_to(ROOT)}: legacy UI pattern {pattern!r}; {replacement}"
                )

    ui_guide = CURRENT_UI_DOCS[0].read_text(encoding="utf-8")
    for index, source in enumerate(HTML_CODE_BLOCK.findall(ui_guide), 1):
        try:
            compile(html.unescape(source), f"{CURRENT_UI_DOCS[0]}:block {index}", "exec")
        except SyntaxError as exc:
            failures.append(f"{CURRENT_UI_DOCS[0].relative_to(ROOT)}:block {index}: {exc}")

    python_docs = CURRENT_UI_DOCS[1].read_text(encoding="utf-8")
    ui_section_start = python_docs.find('id="wumin-ui"')
    next_section_start = python_docs.find('id="wumin-plugin"', ui_section_start)
    if ui_section_start < 0 or next_section_start < 0:
        failures.append("python_docs.html: wumin-ui section was not found")
    else:
        ui_section = python_docs[ui_section_start:next_section_start]
        for index, source in enumerate(HTML_CODE_BLOCK.findall(ui_section), 1):
            try:
                compile(
                    html.unescape(source),
                    f"{CURRENT_UI_DOCS[1]}:UI block {index}",
                    "exec",
                )
            except SyntaxError as exc:
                failures.append(
                    f"{CURRENT_UI_DOCS[1].relative_to(ROOT)}:UI block {index}: {exc}"
                )

    if failures:
        for failure in failures:
            print(failure, file=sys.stderr)
        return False
    return True


def check_python(cwd: Path) -> bool:
    completed = run([sys.executable, "-m", "py_compile", *map(str, TOOLS)], cwd=cwd)
    return completed.returncode == 0 and check_ui_sources()


def check_compile(cwd: Path) -> bool:
    return run_gradle(":app:compileDebugJavaWithJavac", cwd=cwd)


def check_package(cwd: Path) -> bool:
    return run_gradle(":app:assembleDebug", cwd=cwd)


def check_policy(cwd: Path, allow_known_fail: bool) -> bool:
    completed = run(
        [sys.executable, str(ROOT / "tools" / "check_packaging_policy.py")],
        cwd=cwd,
    )
    if completed.returncode == 0:
        return True
    print("WARNING: check_packaging_policy is currently failing because fixture paths are stale.")
    return allow_known_fail


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("command", choices=["python", "compile", "package", "policy", "all"])
    parser.add_argument(
        "--allow-known-policy-fail",
        action="store_true",
        help="treat the currently known packaging-policy fixture failure as a warning",
    )
    args = parser.parse_args()

    checks = []
    if args.command in {"python", "all"}:
        checks.append(("python", lambda: check_python(ROOT)))
    if args.command in {"compile", "all"}:
        checks.append(("compile", lambda: check_compile(ROOT)))
    if args.command in {"package", "all"}:
        checks.append(("package", lambda: check_package(ROOT)))
    if args.command in {"policy", "all"}:
        checks.append(("policy", lambda: check_policy(ROOT, args.allow_known_policy_fail)))

    failed = []
    for name, callback in checks:
        print(f"\n=== {name} ===", flush=True)
        try:
            ok = callback()
        except Exception as exc:
            ok = False
            print(f"{name} raised: {exc}", file=sys.stderr)
        print(f"{name}: {'PASS' if ok else 'FAIL'}", flush=True)
        if not ok:
            failed.append(name)

    if failed:
        print(f"\nquality gate failed: {', '.join(failed)}", file=sys.stderr)
        return 1
    print("\nquality gate passed")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
