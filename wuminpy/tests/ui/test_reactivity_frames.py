"""Host-only regressions for State and FrameScheduler. No Android imports."""
import importlib
from pathlib import Path
import sys
import threading
import time
import types
import unittest
from unittest.mock import patch


package = types.ModuleType("_reactivity_ui")
package.__path__ = [str(Path(__file__).resolve().parents[2] / "python/src/main/assets/python/wumin/ui")]
with patch.dict(sys.modules, {package.__name__: package}):
    state = importlib.import_module("_reactivity_ui.state")
    frame = importlib.import_module("_reactivity_ui.frame")


class StateTests(unittest.TestCase):
    def test_atomic_update(self):
        source = state.State(0)
        start = threading.Barrier(3)

        def increment(value):
            time.sleep(.01)
            return value + 1

        def worker():
            start.wait(3)
            source.update(increment)

        threads = [threading.Thread(target=worker) for _ in range(2)]
        for thread in threads:
            thread.start()
        start.wait(3)
        for thread in threads:
            thread.join(3)
            self.assertFalse(thread.is_alive())
        self.assertEqual(source.get(), 2)

    def test_diamond_and_direct_observer(self):
        src = state.State(0)
        left = state.Computed(lambda: src() * 2)
        right = state.Computed(lambda: src() * 3)
        total = state.Computed(lambda: left() + right())
        changes = []
        reads = []
        total.subscribe(changes.append)
        src.subscribe(lambda value: reads.append(total()))
        src.set(1)
        self.assertEqual(changes, [5])
        self.assertEqual(reads, [5])

    def test_dynamic_dependencies(self):
        select = state.State(False)
        value = state.State(2)
        twice = state.Computed(lambda: value() * 2)
        branch = state.Computed(lambda: twice() if select() else 0)
        seen = []
        branch.subscribe(seen.append)
        select.set(True)
        value.set(5)
        select.set(False)
        value.set(9)
        self.assertEqual(seen, [4, 10, 0])
        self.assertFalse(twice._subs)

    def test_failed_computed_retracks_new_dependency(self):
        mode = state.State("ok")
        old = state.State(1)
        new = state.State(-1)

        def fn():
            if mode() == "ok":
                return old()
            value = new()
            if value < 0:
                raise ValueError("negative")
            return value

        derived = state.Computed(fn)
        seen = []
        derived.subscribe(seen.append)
        mode.set("alt")  # Raises after reading the new dependency.
        self.assertEqual(seen, [])
        self.assertIn(derived._on_dep, mode._subs)
        self.assertNotIn(derived._on_dep, old._subs)
        self.assertIn(derived._on_dep, new._subs)
        new.set(5)  # Must retry and recover even though the last run raised.
        self.assertEqual(derived(), 5)
        self.assertEqual(seen, [5])

    def test_write_between_first_read_and_subscription(self):
        for indirect in (False, True):
            for fail in (False, True):
                with self.subTest(indirect=indirect, fail=fail):
                    select, source = state.State(False), state.State(-1)
                    dep = state.Computed(source.get) if indirect else source
                    entered, release = threading.Event(), threading.Event()

                    def compute():
                        if not select():
                            return 0
                        value = dep()
                        entered.set()
                        release.wait(3)
                        if fail and value < 0:
                            raise ValueError("outdated input")
                        return value

                    node = state.Computed(compute)
                    seen = []
                    node.subscribe(seen.append)
                    worker = threading.Thread(target=select.set, args=(True,))
                    with patch.object(state._errors, "print_error"):
                        worker.start()
                        try:
                            self.assertTrue(entered.wait(3))
                            source.set(5)
                        finally:
                            release.set()
                            worker.join(3)
                    self.assertFalse(worker.is_alive())
                    self.assertEqual((node(), seen), (5, [5]))
                    source.set(6)
                    self.assertEqual(seen, [5, 6])

    def test_dispose_while_computing_cannot_restore_dependencies(self):
        for fail in (False, True):
            with self.subTest(fail=fail):
                mode, other = state.State(False), state.State(0)
                entered, release = threading.Event(), threading.Event()
                calls = []

                def compute():
                    calls.append(mode())
                    if not mode():
                        return -1
                    value = other()
                    entered.set()
                    release.wait(3)
                    if fail:
                        raise ValueError("late failure")
                    return value

                node = state.Computed(compute)
                worker = threading.Thread(target=mode.set, args=(True,))
                with patch.object(state._errors, "print_error") as log:
                    worker.start()
                    try:
                        self.assertTrue(entered.wait(3))
                        node.dispose()
                        self.assertTrue(worker.is_alive())
                    finally:
                        release.set()
                        worker.join(3)
                    self.assertFalse(worker.is_alive())
                    self.assertEqual(log.call_count, int(fail))
                self.assertFalse(mode._subs or other._subs or node._deps)
                other.set(2)
                self.assertEqual(calls, [False, True])
                self.assertEqual(node.get(), -1)

    def test_dispose_during_dependency_subscription(self):
        class LateSource(state.State):
            def subscribe(self, callback):
                unsubscribe = super().subscribe(callback)
                node.dispose()
                return unsubscribe

        mode, other = state.State(False), LateSource(5)
        node = state.Computed(lambda: other() if mode() else 0)
        mode.set(True)
        self.assertFalse(mode._subs or other._subs or node._deps)
        self.assertEqual(node.get(), 0)

    def test_generator_and_failed_setup(self):
        src = state.State(1)
        derived = state.Computed(src.get, deps=iter([src]))
        derived.dispose()
        self.assertFalse(src._subs)
        with self.assertRaises(ZeroDivisionError):
            state.Computed(lambda: 1 / 0, deps=[src])
        self.assertFalse(src._subs)

    def test_nested_write(self):
        src = state.State(0)
        twice = state.Computed(lambda: src() * 2)
        seen = []
        src.subscribe(lambda v: src.set(2) if v == 1 else None)
        twice.subscribe(seen.append)
        src.set(1)
        self.assertEqual(seen, [4])

    def test_batch_coalesces_graph_and_notifications(self):
        src = state.State(0)
        calls = {"left": 0, "right": 0, "total": 0}

        def left_fn():
            calls["left"] += 1
            return src() * 2

        def right_fn():
            calls["right"] += 1
            return src() * 3

        def total_fn():
            calls["total"] += 1
            return left() + right()

        left = state.Computed(left_fn)
        right = state.Computed(right_fn)
        total = state.Computed(total_fn)
        direct, changes = [], []
        src.subscribe(direct.append)
        total.subscribe(changes.append)
        before = dict(calls)
        state.begin_reactive_batch()
        try:
            for value in range(1, 101):
                src.set(value)
            self.assertEqual(src.get(), 100)
            self.assertEqual(calls, before)
            self.assertEqual(direct, [])
        finally:
            state.end_reactive_batch()
        self.assertEqual(direct, [100])
        self.assertEqual(changes, [500])
        self.assertEqual(calls, {k: v + 1 for k, v in before.items()})

    def test_batch_multiple_sources_and_roundtrip(self):
        a, b = state.State(1), state.State(2)
        total = state.Computed(lambda: a() + b())
        changes = []
        total.subscribe(changes.append)
        state.begin_reactive_batch()
        try:
            a.set(10)
            b.set(20)
            a.set(11)
            state.flush_reactive_updates()
            self.assertEqual(changes, [31])
            # Returning to the observed values within one batch is a no-op.
            a.set(100)
            b.set(200)
            a.set(11)
            b.set(20)
        finally:
            state.end_reactive_batch()
        self.assertEqual(changes, [31])

    def test_batch_read_flushes_and_nested_scope(self):
        src = state.State(0)
        total = state.Computed(lambda: src() * 10)
        seen = []
        total.subscribe(seen.append)
        state.begin_reactive_batch()
        try:
            state.begin_reactive_batch()
            src.set(1)
            src.set(2)
            state.end_reactive_batch()
            self.assertEqual(seen, [])
            self.assertEqual(total.get(), 20)
            self.assertEqual(seen, [20])
            src.set(3)
            self.assertEqual(src.get(), 3)
            self.assertEqual(seen, [20])
        finally:
            state.end_reactive_batch()
        self.assertEqual(seen, [20, 30])
        self.assertEqual(src.get(), 3)


    def test_roundtrip_refreshes_only_if_observed_during_batch(self):
        x = state.State(0)
        direct, calls = [], []
        x.subscribe(direct.append)
        existing = state.Computed(lambda: calls.append(x()) or x() * 2)
        state.begin_reactive_batch()
        try:
            x.set(1)
            x.set(0)
        finally:
            state.end_reactive_batch()
        self.assertEqual(calls, [0])
        state.begin_reactive_batch()
        try:
            x.set(1)
            mid = state.Computed(lambda: x() * 3)
            existing.recompute()
            x.set(0)
        finally:
            state.end_reactive_batch()
        self.assertEqual((existing(), mid(), direct), (0, 0, []))

    def test_cross_thread_publication_supersedes_batch_baseline(self):
        for final, expected in [(None, [2]), (0, [2, 0])]:
            x = state.State(0)
            y = state.Computed(lambda: 2 * x())
            seen = []
            x.subscribe(seen.append)
            state.begin_reactive_batch()
            try:
                x.set(1)
                worker = threading.Thread(target=x.set, args=(2,))
                worker.start()
                worker.join(2)
                self.assertFalse(worker.is_alive())
                if final is not None:
                    x.set(final)
            finally:
                state.end_reactive_batch()
            self.assertEqual(seen, expected)
            self.assertEqual(y(), x() * 2)

    def test_overlapping_batches_only_latest_writer_publishes(self):
        x = state.State(0)
        seen = []
        x.subscribe(seen.append)
        ready, finish = threading.Event(), threading.Event()

        def worker():
            state.begin_reactive_batch()
            try:
                x.set(2)
                ready.set()
                finish.wait(3)
            finally:
                state.end_reactive_batch()

        state.begin_reactive_batch()
        x.set(1)
        thread = threading.Thread(target=worker)
        thread.start()
        try:
            self.assertTrue(ready.wait(2))
            state.end_reactive_batch()
            self.assertEqual(seen, [])
        finally:
            finish.set()
            thread.join(3)
        self.assertEqual(seen, [2])


