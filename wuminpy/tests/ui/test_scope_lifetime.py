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

    def test_interleaved_tasks_keep_independent_scopes(self):
        scopes = importlib.import_module("_test_ui.scope")
        page = scopes.Scope("page", parent=self.scope)
        seen = []

        async def page_work():
            with scopes.Scope("nested") as nested:
                await asyncio.sleep(0)
                seen.append(("nested", scopes.current_scope() is nested))
            seen.append(("page", scopes.current_scope() is page))
            scopes.on_cleanup(lambda: seen.append("page closed"))

        async def app_work():
            seen.append(("app", scopes.current_scope() is self.scope))

        scopes.push_scope(page)
        try:
            page.launch(page_work)
            self.scope.launch(app_work)
        finally:
            scopes.pop_scope(page)
        for _ in range(3):
            self.sched.pump()
            self.assertIsNone(scopes.current_scope())
        page.dispose()
        self.assertEqual(seen, [
            ("app", True), ("nested", True), ("page", True), "page closed"
        ])

    def test_cancelled_page_task_does_not_fall_back_to_app_scope(self):
        scopes = importlib.import_module("_test_ui.scope")
        page = scopes.Scope("page", parent=self.scope)
        seen = []

        async def worker():
            try:
                await asyncio.sleep(60)
            finally:
                seen.append(scopes.current_scope())

        with self.scope:
            task = page.launch(worker)
            self.sched.pump()
            page.dispose()
            self.sched.pump()
            self.assertTrue(task.cancelled())
            self.assertEqual(seen, [None])
            self.assertIs(scopes.current_scope(), self.scope)

    def test_timer_callback_restores_owning_scope(self):
        scope_mod = importlib.import_module("_test_ui.scope")
        parent = scope_mod.Scope("app")
        self.addCleanup(parent.dispose)
        child = scope_mod.Scope("page", parent=parent)
        self.addCleanup(child.dispose)
        seen, nested = [], []

        def callback():
            seen.append(scope_mod.current_scope())
            scope_mod.delay(0, lambda: nested.append(scope_mod.current_scope()))

        scope_mod.push_scope(parent)
        try:
            child.delay(0, callback)
            self.sched.pump()
            self.drain()
            self.assertEqual(seen, [child])
            # The timer registered inside the callback belongs to the page scope.
            self.assertEqual(len(child._cleanups), 1)
            self.sched.pump()
            self.drain()
            self.assertEqual(nested, [child])
            self.assertFalse(child._cleanups)
        finally:
            scope_mod.pop_scope(parent)

    def test_watch_callback_restores_owning_scope(self):
        scope_mod = importlib.import_module("_test_ui.scope")
        state_mod = importlib.import_module("_test_ui.state")
        parent = scope_mod.Scope("app")
        self.addCleanup(parent.dispose)
        child = scope_mod.Scope("page", parent=parent)
        self.addCleanup(child.dispose)
        source = state_mod.State(1)
        seen = []
        scope_mod.push_scope(parent)
        try:
            child.watch(
                source,
                lambda value: seen.append((value, scope_mod.current_scope())),
                immediate=False,
            )
            source.set(2)
        finally:
            scope_mod.pop_scope(parent)
        self.assertEqual(seen, [(2, child)])
