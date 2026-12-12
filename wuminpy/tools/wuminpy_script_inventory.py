#!/usr/bin/env python3
"""Check example manifest coverage and generate a script inventory report."""

from __future__ import annotations

import argparse
import json
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
EXAMPLE_DIR = ROOT / "python" / "src" / "main" / "assets" / "example"
MANIFEST_PATH = ROOT / "tools" / "example_manifest.json"
DEFAULT_OUT = ROOT / "build" / "reports"


def load_manifest() -> dict:
    return json.loads(MANIFEST_PATH.read_text(encoding="utf-8"))


def collect_manifest_scripts(manifest: dict) -> dict[str, dict]:
    scripts: dict[str, dict] = {}
    for group_name, group in manifest.get("groups", {}).items():
        for entry in group.get("scripts", []):
            name = entry["name"]
            if name in scripts:
                raise RuntimeError(f"duplicate manifest script: {name}")
            scripts[name] = {"group": group_name, **entry}
    return scripts


def collect_source_scripts() -> list[Path]:
    return sorted(path for path in EXAMPLE_DIR.rglob("*.py") if "__pycache__" not in path.parts)


def build_report() -> dict:
    manifest = load_manifest()
    source_files = collect_source_scripts()
    manifest_scripts = collect_manifest_scripts(manifest)
    manual_scripts = manifest.get("manual_scripts", {})

    errors: list[str] = []
    warnings: list[str] = []
    covered: list[dict] = []
    uncovered: list[dict] = []

    for path in source_files:
        name = path.relative_to(EXAMPLE_DIR).as_posix()
        if name in manifest_scripts:
            entry = manifest_scripts[name]
            if "marker" in entry:
                text = path.read_text(encoding="utf-8")
                if entry["marker"] not in text:
                    errors.append(f"{name}: marker {entry['marker']} not found")
            covered.append({"name": name, "group": entry["group"], "timeout": entry.get("timeout")})
        elif name in manual_scripts:
            uncovered.append({"name": name, "reason": manual_scripts[name], "manual": True})
        else:
            uncovered.append({"name": name, "reason": "not configured", "manual": False})
            warnings.append(f"{name}: missing from manifest and manual_scripts")

    for name in manifest_scripts:
        if not (EXAMPLE_DIR / name).exists():
            errors.append(f"{name}: manifest source missing")

    total = len(covered) + len(uncovered)
    coverage = round((len(covered) / total) * 100, 2) if total else 0.0
    return {
        "manifest": str(MANIFEST_PATH),
        "source_dir": str(EXAMPLE_DIR),
        "total_scripts": total,
        "covered": len(covered),
        "manual": len(uncovered),
        "coverage_percent": coverage,
        "covered_scripts": covered,
        "uncovered_scripts": uncovered,
        "errors": errors,
        "warnings": warnings,
    }


def write_markdown(report: dict, path: Path) -> None:
    lines = [
        "# WuminPy Script Inventory",
        "",
        f"- Total Python scripts: {report['total_scripts']}",
        f"- Covered by device manifest: {report['covered']}",
        f"- Manual/unsupported: {report['manual']}",
        f"- Coverage: {report['coverage_percent']}%",
        "",
        "## Covered",
        "",
    ]
    for item in report["covered_scripts"]:
        lines.append(f"- `{item['name']}` ({item['group']}, timeout={item.get('timeout')})")
    lines.append("")
    lines.append("## Manual Or Unsupported")
    lines.append("")
    for item in report["uncovered_scripts"]:
        lines.append(f"- `{item['name']}`: {item['reason']}")
    lines.append("")
    if report["errors"]:
        lines.append("## Errors")
        lines.append("")
        lines.extend(f"- {error}" for error in report["errors"])
        lines.append("")
    if report["warnings"]:
        lines.append("## Warnings")
        lines.append("")
        lines.extend(f"- {warning}" for warning in report["warnings"])
        lines.append("")
    path.write_text("\n".join(lines), encoding="utf-8")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--out-dir", default=str(DEFAULT_OUT))
    parser.add_argument("--json-only", action="store_true")
    args = parser.parse_args()

    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    report = build_report()

    json_path = out_dir / "script_inventory.json"
    json_path.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")

    if not args.json_only:
        md_path = out_dir / "script_inventory.md"
        write_markdown(report, md_path)
        print(f"script_inventory: coverage={report['coverage_percent']}%")
        print(f"json={json_path}")
        print(f"markdown={md_path}")
    else:
        print(json.dumps(report, ensure_ascii=False, indent=2))

    if report["errors"]:
        raise SystemExit("script inventory validation failed")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
