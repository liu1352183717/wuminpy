"""Check task ownership, argument isolation, exit codes and locations on a device."""
from pathlib import Path
import sys
import time

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "bridge"))
import device


# Simulate an editor save that keeps both the byte length and mtime.
LOCAL_IMPORT_CHECK = r"""
import importlib, os, py_compile, sys, tempfile
from pathlib import Path

with tempfile.TemporaryDirectory(dir=os.path.dirname(__file__)) as folder:
    path = Path(folder) / "check_local_module.py"
    stamp = 1700000000
    def write(tag):
        path.write_text(f"VALUE = '{tag}'\n", encoding="utf8")
        os.utime(path, (stamp, stamp))
    write("A")
    cache = Path(py_compile.compile(str(path), doraise=True,
                 invalidation_mode=py_compile.PycInvalidationMode.TIMESTAMP))
    before = cache.read_bytes()
    write("B")
    sys.path.insert(0, folder)
    import check_local_module as helper
    assert helper.VALUE == "B", ("stale import", helper.VALUE)
    write("C")
    assert importlib.import_module("check_local_module") is helper
    assert helper.VALUE == "B"
    importlib.reload(helper)
    assert helper.VALUE == "C", ("stale reload", helper.VALUE)
    assert cache.read_bytes() == before
    assert Path(helper.__file__) == path
    sys.path.remove(folder)
"""


def run(source, expected=None, *, label="task ownership and argv"):
    path = f"/sdcard/PYScripts/_entry_中文🌙_{time.time_ns()}.py"
    sid = None
    try:
        device.write_file(path, source)
        sid = device.call("python_run", path=path, timeout=8)["scriptId"]
        for _ in range(40):
            time.sleep(.15)
            tasks = device.call("runtime_list_tasks", limit=12, timeout=6)["tasks"]
            record = next(t for t in tasks if t["id"] == sid)
            if not record.get("finishedAtMs"):
                continue
            sid = None
            if expected is None:
                assert record["state"] == "FINISHED", record
                print("PASS", label)
            else:
                assert record["state"] == "FAILED", record
                assert all(part in record["error"] for part in expected), record
                print("PASS expected failure:", record["error"])
            return
        raise TimeoutError(path)
    finally:
        if sid:
            device.call("runtime_cancel", script_id=sid, timeout=6)
        device.rmrf(path)


def session_import_check():
    """Re-running a script must not mutate modules held by a live MCP session."""
    if device.call("python_session", action="status")["status"]["running"]:
        print("SKIP module isolation: existing Python session")
        return
    package = f"_entry_session_{time.time_ns()}"
    folder = f"/sdcard/PYScripts/{package}"

    def evaluate(code):
        result = device.call("python_eval", engine="app", code=code + '\nprint("verified")', timeout=15)
        assert result["ok"] and result["session"] and "verified" in result["output"], result

    device.mkdirp(folder)
    try:
        evaluate(f"""
import importlib, os, py_compile
from pathlib import Path
path = Path({folder!r}) / "__init__.py"
def save(tag):
    path.write_text("VALUE = %r\\n" % tag, encoding="utf8")
    os.utime(path, (1700000000, 1700000000))
save("A")
py_compile.compile(str(path), doraise=True,
                   invalidation_mode=py_compile.PycInvalidationMode.TIMESTAMP)
import {package} as original
assert original.VALUE == "A"
save("B")
""")
        run(f"import {package} as fresh\nassert fresh.VALUE == 'B', fresh.VALUE",
            label="independent task reads edited package")
        evaluate(f"""
import {package} as again
assert again is original and again.VALUE == "A"
assert importlib.reload(again).VALUE == "B"
""")
        print("PASS MCP module isolation and reload")
    finally:
        try:
            device.call("python_session", action="stop")
        finally:
            device.rmrf(folder)


if __name__ == "__main__":
    device.ensure_forward()
    run("""
import sys, threading, wumin
assert "traceback" not in sys.modules, "eager exception formatting on normal launch"
from wumin.runtime import current_task_id
from wumin.proxy import _get_script_id
from wumin.util import files, resources
assert sys.argv == [__file__], sys.argv
assert sys.orig_argv == ["python", __file__], sys.orig_argv
owner = current_task_id()
assert owner and owner == wumin.android_context.getScriptTaskId()
sys.argv = ["--debug", "--module", "fake-id"]
ids = []
worker = threading.Thread(target=lambda: ids.append((current_task_id(), _get_script_id())))
worker.start()
worker.join(2)
assert ids == [(owner, owner)], ids
""")
    run(LOCAL_IMPORT_CHECK, label="local module import and reload with stale pyc")
    session_import_check()
    run("raise SystemExit(7)", ["EXIT", "exit 7"])
    run("raise SystemExit('0')", ["EXIT", "exit 1"])
    run("raise ValueError('错误🌙')", ["EXECUTE", "ValueError", "错误🌙", ".py:1"])
    run("if (", ["EXECUTE", "SyntaxError", ".py:1"])
