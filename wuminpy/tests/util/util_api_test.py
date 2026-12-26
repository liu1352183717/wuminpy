# -*- coding: utf-8 -*-
"""wumin.util 通用 API 的设备侧自检。

由 tests/run_all.py 通过 MCP python_run 启动，或手动：
    adb push tests/util/util_api_test.py /sdcard/PYScripts/util_tests/util_api_test.py
    # 在 App 内运行该脚本
结果写入 /sdcard/PYScripts/util_api_test.json。
"""
import importlib.util
import json
import os
import time

RESULT = "/sdcard/PYScripts/util_api_test.json"
checks = {}


def check(name, fn):
    try:
        ok, detail = fn()
        checks[name] = {"ok": bool(ok), "detail": str(detail)[:200]}
    except Exception as exc:
        checks[name] = {"ok": False, "error": "%s: %s" % (type(exc).__name__, str(exc)[:200])}


from wumin.util import android, context, device, files
from wumin.util import adapt, images


check("removed_modules", lambda: (
    importlib.util.find_spec("wumin.util.env") is None
    and importlib.util.find_spec("wumin.util.notify") is None,
    "env/notify removed",
))

check("device_basic", lambda: (
    isinstance(device.manufacturer(), str) and bool(device.manufacturer())
    and isinstance(device.model(), str) and bool(device.model())
    and isinstance(device.sdk_int(), int) and device.sdk_int() >= 26
    and device.screen_size()[0] > 0 and device.screen_size()[1] > 0
    and device.dp(16) >= 16,
    "model=%s sdk=%s" % (device.model(), device.sdk_int()),
))

check("device_state", lambda: (
    isinstance(device.screen_on(), bool)
    and device.orientation() in ("portrait", "landscape")
    and isinstance(device.uptime_ms(), int) and device.uptime_ms() > 0
    and device.can_write_settings() in (True, False),
    "screen_on=%s orientation=%s" % (device.screen_on(), device.orientation()),
))

check("device_audio", lambda: (
    isinstance(device.volume("music"), int) and device.volume("music") >= 0
    and device.max_volume("music") >= device.volume("music")
    and device.set_volume(device.volume("music"), "music") == device.volume("music"),
    "music=%s/%s" % (device.volume("music"), device.max_volume("music")),
))


def _bad_stream():
    try:
        device.volume("no_such_stream")
        return False, "expected ValueError"
    except ValueError:
        return True, "ValueError raised"


check("device_bad_stream", _bad_stream)

def _brightness_check():
    rng = device.brightness_range()
    value = device.brightness()
    ok = (
        isinstance(value, int)
        and isinstance(rng, tuple)
        and len(rng) == 2
        and 0 <= rng[0] < rng[1] <= 65535
        and (device.set_brightness(value) if device.can_write_settings() else True)
    )
    return ok, "brightness=%s range=%s writable=%s" % (value, rng, device.can_write_settings())


check("device_brightness", _brightness_check)

check("device_network_memory", lambda: (
    isinstance(device.is_online(), bool)
    and device.network_type() in ("wifi", "cellular", "ethernet", "vpn", "other", "none")
    and isinstance(device.memory_info(), dict)
    and device.memory_info()["total_mb"] > 0
    and device.memory_info()["avail_mb"] <= device.memory_info()["total_mb"],
    "network=%s online=%s mem=%s" % (device.network_type(), device.is_online(), device.memory_info()),
))

check("device_info_extra", lambda: (
    all(k in device.info() for k in ("screen_on", "orientation", "online", "network", "volume")),
    "info keys ok",
))

check("device_vibrate", lambda: (
    device.vibrate(30) in (True, False),
    "vibrate(30) returned",
))

check("android_app", lambda: (
    bool(android.version_name()) and android.version_code() > 0
    and android.is_installed(android.package_name())
    and not android.is_installed("com.wumin.definitely.not.installed"),
    "version=%s(%s)" % (android.version_name(), android.version_code()),
))

_tmp_root = files.cache_path("_util_api_test")
_tmp_file = files.path("sample.txt", base=_tmp_root)
_tmp_bin = files.path("sample.bin", base=_tmp_root)


def _files_roundtrip():
    files.remove(_tmp_root)
    files.write_text(_tmp_file, "hello")
    files.append_text(_tmp_file, " world")
    if files.read_text(_tmp_file) != "hello world":
        return False, "text roundtrip failed"
    if files.size(_tmp_file) != 11 or files.mtime(_tmp_file) <= 0:
        return False, "size/mtime failed"
    payload = bytes(range(16))
    files.write_bytes(_tmp_bin, payload)
    if files.read_bytes(_tmp_bin) != payload:
        return False, "bytes roundtrip failed"
    sub = files.path("sub", "nested.txt", base=_tmp_root)
    files.write_text(sub, "nested")
    files.copy(_tmp_file, files.path("copy.txt", base=_tmp_root))
    files.move(_tmp_file, files.path("moved.txt", base=_tmp_root))
    txts = files.list_dir(_tmp_root, pattern="*.txt", recursive=True)
    bin_direct = files.list_dir(_tmp_root, pattern="*.bin")
    if len(txts) != 3 or len(bin_direct) != 1 or txts != sorted(txts):
        return False, "list_dir failed: %s / %s" % (txts, bin_direct)
    if files.exists(_tmp_file) or not files.exists(files.path("moved.txt", base=_tmp_root)):
        return False, "move failed"
    if files.size(files.path("missing.txt", base=_tmp_root)) != 0:
        return False, "missing size should be 0"
    if files.mtime(files.path("missing.txt", base=_tmp_root)) != 0.0:
        return False, "missing mtime should be 0"
    if files.read_bytes(files.path("missing.bin", base=_tmp_root)) != b"":
        return False, "missing bytes default failed"
    ok_remove = files.remove(_tmp_root)
    return ok_remove and not files.exists(_tmp_root), "files roundtrip ok"


check("files_roundtrip", _files_roundtrip)


def _adapt_find_timeout():
    started = time.monotonic()
    got = adapt.find_any(["__wumin_no_such_text_9f3a__"], timeout=0.25)
    elapsed = time.monotonic() - started
    return got is None and elapsed >= 0.2, "elapsed=%.2f" % elapsed


check("adapt_find_timeout", _adapt_find_timeout)
check("adapt_scale", lambda: (
    adapt.scale(100, 100) == adapt.scale((100, 100)),
    "scale tuple form",
))
check("images_import", lambda: (
    callable(images.captureScreen) and callable(images.snapshot),
    "images available",
))


def _ui_thread():
    seen = []
    context.run_on_ui_thread(lambda: seen.append(True))
    deadline = time.monotonic() + 3.0
    while not seen and time.monotonic() < deadline:
        time.sleep(0.05)
    return bool(seen), "callback ran=%s" % bool(seen)


check("run_on_ui_thread", _ui_thread)

passed = sum(1 for v in checks.values() if v.get("ok"))
failed = len(checks) - passed
data = {"passed": passed, "failed": failed, "checks": checks}
os.makedirs(os.path.dirname(RESULT), exist_ok=True)
with open(RESULT, "w", encoding="utf-8") as fh:
    json.dump(data, fh, ensure_ascii=False, indent=2)
print(json.dumps({"passed": passed, "failed": failed}, ensure_ascii=False))
raise SystemExit(0 if failed == 0 else 1)
