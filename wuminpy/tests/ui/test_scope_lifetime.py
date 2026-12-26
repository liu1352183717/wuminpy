"""Host-side UI lifetime tests using the production event loop and a queued fake host."""
import asyncio
import importlib
from pathlib import Path
import sys
import threading
import types
import unittest
from unittest.mock import patch


class ScopeLifetimeTests(unittest.TestCase):
    def setUp(self):
        package = types.ModuleType("_test_ui")
        package.__path__ = [str(Path(__file__).resolve().parents[2] / "python/src/main/assets/python/wumin/ui")]
        modules = patch.dict(sys.modules, {"_test_ui": package})
        modules.start()
        self.addCleanup(modules.stop)
        scheduler = importlib.import_module("_test_ui.scheduler")
        self.queue = []
        self.destroyed = False
        self.sched = scheduler.Scheduler(self)
        scheduler.set_scheduler(self.sched)
        self.addCleanup(self.sched.close)
        self.scope = importlib.import_module("_test_ui.scope").Scope()
        self.addCleanup(self.scope.dispose)

    def post_callback(self, fn, *args):
        self.queue.append((fn, args))

    def drain(self):
        while self.queue:
            fn, args = self.queue.pop(0)
            fn(*args)

    def test_timer_cancel_after_post(self):
        events = []
        cancel = self.scope.delay(0, events.append, 1)
        self.sched.pump()
        self.assertTrue(self.queue)
        cancel()
        self.drain()
        self.assertEqual(events, [])
        self.assertFalse(self.scope._cleanups)

    def test_dispose_suppresses_queued_interval(self):
        events = []
        self.scope.interval(30, events.append, 1, immediate=True)
        self.scope.dispose()
        self.drain()
        self.assertEqual(events, [])

    def test_worker_cancel_and_repeated_cleanup(self):
        events = []
        def schedule():
            for i in range(100):
                self.scope.delay(100, events.append, i)()
            self.scope.delay(0, events.append, threading.get_ident())

        thread = threading.Thread(target=schedule)
        thread.start()
        thread.join(3)
        self.assertFalse(thread.is_alive())
        self.sched.pump()
        self.sched.pump()
        self.drain()
        self.assertEqual(events, [thread.ident])
        self.assertFalse(self.scope._cleanups)
        self.assertFalse(self.sched.loop._scheduled)

    def test_watch_and_finished_tasks_unlink(self):
        source = importlib.import_module("_test_ui.state").State(1)
        cancel = self.scope.watch(source, lambda _: None)
        cancel()
        future = self.sched.loop.create_future()
        self.scope.launch(future)
        future.set_result(1)
        self.scope.launch(asyncio.sleep(0))
        for _ in range(4):
            self.sched.pump()
        self.assertFalse(self.scope._cleanups)
        self.assertFalse(self.sched._tasks)

    def test_app_close_cancels_nested_tasks(self):
        events = []
        async def child():
            try:
                await asyncio.sleep(60)
            finally:
                events.append("closed")
        async def parent():
            asyncio.create_task(child())
        self.scope.launch(parent)
        self.sched.pump()
        self.sched.pump()
        self.sched.close()
        self.assertEqual(events, ["closed"])
