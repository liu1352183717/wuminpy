"""在专用测试机运行，重建三次 Python 会话，每次记录首次调用和三轮热调用。"""
import json
import os
from pathlib import Path
import statistics
import tempfile
import time

import device

CODE = r'''
import json, time, javabridge
from wumin.bridge import JavaClass
from wumin.proxy import JavaProxyMeta
Thread = JavaClass("java.lang.Thread")
Runnable = JavaClass("java.lang.Runnable")
Unary = JavaClass("java.util.function.IntUnaryOperator")
Point = JavaClass("android.graphics.Point")
Objects = JavaClass("java.util.Objects")
Identity = JavaClass("java.util.IdentityHashMap")
class Runner(Runnable, metaclass=JavaProxyMeta):
    def run(self):
        pass
class Inc(Unary, metaclass=JavaProxyMeta):
    def applyAsInt(self, value):
        return value + 1

clock = time.perf_counter_ns
holder = Identity()
a,b = Point(1, 2),Point(1, 2)
holder.put(a, "a")
holder.put(b, "b")
empty, t1, t2 = Thread(), Thread(Runner()), Thread(Runner())
op = Inc().__proxy__
acc = JavaClass("java.util.concurrent.atomic.AtomicInteger")(0)
runner = Runner()
diag = hasattr(javabridge, "stats_cb_reset")
data = {}
def measure(name, fn, n=6000, scale=1, callback=False):
    if callback and diag:
        javabridge.stats_cb_reset()
    start = clock()
    fn()
    first = clock() - start
    if callback and diag:
        cold = javabridge.stats_cb_get()
    for _ in range(min(n,200)):
        fn()
    times=[]
    for i in range(3):
        start=clock()
        for _ in range(n):
            fn()
        times.append(round((clock()-start)/(n*scale*1000),3))
    row = dict(first_us=round(first/(scale*1000),3), us=times)
    if callback and diag:
        javabridge.stats_cb_reset()
        for i in range(n):
            fn()
        stats=javabridge.stats_cb_get()
        assert stats['calls'] == n*scale, stats
        row['first_ns']=cold
        row['avg_ns']={k:round(v/stats['calls']) for k,v in stats.items() if k!='calls'}
    data[name] = row
measure('empty', empty.run)
measure('same', t1.run, callback=True)
measure('alternate', lambda: (t1.run(), t2.run()), 3000, 2, True)
measure('one_int', lambda: op.applyAsInt(2), 1000, callback=True)
measure('java_int', lambda: acc.getAndUpdate(op), 1000, callback=True)

def joined(cb):
    thread = Thread(cb) if cb else Thread()
    thread.start()
    thread.join()

measure('empty_join', lambda: joined(None), 16)
measure('callback_join', lambda: joined(runner), 16, callback=True)
measure('no_arg', holder.size)
measure('object', lambda: holder.containsKey(a))
measure('other_object', lambda: (holder.containsKey(a),holder.containsKey(b)), 3000, 2)
measure('two_objects', lambda: Objects.equals(a,b))
measure('str', lambda: holder.containsKey("s"))
assert acc.get() > 0 and holder.containsKey(a) and holder.containsKey(b) and op.applyAsInt(5) == 6
print(json.dumps(data))
'''


def main():
    device.ensure_forward()
    rows = []
    for _ in range(3):
        device.call("python_session", action="stop")
        time.sleep(1)
        try:
            response = device.call("python_eval", engine="app", code=CODE, timeout_ms=45000, timeout=55)
            if not response.get("ok"):
                raise RuntimeError(str(response)[:600])
            rows.append(json.loads(response["output"].strip().splitlines()[-1]))
        finally:
            device.call("python_session", action="stop")
    path = Path(tempfile.gettempdir()) / ("wumin_calls_%d_%d.json" % (time.time(), os.getpid()))
    path.write_text(json.dumps(rows, indent=2), encoding="utf-8")
    for name in rows[0]:
        median = statistics.median(statistics.median(row[name]["us"]) for row in rows)
        print("%-16s %8.3f us" % (name, median))
    print(path)


if __name__ == "__main__":
    main()
