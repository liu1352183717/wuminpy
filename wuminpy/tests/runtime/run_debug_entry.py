"""Exercise the embedded debugpy endpoint via MCP and an ephemeral ADB forward."""
import argparse
import json
from pathlib import Path
import socket
import subprocess
import sys
import time

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "bridge"))
import device
from run_entry import LOCAL_IMPORT_CHECK


def call(name, **args):
    return device.call(name, timeout=8, **args)


def task(sid):
    return next(t for t in call("runtime_list_tasks", limit=32)["tasks"] if t["id"] == sid)


def wait(sid, endpoint=False):
    for _ in range(90):
        row = task(sid)
        if row.get("finishedAtMs"):
            if endpoint:
                raise RuntimeError(row)
            return row
        if endpoint and row.get("debugPort"):
            return row["debugPort"]
        time.sleep(.15)
    raise TimeoutError(row)


class Client:
    def __init__(self, stream):
        self.stream = stream
        self.seq = 0
        self.queue = []

    def send(self, command, **args):
        self.seq += 1
        data = json.dumps(dict(seq=self.seq, type="request", command=command, arguments=args),
                          ensure_ascii=False).encode()
        self.stream.write(b"Content-Length: %d\r\n\r\n" % len(data) + data)
        self.stream.flush()
        return self.seq

    def receive(self, key):
        for _ in range(100):
            for i, msg in enumerate(self.queue):
                if msg.get("request_seq", msg.get("event")) == key:
                    self.queue.pop(i)
                    if not msg.get("success", True):
                        raise RuntimeError(msg)
                    return msg.get("body", {})
            headers = {}
            while True:
                line = self.stream.readline()
                if not line:
                    raise EOFError(key)
                if line == b"\r\n":
                    break
                name, value = line.decode().split(":", 1)
                headers[name.lower()] = value.strip()
            length = int(headers["content-length"])
            if not 0 < length <= 16777216:
                raise ValueError(length)
            self.queue.append(json.loads(self.stream.read(length)))
        raise TimeoutError(key)

    def run(self, path):
        self.receive(self.send("initialize", adapterID="python", clientID="wuminpy-test",
                               linesStartAt1=True, columnsStartAt1=True, pathFormat="path"))
        attach = self.send("attach", name="wuminpy", type="python", request="attach",
                           justMyCode=False, redirectOutput=True)
        self.receive("initialized")
        response = self.receive(self.send("setBreakpoints", source={"path": path},
                                          breakpoints=[{"line": 2}]))
        assert response["breakpoints"][0]["verified"], response
        self.receive(self.send("configurationDone"))
        self.receive(attach)
        stop = self.receive("stopped")
        assert stop["reason"] == "breakpoint", stop
        thread = stop["threadId"]
        top = self.receive(self.send("stackTrace", threadId=thread))["stackFrames"][0]
        assert top["line"] == 2, top
        value = self.receive(self.send("evaluate", frameId=top["id"],
                                       expression="value", context="watch"))
        assert "中文" in value["result"], value
        self.receive(self.send("continue", threadId=thread))
        print("PASS breakpoint, stack, evaluate and resume", value["result"], flush=True)


def editor_client(port, path):
    # Exercise the APK's Kotlin client in an independent managed Python session.
    code = """from wumin import JavaClass
from wumin.jtypes import jint, jlong
import time
def check_editor():
    limits = JavaClass("java.util.concurrent.TimeUnit")
    def receive(f):
        return f.get(jlong(5), limits.SECONDS)
    cl = JavaClass("com.wumin.core.debug.DapClient")()
    cl.connect(jint(%d))
    receive(cl.initialize())
    attached = cl.attach()
    receive(cl.getInitialized())
    lines = JavaClass("java.util.ArrayList")()
    lines.add(jint(2))
    receive(cl.setBreakpoints(%r, lines))
    receive(cl.configurationDone())
    receive(attached)
    for _ in range(100):
        if str(cl.getState().name()) == "STOPPED":
            break
        time.sleep(.025)
    else:
        raise AssertionError("did not stop")
    thread = receive(cl.threads()).getJSONObject("body").getJSONArray("threads").getJSONObject(0)
    tid = jint(thread.getInt("id"))
    frame = receive(cl.stackTrace(tid)).getJSONObject("body").getJSONArray("stackFrames").getJSONObject(0)
    assert frame.getInt("line") == 2
    value = receive(cl.evaluate("value", jint(frame.getInt("id"))))
    assert "中文🌙" in str(value), str(value)
    receive(cl.resume(tid))
    print("Kotlin DAP OK")
check_editor()
""" % (port, path)
    try:
        response = device.call("python_eval", engine="app", code=code, timeout=25)
        assert response["ok"] and "Kotlin DAP OK" in response["output"], response
    finally:
        call("python_session", action="stop")


