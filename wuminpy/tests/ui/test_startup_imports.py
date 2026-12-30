"""Cold UI startup must not pull asyncio into synchronous applications."""
import subprocess
import sys
import unittest
from pathlib import Path


_LOAD = r'''
import sys
import types
package = types.ModuleType("_startup_ui")
package.__path__ = [sys.argv[1]]
sys.modules[package.__name__] = package
from _startup_ui import scheduler
'''


class LazyAsyncioImportTests(unittest.TestCase):
    def test_sync_ui_import_does_not_load_error_formatter_or_event_loop(self):
        package = Path(__file__).resolve().parents[2] / "python/src/main/assets/python/wumin"
        code = r'''
import sys
import types
host = types.ModuleType("wumin")
host.__path__ = [sys.argv[1]]
sys.modules["wumin"] = host
sys.modules["wumin.bridge"] = types.SimpleNamespace(JavaClass=lambda name: type(name, (), {}))
sys.modules["wumin.proxy"] = types.SimpleNamespace(JavaProxyMeta=type)
sys.modules["wumin.jtypes"] = types.SimpleNamespace(
    jint=int, jlong=int, jboolean=bool, jfloat=float, jint_array=list,
    jfloat_array=list, jobject_array=list)
sys.modules["wumin.util.context"] = types.SimpleNamespace(
    get_current_activity=lambda: None, get_application_context=lambda: None,
    bind_script_window=lambda *args: None,
    call_script_window=lambda *args: (False, None),
    get_script_choreographer=lambda activity: None,
    get_script_display_metrics=lambda activity: None,
    get_script_refresh_hz=lambda activity: None)
before = set(sys.modules)
from wumin.ui import App, Column, Text, Button, State, PropDef
from wumin.ui.view import invoke_handler
assert invoke_handler(lambda x: x, 4) == 4
unexpected = (set(sys.modules) - before) & {"traceback", "asyncio", "typing"}
assert not unexpected, unexpected
def broken():
    raise RuntimeError("callback marker")
invoke_handler(broken)
assert "traceback" in sys.modules
'''
        result = subprocess.run([sys.executable, "-I", "-B", "-c", code, str(package)],
                                capture_output=True, text=True, timeout=20)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("RuntimeError: callback marker", result.stderr)

    def test_scheduler_and_scope_import_without_asyncio(self):
        ui_dir = Path(__file__).resolve().parents[2] / "python/src/main/assets/python/wumin/ui"
        code = _LOAD + r'''
from _startup_ui import scope
for name in ("asyncio", "traceback", "inspect", "typing"):
    assert name not in sys.modules, name

class Host:
    def post_callback(self, fn, *args):
        pass

sched = scheduler.Scheduler(Host())
assert sched._loop is None
assert sched.next_timeout(0.5) == 0.5
sched.pump()
sched.close()
assert "asyncio" not in sys.modules, "unused synchronous lifecycle pulled asyncio in"
print("LAZY_OK")
'''
        result = subprocess.run(
            [sys.executable, "-I", "-B", "-c", code, str(ui_dir)],
            capture_output=True, text=True, timeout=20,
        )
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("LAZY_OK", result.stdout)

    def test_scheduler_creates_loop_on_first_use(self):
        ui_dir = Path(__file__).resolve().parents[2] / "python/src/main/assets/python/wumin/ui"
        code = _LOAD + r'''
seen = []
host = type("Host", (), {"post_callback": lambda self, fn, *args: seen.append(fn)})()
sched = scheduler.Scheduler(host)
first = sched.loop
assert "asyncio" in sys.modules
assert sched.loop is first
ran = []
cancel = sched.call_later(0, lambda: ran.append(True))
sched.pump()
cancel()
assert ran == [True], ran
sched.close()
assert first.is_closed()
print("LOOP_OK")
'''
        result = subprocess.run(
            [sys.executable, "-I", "-B", "-c", code, str(ui_dir)],
            capture_output=True, text=True, timeout=20,
        )
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("LOOP_OK", result.stdout)

    def test_worker_can_schedule_before_loop_exists(self):
        ui_dir = Path(__file__).resolve().parents[2] / "python/src/main/assets/python/wumin/ui"
        code = _LOAD + r'''
import threading
queued = []
ran = []
host = type("Host", (), {"post_callback": lambda self, fn, *args: queued.append(fn)})()
sched = scheduler.Scheduler(host)
owner = threading.get_ident()

barrier = threading.Barrier(8)
cancels = []
def schedule_from_worker(i):
    barrier.wait(timeout=3)
    sched.call_later(0, lambda: ran.append((i, threading.get_ident())))
    cancel = sched.call_later(0, lambda: ran.append("cancelled"))
    if i % 2:
        cancel()
    else:
        cancels.append(cancel)

workers = [threading.Thread(target=schedule_from_worker, args=(i,)) for i in range(8)]
for worker in workers:
    worker.start()
for worker in workers:
    worker.join(3)
    assert not worker.is_alive()
assert sched._loop is None and "asyncio" not in sys.modules
assert sched.next_timeout() == 0
for cancel in cancels:
    cancel()
sched.pump()
while queued:
    queued.pop(0)()
sched.pump()
assert sorted(ran) == [(i, owner) for i in range(8)], ran
sched.close()
assert sched._loop.is_closed()
unused = scheduler.Scheduler(host)
worker = threading.Thread(target=lambda: unused.call_later(0, lambda: ran.append("closed")))
worker.start()
worker.join(3)
unused.close()
unused.pump()
assert unused._loop is None and not unused._timer_ops and len(ran) == 8
print("WORKER_OK")
'''
        result = subprocess.run(
            [sys.executable, "-I", "-B", "-c", code, str(ui_dir)],
            capture_output=True, text=True, timeout=20,
        )
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertIn("WORKER_OK", result.stdout)


if __name__ == "__main__":
    unittest.main()
