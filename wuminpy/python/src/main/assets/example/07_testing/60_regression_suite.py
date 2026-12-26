"""Fast smoke suite for common WuminPy APIs."""

import importlib
import json


CHECKS = []


def check(name):
    def decorator(func):
        CHECKS.append((name, func))
        return func
    return decorator


@check("stdlib json")
def _json():
    return json.loads(json.dumps({"ok": True}))["ok"] is True


@check("wumin import")
def _wumin():
    return importlib.import_module("wumin") is not None


@check("android package")
def _android():
    from wumin.util import android
    return bool(android.package_name())


@check("files path")
def _files():
    from wumin.util import files
    return files.path("examples", "x.txt").endswith("x.txt")


@check("ui import")
def _ui():
    return importlib.import_module("wumin.ui") is not None


@check("auto import")
def _auto():
    return importlib.import_module("wumin.auto") is not None


@check("plugin import")
def _plugin():
    return importlib.import_module("wumin.plugin") is not None


def main():
    failures = []
    for name, func in CHECKS:
        try:
            ok = bool(func())
            print("PASS" if ok else "FAIL", name, flush=True)
            if not ok:
                failures.append(name)
        except Exception as exc:
            print("ERROR", name, repr(exc), flush=True)
            failures.append(name)

    if failures:
        raise SystemExit("regression failures: " + ", ".join(failures))
    print("REGRESSION_SUITE_OK", flush=True)


main()
