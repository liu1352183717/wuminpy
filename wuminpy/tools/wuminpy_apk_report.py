#!/usr/bin/env python3
"""Generate a local APK size and metadata report using Android SDK tools."""

from __future__ import annotations

import argparse
import json
import re
import subprocess
import zipfile
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
DEFAULT_APK = ROOT / "app" / "build" / "outputs" / "apk" / "debug" / "app-debug.apk"
DEFAULT_OUT = ROOT / "build" / "reports"


def read_sdk_dir() -> Path | None:
    local_props = ROOT / "local.properties"
    if not local_props.exists():
        return None
    for line in local_props.read_text(encoding="utf-8").splitlines():
        if line.startswith("sdk.dir="):
            value = line.split("=", 1)[1].strip()
            value = value.replace("\\:", ":").replace("\\\\", "\\")
            return Path(value)
    return None


def find_apkanalyzer() -> Path | None:
    sdk = read_sdk_dir()
    if not sdk:
        return None
    candidate = sdk / "cmdline-tools" / "latest" / "bin" / "apkanalyzer.bat"
    return candidate if candidate.exists() else None


def run_apkanalyzer(apkanalyzer: Path, *args: str) -> str:
    completed = subprocess.run(
        [str(apkanalyzer), *args],
        capture_output=True,
        text=True,
        encoding="utf-8",
        errors="replace",
    )
    if completed.returncode != 0:
        raise RuntimeError(completed.stderr.strip() or completed.stdout.strip())
    return completed.stdout.strip()


def apk_metadata(apkanalyzer: Path | None, apk: Path) -> dict:
    metadata: dict = {}
    if apkanalyzer:
        commands = {
            "application_id": ("manifest", "application-id", str(apk)),
            "version_name": ("manifest", "version-name", str(apk)),
            "min_sdk": ("manifest", "min-sdk", str(apk)),
            "target_sdk": ("manifest", "target-sdk", str(apk)),
            "file_size": ("apk", "file-size", str(apk)),
            "download_size": ("apk", "download-size", str(apk)),
            "permissions": ("manifest", "permissions", str(apk)),
        }
        for key, command in commands.items():
            try:
                metadata[key] = run_apkanalyzer(apkanalyzer, *command)
            except Exception as exc:
                metadata[key] = f"ERROR: {exc}"
    return metadata


def zip_report(apk: Path) -> dict:
    with zipfile.ZipFile(apk) as archive:
        entries = []
        total_compressed = 0
        total_uncompressed = 0
        native_libs = []
        for info in archive.infolist():
            total_compressed += info.compress_size
            total_uncompressed += info.file_size
            entries.append(
                {
                    "name": info.filename,
                    "compressed": info.compress_size,
                    "size": info.file_size,
                }
            )
            if info.filename.startswith("lib/") and info.filename.endswith(".so"):
                native_libs.append(info.filename)
        entries.sort(key=lambda item: item["size"], reverse=True)
        return {
            "entry_count": len(entries),
            "compressed_bytes": total_compressed,
            "uncompressed_bytes": total_uncompressed,
            "top_entries": entries[:30],
            "native_libs": sorted(native_libs),
        }


def format_bytes(value: int) -> str:
    return f"{value / 1024 / 1024:.2f} MB"


def write_markdown(report: dict, path: Path) -> None:
    lines = [
        "# WuminPy APK Report",
        "",
        f"- APK: `{report['apk']}`",
        f"- File size: {format_bytes(report['file_size_bytes'])}",
        f"- Compressed content: {format_bytes(report['zip']['compressed_bytes'])}",
        f"- Uncompressed content: {format_bytes(report['zip']['uncompressed_bytes'])}",
        "",
        "## Android Metadata",
        "",
    ]
    for key in ("application_id", "version_name", "min_sdk", "target_sdk", "file_size", "download_size"):
        lines.append(f"- `{key}`: {report['metadata'].get(key)}")
    lines.append("")
    lines.append("## Native Libraries")
    lines.append("")
    for lib in report["zip"]["native_libs"]:
        lines.append(f"- `{lib}`")
    lines.append("")
    lines.append("## Top Entries")
    lines.append("")
    for entry in report["zip"]["top_entries"]:
        lines.append(
            f"- `{entry['name']}`: {format_bytes(entry['size'])} uncompressed, "
            f"{format_bytes(entry['compressed'])} compressed"
        )
    lines.append("")
    lines.append("## Declared Permissions")
    lines.append("")
    permissions = (report["metadata"].get("permissions") or "").splitlines()
    for permission in permissions:
        if permission.strip():
            lines.append(f"- `{permission.strip()}`")
    path.write_text("\n".join(lines), encoding="utf-8")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--apk", default=str(DEFAULT_APK))
    parser.add_argument("--out-dir", default=str(DEFAULT_OUT))
    parser.add_argument("--json-only", action="store_true")
    args = parser.parse_args()

    apk = Path(args.apk)
    if not apk.exists():
        raise SystemExit(f"APK not found: {apk}")
    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)

    apkanalyzer = find_apkanalyzer()
    metadata = apk_metadata(apkanalyzer, apk)
    zip_data = zip_report(apk)
    report = {
        "apk": str(apk),
        "file_size_bytes": apk.stat().st_size,
        "metadata": metadata,
        "zip": zip_data,
    }

    json_path = out_dir / "apk_report.json"
    json_path.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")

    if not args.json_only:
        md_path = out_dir / "apk_report.md"
        write_markdown(report, md_path)
        print(f"apk_report: {format_bytes(report['file_size_bytes'])}")
        print(f"json={json_path}")
        print(f"markdown={md_path}")
    else:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
