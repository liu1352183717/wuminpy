#!/usr/bin/env python3
import json
import re
import sys
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
POLICY = ROOT / "app" / "src" / "main" / "assets" / "bridge_packages.json"
EXAMPLE = ROOT / "python" / "src" / "main" / "assets" / "example"


STATIC_IMPORT = re.compile(r"^\s*import\s+([A-Za-z_][A-Za-z0-9_]*(?:\.[A-Za-z_][A-Za-z0-9_]*)*)", re.M)
STATIC_FROM_IMPORT = re.compile(
    r"^\s*from\s+([A-Za-z_][A-Za-z0-9_]*(?:\.[A-Za-z_][A-Za-z0-9_]*)*)\s+import\s+([^\n#]+)",
    re.M,
)
REQUIRE = re.compile(r"^\s*#\s*@require:\s*(.+)$", re.M)


def load_policy():
    data = json.loads(POLICY.read_text(encoding="utf-8"))
    return data["packages"]


def entry_for(packages, module):
    if module in packages:
        return packages[module]
    value = module
    while "." in value:
        value = value.rsplit(".", 1)[0]
        if value in packages:
            return packages[value]
    return None


def imports_for(path):
    source = path.read_text(encoding="utf-8")
    modules = set()
    for match in REQUIRE.finditer(source):
        for item in match.group(1).split(","):
            item = item.strip()
            if item:
                modules.add(item)
    for match in STATIC_IMPORT.finditer(source):
        modules.add(match.group(1))
    for match in STATIC_FROM_IMPORT.finditer(source):
        base = match.group(1)
        modules.add(base)
        for raw in match.group(2).split(","):
            name = raw.strip().split(" as ", 1)[0].strip()
            if re.fullmatch(r"[A-Za-z_][A-Za-z0-9_]*", name):
                modules.add(f"{base}.{name}")
    return modules


def host_only_modules(packages, path):
    result = []
    for module in sorted(imports_for(path)):
        entry = entry_for(packages, module)
        if entry and entry.get("scope") == "host_only":
            result.append(module)
    return result


def main():
    packages = load_policy()
    cases = {
        "05_ai/40_ai_package_check.py": True,
        "03_automation/23_auto_inspector_package_check.py": True,
        "03_automation/24_auto_inspector_legacy_check.py": True,
        "06_packaging/50_packaging_requirements.py": False,
    }
    failed = False
    for name, should_reject in cases.items():
        path = EXAMPLE / name
        found = host_only_modules(packages, path)
        rejected = bool(found)
        print(f"{name}: host_only={found}")
        if rejected != should_reject:
            failed = True
            print(f"  expected reject={should_reject}, got {rejected}")
    if failed:
        return 1
    print("PACKAGING_POLICY_CHECK_OK")
    return 0


if __name__ == "__main__":
    sys.exit(main())
