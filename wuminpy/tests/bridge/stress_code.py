# -*- coding: utf-8 -*-
"""桥接压力用例：由 tests/bridge/run_stress.py 注入占位符后下发到 engine="app" 执行。

两个用例：
  A. 并发回调：__THREADS__ 个 Java 线程并发回调同一个 Python 实现的 Runnable，
     共 __CALLBACKS__ 次。看吞吐、丢调用、异常，以及回调缓存是否失控。
  B. 持有 __OBJECTS__ 个真实 JNI 引用，检查显式释放、内存峰值与释放后的回落。

输出一行 `STRESS_JSON={...}` 供宿主解析。
"""
import gc
import json
import time

import javabridge
from wumin.bridge import JavaClass
from wumin.proxy import JavaProxyMeta

CALLBACKS = __CALLBACKS__
THREADS = __THREADS__
OBJECTS = __OBJECTS__

Executor = JavaClass("java.util.concurrent.Executors")
Runnable = JavaClass("java.lang.Runnable")
ArrayList = JavaClass("java.util.ArrayList")


def rss_kb():
    try:
        with open("/proc/self/status", "r") as f:
            for line in f:
                if line.startswith("VmRSS:"):
                    return int(line.split()[1])
    except Exception:
        pass
    return -1


def diag():
    get = getattr(javabridge, "diag_get", None)
    return get() if get is not None else {}


def take(label):
    return {"rss_kb": rss_kb(), "diag": diag()}


result = {"callbacks": CALLBACKS, "threads": THREADS, "objects": OBJECTS}

# ---------- A. 并发回调 ----------
counter = [0]
errors = []


class Cb(Runnable, metaclass=JavaProxyMeta):
    def run(self):
        try:
            counter[0] += 1
        except Exception as exc:  # 代理里抛异常会被桥接吞/记，这里显式收集
            if len(errors) < 10:
                errors.append(repr(exc))


before_a = take("before")
pool = Executor.newFixedThreadPool(THREADS)
cb = Cb()
t0 = time.perf_counter()
for _ in range(CALLBACKS):
    pool.execute(cb)
pool.shutdown()
while not pool.isTerminated():
    time.sleep(0.005)
wall = time.perf_counter() - t0
after_a = take("after")

result["callback"] = {
    "wall_ms": round(wall * 1000, 1),
    "per_call_us": round(wall / max(1, CALLBACKS) * 1e6, 3),
    "calls_per_sec": int(CALLBACKS / wall) if wall > 0 else -1,
    "delivered": counter[0],
    "lost": CALLBACKS - counter[0],
    "errors": errors,
    "rss_before_kb": before_a["rss_kb"],
    "rss_after_kb": after_a["rss_kb"],
    "diag_after": after_a["diag"],
}

# ---------- B. 原生引用 ----------
javabridge.release_object(cb.__proxy__.ref)
gc.collect()
before_b = take("before_b")
t1 = time.perf_counter()
holders = [ArrayList().ref for _ in range(OBJECTS)]
prime_ms = (time.perf_counter() - t1) * 1000
after_b = take("after_b")
live = sum(bool(h.handle) for h in holders)
t2 = time.perf_counter()
for holder in holders:
    javabridge.release_object(holder)
remaining = sum(bool(h.handle) for h in holders)
holders.clear()
gc.collect()
collect_ms = (time.perf_counter() - t2) * 1000
after_release = take("after_release")

result["native_refs"] = {
    "live": live,
    "remaining": remaining,
    "prime_ms": round(prime_ms, 1),
    "collect_ms": round(collect_ms, 1),
    "rss_before_kb": before_b["rss_kb"],
    "rss_peak_kb": after_b["rss_kb"],
    "rss_after_gc_kb": after_release["rss_kb"],
    "rss_growth_kb": after_b["rss_kb"] - before_b["rss_kb"],
    "rss_retained_after_gc_kb": after_release["rss_kb"] - before_b["rss_kb"],
    "diag_before": before_b["diag"],
    "diag_peak": after_b["diag"],
    "diag_after_gc": after_release["diag"],
}

print("STRESS_JSON=" + json.dumps(result, ensure_ascii=False))
