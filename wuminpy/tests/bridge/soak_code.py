# -*- coding: utf-8 -*-
"""设备侧长稳 soak：反复创建/释放 Python 实现的 Java 代理并观察缓存句柄数。

由 tests/bridge/run_soak.py 注入 __ROUNDS__ / __PROXIES__ 后经 MCP 下发到
engine="app" 的内嵌解释器执行。输出一行 SOAK_JSON= 供宿主解析。
"""
import gc
import json
import javabridge
from wumin.bridge import JavaClass
from wumin.proxy import JavaProxyMeta

ROUNDS = __ROUNDS__
PROXIES = __PROXIES__

Runnable = JavaClass("java.lang.Runnable")
Thread = JavaClass("java.lang.Thread")
KEYS = ("proxy_refs", "callback_objects", "callback_types",
        "python_proxies", "python_java_to_py")
LIMITS = {
    "proxy_refs": 512,
    "callback_objects": 512,
    "callback_types": 256,
    "python_proxies": 512,
    "python_java_to_py": 512,
}

javabridge.diag_callback_collect()
maxima = {k: 0 for k in KEYS}

def sample(tag):
    d = javabridge.diag_get()
    for k in KEYS:
        maxima[k] = max(maxima[k], int(d[k]))
    return d

for r in range(ROUNDS):
    for _ in range(PROXIES):
        class Cb(Runnable, metaclass=JavaProxyMeta):
            def run(self):
                return None
        obj = Cb()
        Thread(obj).run()
        ref = obj.__proxy__.ref
        javabridge.release_object(ref)
        del obj
    gc.collect()
    javabridge.call_static("java.lang.System", "gc", [])
    javabridge.call_static("java.lang.System", "runFinalization", [])
    JavaClass("java.lang.Thread").sleep(200)
    d = sample("round")
    if d["python_proxies"] or d["python_java_to_py"] or d["callback_objects"]:
        raise RuntimeError("release_object 后仍有残留: %r" % d)
    if (r + 1) % 5 == 0:
        javabridge.diag_callback_collect()
        d = sample("collect")
        if any(d[k] != 0 for k in KEYS if k != "proxy_refs"):
            raise RuntimeError("collect 后仍有残留: %r" % ({k: d[k] for k in KEYS},))

ok = all(maxima[k] <= LIMITS[k] for k in KEYS)
print("SOAK_JSON=" + json.dumps({
    "ok": ok,
    "rounds": ROUNDS,
    "proxies_per_round": PROXIES,
    "total_proxies": ROUNDS * PROXIES,
    "maxima": maxima,
    "limits": LIMITS,
}))
