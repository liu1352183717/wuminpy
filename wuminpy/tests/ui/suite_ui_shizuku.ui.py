"""Shizuku bridge contract checks (gracefully skips when unavailable)."""
import json
import traceback

from wumin.ui import App, Column, State, Text
from wumin.util import shizuku

checks = []


def check(name, passed, **details):
    checks.append(dict(name=name, ok=passed, **details))


status = State("Shizuku check running")
app = App(Column(Text(status)))


def exercise():
    try:
        check("module_exports", all(callable(getattr(shizuku, name, None)) for name in (
            "installed", "available", "is_pre_v11", "has_permission", "request_permission",
            "version", "uid", "ready", "open_manager", "run_command", "shell",
        )))
        installed = shizuku.installed()
        available = shizuku.available()
        check("installed_is_bool", isinstance(installed, bool), installed=installed)
        check("available_is_bool", isinstance(available, bool), available=available)
        check("pre_v11_is_bool", isinstance(shizuku.is_pre_v11(), bool))
        check("permission_is_bool", isinstance(shizuku.has_permission(), bool))
        check("ready_is_bool", isinstance(shizuku.ready(), bool))
        if not available:
            check("service_unavailable_skip", None, note="Shizuku unavailable (installed=%s)" % installed)
            return
        check("version_positive", shizuku.version() > 0, version=shizuku.version())
        check("uid_non_negative", shizuku.uid() >= 0, uid=shizuku.uid())
        check("ready_fields", shizuku.ready() == shizuku.has_permission(),
              ready=shizuku.ready(), permission=shizuku.has_permission())
        if not shizuku.has_permission():
            check("permission_pending_skip", None, note="Shizuku permission not granted")
            return
        out = shizuku.run_command("id")
        check("run_command_id", "uid=" in out, output=out[:120])
        out2 = shizuku.shell("echo shizuku-ok")
        check("shell_alias", out2.strip() == "shizuku-ok", output=out2[:120])
        try:
            shizuku.run_command("exit 3")
            check("nonzero_raises", False)
        except Exception as exc:
            check("nonzero_raises", "exit=3" in str(exc), error=str(exc)[:160])
        try:
            shizuku.run_command("sleep 3", timeout=1)
            check("timeout_raises", False)
        except Exception as exc:
            check("timeout_raises", "超时" in str(exc), error=str(exc)[:160])
    except BaseException:
        check("exception", False, error=traceback.format_exc())
    finally:
        app.stop()


app.on_create(lambda: app.delay(0.3, exercise))
app.run()
with open("/sdcard/PYScripts/ui_suite_shizuku.json", "w", encoding="utf-8") as out:
    json.dump(checks, out, ensure_ascii=False)
