import time
from wumin.ui import App, Column, Text, State
from wumin.ui.host import get_host

app = App()


@app
def page():
    host = get_host()
    for n in (100, 500, 1000):
        t0 = time.perf_counter()
        col = Column(*[Text("item %d" % i) for i in range(n)])
        t1 = time.perf_counter()
        col._prepare_tree()
        host.run_sync(lambda: col._build_tree_main(None))
        t2 = time.perf_counter()
        host.run_sync(lambda: col._dispose_subtree())
        t3 = time.perf_counter()
        print("BENCH n=%d py=%.1fms java=%.1fms dispose=%.1fms" % (
            n, (t1 - t0) * 1000, (t2 - t1) * 1000, (t3 - t2) * 1000))
    s = State(0)
    t = Text(s)
    t._prepare_tree()
    host.run_sync(lambda: t._build_tree_main(None))
    t._bind_reactive_tree()
    t0 = time.perf_counter()
    for i in range(10000):
        s.set(i)
    t1 = time.perf_counter()
    host.run_sync(lambda: None)
    t2 = time.perf_counter()
    print("BENCH state10000=%.1fms flush=%.1fms" % ((t1 - t0) * 1000, (t2 - t0) * 1000))
    host.run_sync(lambda: t._dispose_subtree())
    return Column(Text("BENCH DONE"))


app.run()
