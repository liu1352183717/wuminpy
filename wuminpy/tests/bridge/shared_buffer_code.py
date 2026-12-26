# 共享缓冲区基准（用正式 API wumin.util.shared_buffer）。
# 由 run_shared_buffer.py 通过 MCP python_eval 下发，输出一行 SHARED_JSON={...}。
# 正确性回归在 suite_shared_buffer.py；这里只留基本冒烟 + 三档计时。
import json
import threading
import time

from wumin.util import shared_buffer
from wumin.bridge import JavaClass

Arrays = JavaClass("java.util.Arrays")


def correctness():
    out = {}
    with shared_buffer.create(65536) as sb:
        sb.view[:12] = b"hello shared"
        out["py_to_java"] = bytes([sb.buffer.get(i) for i in range(12)]).decode()

        sb.buffer.put(16, 0x41)
        sb.buffer.put(17, 0x42)
        out["java_to_py"] = bytes(sb.view[16:18]).decode()

        sb.view[100:104] = b"abcd"
        out["slice_java"] = [sb.buffer.get(102), sb.buffer.get(103)]

        ro = sb.view.toreadonly()
        try:
            ro[0] = 1
            out["readonly"] = "WRITE_ALLOWED(BAD)"
        except TypeError:
            out["readonly"] = "TypeError(ok)"

        def writer():
            sb.view[200:204] = b"pass"
        th = threading.Thread(target=writer)
        th.start()
        th.join()
        out["cross_thread"] = bytes([sb.buffer.get(i) for i in range(200, 204)]).decode()
    return out


def bench():
    sizes = [4096, 1048576, 1080 * 2340 * 4]
    res = {}
    for size in sizes:
        data = (bytes(range(256)) * (size // 256 + 1))[:size]
        with shared_buffer.create(size) as sb:
            tries = {"copy_ms": [], "shared_py_write_ms": [], "shared_java_read_ms": []}
            for _ in range(4):
                # A) 复制路径：Python bytes -> Java byte[]（桥接转换）-> Arrays.hashCode
                t0 = time.perf_counter()
                Arrays.hashCode(data)
                tries["copy_ms"].append((time.perf_counter() - t0) * 1000)
                # B) 共享路径：Python 直接写 mmap（不走桥接）+ Java 直接读 MappedByteBuffer
                t0 = time.perf_counter()
                sb.view[:] = data
                tries["shared_py_write_ms"].append((time.perf_counter() - t0) * 1000)
                t0 = time.perf_counter()
                sb.buffer.position(0)
                sb.buffer.limit(size)
                sb.buffer.hashCode()
                tries["shared_java_read_ms"].append((time.perf_counter() - t0) * 1000)
            res[str(size)] = {k: round(min(v), 3) for k, v in tries.items()}
    return res


out = {}
try:
    out["correctness"] = correctness()
except Exception:
    import traceback
    out["correctness_error"] = traceback.format_exc()
try:
    out["bench"] = bench()
except Exception:
    import traceback
    out["bench_error"] = traceback.format_exc()

print("SHARED_JSON=" + json.dumps(out, ensure_ascii=False))