class FrameTests(unittest.TestCase):
    def setUp(self):
        host = types.SimpleNamespace(destroyed=False, _request_frame_callback=lambda: True)
        self.s = frame.FrameScheduler(host)

    def test_cancel_snapshot_and_repost(self):
        owner, ran = object(), []

        def first():
            self.s.schedule(lambda: ran.append("next"))
            ran.append(self.s.cancel_owner(owner))

        self.s.schedule(first)
        self.s.schedule(lambda: ran.append("stale"), owner=owner)
        self.s.run_frame()
        self.assertEqual(ran, [1])
        self.s.run_frame()
        self.assertEqual(ran, [1, "next"])

    def test_clear_during_frame(self):
        ran = []
        self.s.schedule(self.s.clear)
        self.s.schedule(lambda: ran.append(1))
        self.s.run_frame()
        self.assertFalse(ran)
        self.assertFalse(self.s.has_work)

    def test_aging_does_not_dump_backlog_into_one_frame(self):
        clock, low = [0.0], []

        def busy():
            clock[0] += .010
            self.s.schedule(busy, priority="high")

        def slow(i):
            clock[0] += .010
            low.append(i)

        with patch.object(frame, "time", types.SimpleNamespace(perf_counter=lambda: clock[0])):
            self.s.schedule(busy, priority="high")
            for i in range(4):
                self.s.schedule(lambda i=i: slow(i), priority="low")
            for _ in range(10):
                count = len(low)
                self.s.run_frame()
                self.assertLessEqual(len(low) - count, 1)
        self.assertEqual(low, list(range(4)))


if __name__ == "__main__":
    unittest.main()
