"""Host-only regressions for State and FrameScheduler. No Android imports."""
import importlib.util
from pathlib import Path
import threading
import time
import types
import unittest
from unittest.mock import patch


def load(name):
    path = Path(__file__).resolve().parents[2] / "python/src/main/assets/python/wumin/ui"
    spec = importlib.util.spec_from_file_location(name, path / (name + ".py"))
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


state = load("state")
frame = load("frame")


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
