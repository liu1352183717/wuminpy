"""由 run_runtime_all.py 在独立会话中执行，使用内存响应，不访问网络。"""
import threading
import time
from types import SimpleNamespace

import wumin.proxy as proxies
from wumin.util import context, resources
from wumin.ai.mcp import sse_transport
from wumin.auto import events
from wumin.plugin import async_api, hot_reload


def counts():
    sid = proxies._get_script_id()
    return (len(resources._callbacks), len(proxies._script_proxies.get(sid, {})),
            len(proxies._script_java_to_py.get(sid, {})))


class FailedThread(threading.Thread):
    def start(self):
        raise RuntimeError("injected failure")


baseline = counts()
watch = hot_reload.HotReloadManager()
transport = sse_transport.SSETransport("http://127.0.0.1/sse")
for module, name, start in (
        (hot_reload, "threading", watch.start_watch),
        (events, "threading", lambda: events.on("key", lambda e: None)),
        (async_api, "_threading", async_api._ensure_loop),
        (sse_transport, "threading", transport.connect)):
    original = getattr(module, name)
    try:
        setattr(module, name, SimpleNamespace(Thread=FailedThread, Event=threading.Event))
        start()
    except RuntimeError as exc:
        if str(exc) != "injected failure":
            raise
    else:
        raise AssertionError("thread unexpectedly started")
    finally:
        setattr(module, name, original)
if (watch._running or async_api._async_loop is not None or events.getEventCount("key")
        or transport._running or baseline != counts()):
    raise AssertionError(("startup rollback", baseline, counts()))


class DeferredResponse:
    headers = {"Content-Type": "text/event-stream"}

    def __init__(self):
        self.lines = iter((b'data: {"id":1}\n', b'\n', b''))
        self.ready = threading.Event()
        self.closed = threading.Event()

    def readline(self):
        if not self.ready.wait(3) or self.closed.is_set():
            return b""
        return next(self.lines)

    def close(self):
        self.closed.set()

    def __enter__(self):
        return self

    def __exit__(self, *args):
        self.close()


response = DeferredResponse()
transport = sse_transport.SSETransport("http://127.0.0.1/mcp")
original = sse_transport.urllib
try:
    request = SimpleNamespace(Request=original.request.Request, urlopen=lambda *a, **kw: response)
    sse_transport.urllib = SimpleNamespace(request=request, error=original.error)
    if not transport.connect():
        raise AssertionError("connect failed")
    transport.send("{}")
    if response.closed.is_set():
        raise AssertionError("response closed before reader started")
    response.ready.set()
    if transport.receive(3000) != '{"id":1}' or not response.closed.wait(2):
        raise AssertionError("SSE response missing or not closed")
finally:
    response.ready.set()
    sse_transport.urllib = original
    transport.disconnect()

done = threading.Event()
for _ in range(30):
    context.run_on_ui_thread(lambda: None)
context.run_on_ui_thread(done.set)
if not done.wait(3):
    raise AssertionError("UI dispatch timed out")
deadline = time.monotonic() + 2
while counts() != baseline and time.monotonic() < deadline:
    time.sleep(0.02)
if baseline != counts():
    raise AssertionError(("callback leak", baseline, counts()))
print("RESOURCE_FAILURES_OK")
