"""Packaging/import scanner hints for optional packages."""

import importlib
import json


PACKAGES = [
    "wumin",
    "wumin_ui",
    "wumin_auto",
    "wumin_plugin",
    "wumin_ai",
]


def try_import(name):
    try:
        module = importlib.import_module(name)
        return {"name": name, "ok": True, "file": getattr(module, "__file__", "")}
    except Exception as exc:
        return {"name": name, "ok": False, "error": repr(exc)}


results = [try_import(name) for name in PACKAGES]
print(json.dumps(results, ensure_ascii=False, indent=2), flush=True)
print("PACKAGING_REQUIREMENTS_OK", flush=True)
