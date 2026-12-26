"""Basic WuminPy runtime smoke test.

Run this first when checking a new build. It only uses safe APIs and prints a
small environment report.
"""

import json
import os
import platform
import sys
import time


def section(title):
    print("\n== %s ==" % title, flush=True)


def try_toast(message):
    try:
        from wumin.util import android

        android.toast(message)
    except Exception as exc:
        print("toast unavailable:", repr(exc), flush=True)


section("python")
print("executable:", sys.executable or "<embedded>", flush=True)
print("version:", sys.version.replace("\n", " "), flush=True)
print("platform:", platform.platform(), flush=True)
print("cwd:", os.getcwd(), flush=True)
print("argv:", json.dumps(sys.argv, ensure_ascii=False), flush=True)

section("stdlib")
payload = {"name": "WuminPy", "ts": int(time.time()), "ok": True}
encoded = json.dumps(payload, ensure_ascii=False)
decoded = json.loads(encoded)
print("json roundtrip:", decoded, flush=True)

section("wumin")
try:
    import wumin
    from wumin.util import android, device

    print("wumin module:", wumin.__file__, flush=True)
    print("package:", android.package_name(), flush=True)
    print("device:", json.dumps(device.info(), ensure_ascii=False), flush=True)
    try_toast("WuminPy runtime OK")
except Exception as exc:
    print("wumin api unavailable:", repr(exc), flush=True)

print("SMOKE_BASIC_OK", flush=True)
