"""Compare metaclass lookup and batch dispatch on one idle Android device."""
import argparse
import inspect
import json
from pathlib import Path
import statistics
import sys
import time


def experiment():
    import os
    import time
    import javabridge
    from wumin import JavaClass, batch
    from wumin.bridge import _wrap_result
    from wumin.util.context import get_application_context

    math = JavaClass("java.lang.Math")
    maximum = math.max
    fixed = javabridge.bind_static("java.lang.Math", "max", "(II)I")
    missing = []

    class Meta(type):
        pass

    class Hook(Meta):
        def __getattr__(cls, name):
            missing.append(name)
            raise AttributeError(name)

    class Override(Meta):
        def __getattribute__(cls, name):
            try:
                return type.__getattribute__(cls, name)
            except AttributeError:
                missing.append(name)
                raise

    class Plain(metaclass=Meta):
        max = maximum

    class WithHook(metaclass=Hook):
        max = maximum

    class WithOverride(metaclass=Override):
        max = maximum

    assert Plain.max is WithHook.max is WithOverride.max is math.max is maximum
    rows = {}

    def measure(group, cases, expected, size=1):
        count = max(64, 6000 // size)
        cases = list(cases.items())
        samples = {key: [] for key, _ in cases}
        for key, fn in cases:
            assert fn() == expected, (group, key)
            for _ in range(max(10, count // 10)):
                fn()
        for i in range(6):
            for key, fn in cases if i % 2 == 0 else reversed(cases):
                start = time.perf_counter_ns()
                for _ in range(count):
                    fn()
                elapsed = time.perf_counter_ns() - start
                samples[key].append(round(elapsed / (1000 * count * size), 4))
        rows[group] = samples

    measure("meta", {
        "plain": lambda: Plain.max(3, 7),
        "hook": lambda: WithHook.max(3, 7),
        "override": lambda: WithOverride.max(3, 7),
        "java": lambda: math.max(3, 7),
        "bound": lambda: maximum(3, 7),
        "fixed": lambda: fixed(3, 7),
    }, 7)
    assert not missing, missing
    for cls in (Plain, WithHook, WithOverride):
        assert not hasattr(cls, "missing_method")
    assert missing == ["missing_method", "missing_method"]

    def trial(target, methods, native=False):
        """Benchmark only. Known methods, exact scalar inputs, no re-binding."""
        static = isinstance(target, type)
        receiver = target.__java_name__ if static else target.ref

        def invoke(calls):
            # Include validation and argument snapshots in every timed run.
            # Only fall back before executing any potentially mutating call.
            if type(calls) not in (list, tuple):
                return batch(calls)
            snapshot = []
            for row in calls:
                if type(row) is not tuple or len(row) != 3:
                    return batch(calls)
                owner, key, args = row
                if owner is not target or type(key) is not str or key not in methods:
                    return batch(calls)
                if type(args) not in (list, tuple):
                    return batch(calls)
                for arg in args:
                    if type(arg) is not int and type(arg) is not float:
                        return batch(calls)
                snapshot.append((static, receiver, key, tuple(args)) if native
                                else (methods[key], tuple(args)))
            if native:
                return [_wrap_result(v) for v in javabridge.call_batch(snapshot)]
            result = []
            for method, args in snapshot:
                try:
                    result.append(method(*args))
                except MemoryError:
                    raise
                except Exception as exc:
                    result.append(JavaClass("java.lang.RuntimeException")(str(exc)))
            return result
        return invoke

    pack_max = trial(math, {"max": maximum}, native=True)
    plan_max = trial(math, {"max": maximum})
    for size in (1, 8, 64):
        pairs = [(i, i + 1) for i in range(size)]
        calls = [(math, "max", list(pair)) for pair in pairs]
        ops = [(True, "java.lang.Math", "max", args) for _, _, args in calls]
        # All cases produce a list. The loops below cover valid inputs only
        # and deliberately have no error packaging or structural preflight.
        measure("max_%d" % size, {
            "batch": lambda: batch(calls),
            "native_prepared": lambda: javabridge.call_batch(ops),
            "repack": lambda: pack_max(calls),
            "plan": lambda: plan_max(calls),
            "plan_each_batch": lambda: trial(math, {"max": math.max})(calls),
            "java": lambda: [math.max(x, y) for x, y in pairs],
            "bound": lambda: [maximum(x, y) for x, y in pairs],
            "fixed": lambda: [fixed(x, y) for x, y in pairs],
        }, list(range(1, size + 1)), size)

    calls = [(math, "max", [3, 7] if i % 2 else [1.5, 2.75]) for i in range(8)]
    measure("overloads_8", {
        "batch": lambda: batch(calls),
        "repack": lambda: pack_max(calls),
        "plan": lambda: plan_max(calls),
    }, [2.75, 7] * 4, 8)

    integer = JavaClass("java.lang.Integer")
    mixed = [(math, "max", [3, 7]), (integer, "parseInt", ["42"])] * 4
    measure("classes_8", {"batch": lambda: batch(mixed)}, [7, 42] * 4, 8)

    calls = [(math, "min" if i == 7 else "max", [3, 7]) for i in range(8)]
    plan_both = trial(math, {"max": maximum, "min": math.min})
    measure("late_fallback_8", {
        "batch": lambda: batch(calls),
        "plan": lambda: plan_max(calls),
        "both": lambda: plan_both(calls),
        "both_each_batch": lambda: trial(math, {"max": math.max, "min": math.min})(calls),
    }, [7] * 7 + [3], 8)

    items = JavaClass("java.util.ArrayList")()
    for i in range(8):
        items.add(i)
    get = items.get
    indices = list(range(8))
    calls = [(items, "get", [i]) for i in indices]
    ops = [(False, items, "get", args) for _, _, args in calls]
    refs = [(False, items.ref, "get", args) for _, _, args in calls]
    pack_get = trial(items, {"get": get}, native=True)
    plan_get = trial(items, {"get": get})
    measure("get_8", {
        "batch": lambda: batch(calls),
        "native_prepared": lambda: javabridge.call_batch(ops),
        "native_ref": lambda: javabridge.call_batch(refs),
        "repack": lambda: pack_get(calls),
        "plan": lambda: plan_get(calls),
        "java": lambda: [items.get(i) for i in indices],
        "bound": lambda: [get(i) for i in indices],
    }, indices, 8)

    # Isolate the public wrapper. Keep the real preflight/dispatch measurements
    # above separate from this no-JNI experiment, even on a failing assertion.
    original = javabridge.call_batch
    try:
        empty = [(math, "max", None)] * 8
        pairs = [(math, "max", (1, 2))] * 8
        lists = [(math, "max", [1, 2])] * 8
        receivers = [(items, "get", (1, 2))] * 8
        javabridge.call_batch = lambda ops: []
        measure("prepare_8", {
            "static_empty": lambda: batch(empty),
            "static_tuple": lambda: batch(pairs),
            "static_list": lambda: batch(lists),
            "instance_tuple": lambda: batch(receivers),
            "alternating_classes": lambda: batch(mixed),
        }, [], 8)
        javabridge.call_batch = lambda ops: [1] * 8
        measure("prepare_result_8", {"static_list": lambda: batch(lists)}, [1] * 8, 8)
    finally:
        javabridge.call_batch = original

    # Confirm that a straight substitution of a Python loop changes semantics.
    for run in (batch, pack_get, plan_get):
        results = run([(items, "get", [0]), (items, "get", [88]), (items, "get", [7])])
        assert results[0] == 0 and results[2] == 7
        assert javabridge.is_instance(results[1], "java.lang.Throwable")
    for run in (batch, trial(items, {"add": items.add}), trial(items, {"add": items.add}, True)):
        try:
            run([(items, "add", [9]), (items, None, [0])])
        except TypeError:
            assert items.size() == 8
        else:
            raise AssertionError("malformed item accepted")
    seen = []
    try:
        for i in (0, 88, 7):
            seen.append(get(i))
    except Exception:
        assert seen == [0]
    else:
        raise AssertionError("ordinary bound call did not raise")
    flags = get_application_context().getApplicationInfo().flags
    return {"pid": os.getpid(), "debuggable": bool(flags & 2), "us_per_item": rows}


def returns_experiment():
    """Compare the same receivers before/after registering a Python proxy."""
    import os
    import time
    import javabridge
    from wumin import JavaClass, JavaProxyMeta, batch
    from wumin.util.context import get_application_context

    clock = JavaClass("android.os.SystemClock")
    array = JavaClass("java.util.ArrayList")()
    for value in (123, "abc", None, 1.25):
        array.add(value)
    get = array.get
    fixed = javabridge.bind_instance(array.ref, "get", "(I)Ljava/lang/Object;")
    ops = [(array, "get", (0,))] * 8
    raw = [(False, array.ref, "get", (0,))] * 8
    timer = clock.elapsedRealtime
    fixed_timer = javabridge.bind_static("android.os.SystemClock", "elapsedRealtime", "()J")
    cases = [
        ("clock", lambda: clock.elapsedRealtime(), 1),
        ("bound_clock", timer, 1),
        ("fixed_clock", fixed_timer, 1),
        ("uptime", clock.uptimeMillis, 1),
        ("elapsed_ns", clock.elapsedRealtimeNanos, 1),
        ("size", array.size, 1),
        ("null", lambda: get(2), 1),
        ("int", lambda: get(0), 1),
        ("double", lambda: get(3), 1),
        ("text", lambda: get(1), 1),
        ("fixed_int", lambda: fixed(0), 1),
        ("batch", lambda: batch(ops), 8),
        ("raw", lambda: javabridge.call_batch(raw), 8),
    ]
    rows = {}
    for stage in ("before", "after"):
        if stage == "after":
            class Task(JavaClass("java.lang.Runnable"), metaclass=JavaProxyMeta):
                def run(self):
                    pass
            task = Task()
            array.add(task)
            assert get(4) is task
        assert [get(i) for i in range(4)] == [123, "abc", None, 1.25]
        assert fixed(0) == 123 and batch(ops) == [123] * 8
        samples = rows[stage] = {key: [] for key, _, _ in cases}
        for i in range(6):
            for key, fn, size in cases if i % 2 == 0 else reversed(cases):
                for _ in range(512 // size):
                    fn()
                start = time.perf_counter_ns()
                for _ in range(8192 // size):
                    fn()
                samples[key].append(round((time.perf_counter_ns() - start) / 8192000, 4))
    flags = get_application_context().getApplicationInfo().flags
    return {"pid": os.getpid(), "debuggable": bool(flags & 2), "us_per_item": rows}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    parser.add_argument("--runs", type=int, default=3)
    parser.add_argument("--returns", action="store_true", help=returns_experiment.__doc__)
    args = parser.parse_args()
    if args.runs < 1:
        parser.error("--runs must be positive")
    sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "ui"))
    from run_ui_all import device_session, run_task

    probe = returns_experiment if args.returns else experiment
    label = "returns" if args.returns else "dispatch"
    data = []
    with device_session(args.serial) as (device, folder):
        for i in range(args.runs):
            tasks = device.call("runtime_list_tasks", limit=64)["tasks"]
            if any(not task.get("finishedAtMs") for task in tasks):
                raise RuntimeError("Need an idle device")
            path = folder + "/dispatch_%d.py" % i
            code = inspect.getsource(probe) + (
                f"\nimport json\nreport = {probe.__name__}()\n"
                "with open(%r, 'w') as f: json.dump(report, f)\n" % (path + ".json"))
            device.write_file(path, code)
            run_task(device.call, path, timeout=90)
            data.append(device.read_json(path + ".json"))
            print("run", i + 1, "pid", data[-1]["pid"], flush=True)
    assert len({row["debuggable"] for row in data}) == 1
    print("debuggable", data[0]["debuggable"])
    summary = {}
    for group, cases in data[0]["us_per_item"].items():
        summary[group] = {key: round(statistics.median(
            statistics.median(r["us_per_item"][group][key]) for r in data), 4) for key in cases}
        print(group, summary[group])
    out = Path(__file__).resolve().parent / ".bench" / ("%s-%d.json" % (label, time.time_ns()))
    out.parent.mkdir(exist_ok=True)
    out.write_text(json.dumps({"median_us_per_item": summary, "runs": data}, indent=2),
                   encoding="utf-8")
    print(out)


if __name__ == "__main__":
    main()
