"""Show packaging metadata helpers and a compact package manifest sample."""

import json
import sys


def main():
    manifest = {
        "script": "53_packaging_metadata.py",
        "python_version": sys.version.split()[0],
        "requires": ["wumin"],
        "optional": ["wumin_ui", "wumin_auto", "wumin_plugin"],
        "permissions": [],
    }
    print(json.dumps(manifest, ensure_ascii=False, indent=2), flush=True)
    print("PACKAGING_METADATA_OK", flush=True)


main()