def exercise(cancel, editor=False):
    path = "/sdcard/PYScripts/_debug_%d.py" % time.time_ns()
    marker = path + ".done"
    sid = local = None
    try:
        source = 'value = "中文🌙"\nprint(value)\n'
        if editor:
            source += LOCAL_IMPORT_CHECK
        device.write_file(path, source + 'open(%r, "w").close()\n' % marker)
        sid = call("python_run", path=path, debug=True)["scriptId"]
        port = wait(sid, True)
        print("debug endpoint", sid, port, flush=True)
        if cancel:
            call("runtime_cancel", script_id=sid)
        elif editor:
            editor_client(port, path)
            print("PASS editor DapClient")
        else:
            local = int(subprocess.check_output(["adb", "forward", "tcp:0", f"tcp:{port}"]))
            with socket.create_connection(("127.0.0.1", local), timeout=8) as conn:
                with conn.makefile("rwb") as stream:
                    Client(stream).run(path)
        row = wait(sid)
        assert row["state"] == ("CANCELLED" if cancel else "FINISHED"), row
        assert "debugPort" not in row
        exists = subprocess.run(["adb", "shell", "test", "-f", marker]).returncode == 0
        assert exists != cancel, row
        print("PASS", row["state"], flush=True)
    finally:
        if local:
            subprocess.run(["adb", "forward", "--remove", f"tcp:{local}"])
        if sid and not task(sid).get("finishedAtMs"):
            call("runtime_cancel", script_id=sid)
        device.rmrf(marker)
        device.rmrf(path)


def wait_detached(sid):
    for _ in range(40):
        rows = call("debug_session", action="list")["sessions"]
        if all(r["taskId"] != sid for r in rows):
            return
        time.sleep(.05)
    raise AssertionError(("lingering DAP session", sid, rows))


def cancel_managed_start():
    path = "/sdcard/PYScripts/_early_debug_%d.py" % time.time_ns()
    sid = None
    try:
        device.write_file(path, "import time\ntime.sleep(60)\n")
        result = call("debug_session", action="start", path=path)
        sid = result.get("task_id")
        assert result["ok"], result
        assert call("runtime_cancel", script_id=sid)["ok"]
        row = wait(sid)
        assert row["state"] == "CANCELLED", row
        wait_detached(sid)
        print("PASS runtime cancellation releases shared debugger", result["session"]["state"], flush=True)
    finally:
        if sid and not task(sid).get("finishedAtMs"):
            call("debug_session", action="stop", task_id=sid)
        device.rmrf(path)


def managed_session():
    """Exercise the same high-level session, state and breakpoints as the editor."""
    def bp(action, **args):
        result = call("debug_breakpoints", action=action, **args)
        assert result["ok"], result
        return result

    def sessions():
        return call("debug_session", action="list")["sessions"]

    def stopped_at(line):
        for _ in range(80):
            status = call("debug_session", action="status", task_id=sid)
            if status.get("session", {}).get("state") == "STOPPED":
                stack = call("debug_state", kind="stack", task_id=sid)
                frames = stack.get("frames", [])
                if frames and frames[0]["line"] == line:
                    return frames[0]
            time.sleep(.1)
        raise AssertionError((line, status))

    if sessions() or bp("list")["breakpoints"]:
        raise RuntimeError("shared debugger test needs an idle device with no saved breakpoints")
    path = "/sdcard/PYScripts/_managed_%d.py" % time.time_ns()
    sid = None
    try:
        device.write_file(path, 'value = "中文🌙"\nvalue += "!"\nprint(value)\nprint("done")\n')
        bp("set", path=path, lines=[2, 3])
        result = device.call("debug_session", action="start", path=path, wait_ms=10000, timeout=18)
        sid = result.get("task_id")
        assert result["ok"], result
        frame = stopped_at(2)
        canonical = frame["sourcePath"]
        assert bp("list", path=canonical)["lines"] == [2, 3]
        assert bp("remove", path=canonical, line=3)["lines"] == [2]
        assert bp("list", path=path)["lines"] == [2]
        value = call("debug_state", task_id=sid, kind="evaluate", frame_id=frame["id"], expression="value")
        assert "中文🌙" in value["result"], value
        rejected = call("debug_control", task_id=sid, command="next", thread_id=9999999)
        assert not rejected["ok"], rejected
        stopped_at(2)
        bp("add", path=path, line=4)
        response = call("debug_control", task_id=sid, command="next")
        assert response["ok"], response
        stopped_at(3)
        assert list(bp("list")["breakpoints"]) == [canonical]
        bp("clear")
        assert not bp("list")["breakpoints"]
        response = call("debug_control", task_id=sid, command="continue")
        assert response["ok"], response
        reply = response["response"]
        assert reply["command"] == "continue" and reply["success"] and reply["request_seq"] > 0, reply
        row = wait(sid)
        assert row["state"] == "FINISHED", row
        wait_detached(sid)
        print("PASS shared session, path aliases, rejected step, live clear and teardown", flush=True)
    finally:
        if sid and not task(sid).get("finishedAtMs"):
            call("debug_session", action="stop", task_id=sid)
        bp("clear", path=path)
        device.rmrf(path)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repeat-managed", type=int, default=1,
                        help="repeat the shared session to exercise replies racing task completion")
    args = parser.parse_args()
    if args.repeat_managed < 1:
        parser.error("--repeat-managed must be positive")
    device.ensure_forward()
    if any(not row.get("finishedAtMs") for row in call("runtime_list_tasks", limit=32)["tasks"]):
        raise RuntimeError("use an idle test phone with no active tasks or Python session")
    exercise(False)
    exercise(False, editor=True)
    exercise(True)
    for _ in range(args.repeat_managed):
        managed_session()
    cancel_managed_start()
