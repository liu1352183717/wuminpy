"""共享缓冲区（wumin.util.shared_buffer）回归套件。由 verify.py 下发执行。"""
import json
import os
import threading
import time
import traceback
import uuid
import weakref

from wumin.util import shared_buffer
from wumin.util.context import get_application_context

results = []

_pulse = globals().get("pulse") or (lambda _m: None)
_stage = globals().get("stage") or (lambda _m: None)
_out = globals().get("RESULT_PATH") or "/sdcard/PYScripts/bridge_suite_sharedbuf.json"


def t(name, fn, expect=None):
    _stage("run " + name)
    t0 = time.perf_counter()
    try:
        v = fn()
        ms = (time.perf_counter() - t0) * 1000
        ok = True if expect is None else (v == expect)
        results.append({"name": name, "ok": ok, "ms": round(ms, 2),
                        "value": repr(v)[:120] if ok else "got %r expect %r" % (v, expect)})
        _pulse("%s %s %.1fms" % (name, "ok" if ok else "FAIL", ms))
    except Exception as e:
        ms = (time.perf_counter() - t0) * 1000
        results.append({"name": name, "ok": False, "ms": round(ms, 2),
                        "error": "%s: %s" % (type(e).__name__, str(e)[:160])})
        _pulse("%s FAIL %.1fms" % (name, ms))


def py_to_java():
    with shared_buffer.create(4096) as sb:
        sb.view[:5] = b"hello"
        return [sb.buffer.get(i) for i in range(5)]


t("sharedbuf_py_to_java", py_to_java, [104, 101, 108, 108, 111])


def java_to_py():
    with shared_buffer.create(4096) as sb:
        sb.buffer.put(0, 65)
        return bytes(sb.view[0:1])


t("sharedbuf_java_to_py", java_to_py, b"A")


def slice_read():
    with shared_buffer.create(4096) as sb:
        sb.view[100:104] = b"abcd"
        return (sb.buffer.get(102), sb.buffer.get(103))


t("sharedbuf_slice", slice_read, (99, 100))


def readonly():
    with shared_buffer.create(64) as sb:
        ro = sb.view.toreadonly()
        try:
            ro[0] = 1
            return "wrote"
        except TypeError:
            return "blocked"


t("sharedbuf_readonly", readonly, "blocked")


def close_state():
    sb = shared_buffer.create(128)
    p = sb.path
    sb.close()
    sb.close()  # 幂等
    return (sb._closed, os.path.exists(p))


t("sharedbuf_close_removes_file", close_state, (True, False))


def close_with_slice():
    sb = shared_buffer.create(4096)
    mapping = weakref.ref(sb._mm)
    sb.view[:3] = b"abc"
    with sb.view[:3] as part:
        sb.close()
        data = bytes(part)
    # 保留已关闭的 sb，最后一个切片释放后 Python 映射也应被释放。
    sb.close()
    return data, mapping() is None, sb.buffer is None, os.path.exists(sb.path)


t("sharedbuf_close_with_slice", close_with_slice, (b"abc", True, True, False))


def cleanup_frequency():
    original = shared_buffer.cleanup_stale
    deadline = shared_buffer._next_cleanup
    calls = []
    try:
        shared_buffer._next_cleanup = 0
        shared_buffer.cleanup_stale = lambda: calls.append(True)
        for _ in range(4):
            with shared_buffer.create(64):
                pass
        return len(calls)
    finally:
        shared_buffer.cleanup_stale = original
        shared_buffer._next_cleanup = deadline


t("sharedbuf_cleanup_frequency", cleanup_frequency, 1)


def bad_size():
    for size in (0, -1):
        try:
            shared_buffer.create(size)
            return "no-error"
        except ValueError:
            pass
    return "ValueError"


t("sharedbuf_bad_size", bad_size, "ValueError")


def cross_thread():
    with shared_buffer.create(1024) as sb:
        def w():
            sb.view[200:204] = b"pass"
        th = threading.Thread(target=w)
        th.start()
        th.join()
        return bytes(sb.view[200:204]), sb.buffer.get(200)


t("sharedbuf_cross_thread", cross_thread, (b"pass", 112))


def disjoint_threads():
    with shared_buffer.create(4096) as sb:
        def w(i):
            sb.view[i * 256:(i + 1) * 256] = bytes([i]) * 256
        ths = [threading.Thread(target=w, args=(i,)) for i in range(4)]
        for th in ths:
            th.start()
        for th in ths:
            th.join()
        return [sb.buffer.get(i * 256) for i in range(4)]


t("sharedbuf_disjoint_threads", disjoint_threads, [0, 1, 2, 3])


def stale_cleanup():
    cache = get_application_context().getCacheDir().getAbsolutePath()
    old = os.path.join(cache, "sharedbuf_stale_" + uuid.uuid4().hex + ".bin")
    fresh = os.path.join(cache, "sharedbuf_fresh_" + uuid.uuid4().hex + ".bin")
    with open(old, "wb") as fh:
        fh.write(b"x")
    with open(fresh, "wb") as fh:
        fh.write(b"x")
    old_t = time.time() - 86400
    os.utime(old, (old_t, old_t))
    try:
        shared_buffer.cleanup_stale()
        return (not os.path.exists(old), os.path.exists(fresh))
    finally:
        try:
            os.remove(fresh)
        except OSError:
            pass


t("sharedbuf_stale_cleanup", stale_cleanup, (True, True))

_stage("汇总")
failures = [r for r in results if not r["ok"]]
summary = {"total": len(results), "passed": len(results) - len(failures),
           "failed": len(failures), "results": results}
open(_out, "w", encoding="utf-8").write(json.dumps(summary, ensure_ascii=False, indent=1))
print("DONE total=%d passed=%d failed=%d" % (len(results), summary["passed"], len(failures)))
