"""Print a recommended WuminPy standalone project profile."""

import json


def main():
    profile = {
        "version": 1,
        "type": "wuminpy-project",
        "build": {
            "packageName": "com.example.learn",
            "appName": "Learn Example",
            "versionName": "1.0",
            "pythonPackageMode": "RECOMMENDED",
            "obfuscateSource": False,
            "permissions": [],
            "pythonModules": ["wumin"],
            "plugins": [],
        },
        "entry": "main.py",
    }
    print(json.dumps(profile, ensure_ascii=False, indent=2), flush=True)
    print("PACKAGING_PROFILE_EXAMPLE_OK", flush=True)


main()
