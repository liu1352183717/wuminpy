#!/usr/bin/env python3
"""Audit WuminPy source Manifest permissions and write machine-readable reports."""

from __future__ import annotations

import argparse
import json
import re
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
DEFAULT_MANIFEST = ROOT / "app" / "src" / "main" / "AndroidManifest.xml"
DEFAULT_OUT = ROOT / "build" / "reports"


SIGNATURE_OR_SYSTEM_PATTERNS = (
    "BIND_",
    "MANAGE_",
    "MASTER_CLEAR",
    "REBOOT",
    "INSTALL_PACKAGES",
    "DELETE_PACKAGES",
    "UPDATE_PACKAGES_WITHOUT_USER_ACTION",
    "DUMP",
    "READ_LOGS",
    "WRITE_SECURE_SETTINGS",
    "WRITE_SETTINGS",
    "SET_",
    "FACTORY_TEST",
    "CALL_PRIVILEGED",
    "ACCESS_BLOBS_ACROSS_USERS",
)


DANGEROUS_OR_PRIVACY_PATTERNS = (
    "ACCESS_BACKGROUND_LOCATION",
    "ACCESS_COARSE_LOCATION",
    "ACCESS_FINE_LOCATION",
    "ACTIVITY_RECOGNITION",
    "CAMERA",
    "READ_",
    "WRITE_",
    "RECORD_AUDIO",
    "CALL_PHONE",
    "SEND_SMS",
    "RECEIVE_SMS",
    "READ_SMS",
    "READ_CONTACTS",
    "READ_CALENDAR",
    "READ_CALL_LOG",
    "READ_PHONE_STATE",
    "READ_PHONE_NUMBERS",
    "GET_ACCOUNTS",
    "BODY_SENSORS",
)


def parse_manifest(path: Path) -> list[str]:
    text = path.read_text(encoding="utf-8")
    return re.findall(r'<uses-permission\s+android:name="([^"]+)"', text)


def classify(permission: str) -> str:
    short_name = permission.rsplit(".", 1)[-1]
    if any(short_name.startswith(pattern.rstrip("_")) for pattern in SIGNATURE_OR_SYSTEM_PATTERNS):
        return "signature_or_system"
    if any(pattern in short_name for pattern in DANGEROUS_OR_PRIVACY_PATTERNS):
        return "dangerous_or_privacy"
    return "normal_or_legacy"


def build_report(path: Path) -> dict:
    permissions = parse_manifest(path)
    classified = {"signature_or_system": [], "dangerous_or_privacy": [], "normal_or_legacy": []}
    for permission in permissions:
        classified[classify(permission)].append(permission)

    for group in classified:
        classified[group] = sorted(set(classified[group]))

    return {
        "manifest": str(path),
        "total": len(permissions),
        "unique": len(set(permissions)),
        "groups": {
            group: {
                "count": len(values),
                "permissions": values,
            }
            for group, values in classified.items()
        },
        "recommendations": [
            "Keep the host manifest as small as possible and let APK builder inject user-selected permissions.",
            "Remove signature/system permissions that a normal third-party app cannot obtain.",
            "Move accessibility, overlay, and storage declarations into the smallest feature module that actually uses them.",
            "Review backup/cleartext/legacy-storage attributes together with the permission audit.",
        ],
    }


def write_markdown(report: dict, path: Path) -> None:
    lines = [
        "# WuminPy Permission Audit",
        "",
        f"- Source manifest: `{report['manifest']}`",
        f"- Total declarations: {report['total']}",
        f"- Unique permissions: {report['unique']}",
        "",
    ]
    for group, data in report["groups"].items():
        lines.append(f"## {group} ({data['count']})")
        lines.append("")
        for permission in data["permissions"]:
            lines.append(f"- `{permission}`")
        lines.append("")
    lines.append("## Recommendations")
    lines.append("")
    for item in report["recommendations"]:
        lines.append(f"- {item}")
    path.write_text("\n".join(lines), encoding="utf-8")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", default=str(DEFAULT_MANIFEST))
    parser.add_argument("--out-dir", default=str(DEFAULT_OUT))
    parser.add_argument("--json-only", action="store_true")
    args = parser.parse_args()

    manifest = Path(args.manifest)
    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    report = build_report(manifest)

    json_path = out_dir / "permission_audit.json"
    json_path.write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")

    if not args.json_only:
        md_path = out_dir / "permission_audit.md"
        write_markdown(report, md_path)
        print(f"permission_audit: total={report['total']} unique={report['unique']}")
        print(f"json={json_path}")
        print(f"markdown={md_path}")
    else:
        print(json.dumps(report, ensure_ascii=False, indent=2))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
