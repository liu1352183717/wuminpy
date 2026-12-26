"""Host tests for the Cython-shipped Python execution boundary (no Android needed)."""
import contextlib
import importlib
import io
from pathlib import Path
import sys
import tempfile
import types
import unittest
from unittest.mock import Mock, patch

PACKAGE = Path(__file__).resolve().parents[2] / "python/src/main/cython"


class EntryTests(unittest.TestCase):
    def setUp(self):
        host = types.ModuleType("wumin")
        host.__path__ = [str(PACKAGE)]
        host.check_stop = Mock(return_value=None)
        host.should_stop = Mock(return_value=False)
        proxy = types.ModuleType("wumin.proxy")
        proxy._get_current_script_id = lambda: self.owner
        proxy._set_current_script_id = lambda value: setattr(self, "owner", value)
        self.owner = None
        modules = patch.dict(sys.modules, {"wumin": host, "wumin.proxy": proxy})
        modules.start()
        self.addCleanup(modules.stop)
        for name in ("wumin.runtime", "wumin._debugger"):
            sys.modules.pop(name, None)
        self.runtime = importlib.import_module("wumin.runtime")
        self.host = host
        self.addCleanup(self.runtime._finish, "task")

    def execute(self, entry, kind="CODE", debug=False, external=None):
        with contextlib.redirect_stderr(io.StringIO()):
            return self.runtime.execute(self, "task", kind, entry,
                                        ["--debug", "--module", "中文😄"], external, debug)

    def test_user_arguments_and_cleanup(self):
        before = sys.argv, sys.orig_argv, sys.path
        with tempfile.TemporaryDirectory() as folder:
            file = Path(folder) / "测试.py"
            file.write_text("import sys, wumin\nwumin.android_context.seen = sys.argv.copy()\n",
                            encoding="utf8")
            self.assertEqual(self.execute(str(file), "FILE")[0], 0)
            self.assertEqual(self.seen, [str(file), "--debug", "--module", "中文😄"])
            self.assertEqual(self.owner, "task")
            self.runtime._finish("other")
            self.assertEqual(self.owner, "task")
            self.runtime._finish("task")
            self.assertIsNone(self.owner)
            self.assertFalse(hasattr(self.host, "android_context"))
            for old, new in zip(before, (sys.argv, sys.orig_argv, sys.path)):
                self.assertIs(old, new)
            self.assertEqual(self.execute("测试", "MODULE", external=folder)[0], 0)
            self.assertEqual(self.seen[1:], ["--debug", "--module", "中文😄"])

    def test_resources_loaded_before_first_task_and_reused(self):
        self.host.__path__.append(str(PACKAGE.parent / "assets/python/wumin"))
        sys.modules.pop("wumin.util.resources", None)
        resources = importlib.import_module("wumin.util.resources")
        events = []
        resources._auto(events.append, "unmanaged")
        for owner in ("first", "second"):
            result = self.runtime.execute(self, owner, "CODE", "pass", [], None, False)
            self.assertEqual(result[0], 0)
            resources.on_exit(events.append, owner)
            resources._auto(events.append, "auto-" + owner)
            self.runtime._finish(owner)
            with self.assertRaisesRegex(RuntimeError, "closing"):
                resources._auto(events.append, "late")
        self.assertEqual(events, ["auto-first", "first", "auto-second", "second"])

    def test_counts_are_scoped_and_independent_of_cleanup(self):
        self.host.__path__.append(str(PACKAGE.parent / "assets/python/wumin"))
        sys.modules.pop("wumin.util.resources", None)
        resources = importlib.import_module("wumin.util.resources")
        counts = self.runtime._resource_counts
        for owner in ("first", "second"):
            self.runtime.execute(self, owner, "CODE", "pass", [], None, False)
            self.assertIsNone(counts("wrong", False))
            self.assertIsNone(counts("first", True))
            self.assertEqual(counts(owner, False), (0,) * 14)
            undo = resources._auto_kind("transport", lambda: None)
            resources._auto_kind("worker", undo)
            resources._auto_kind("receiver", lambda: 1 / 0)
            live = counts(owner, False)
            self.assertEqual(live[5:], (3, 0, 1, 1, 1, 3, 0, 0, 0))
            with contextlib.redirect_stderr(io.StringIO()):
                self.runtime._finish(owner)
            self.assertIsNone(counts(owner, False))
            self.assertIsNone(counts("wrong", True))
            result = counts(owner, True)
            self.assertEqual(result[:14], live)
            self.assertEqual(result[14:], (0,) * 10 + (3, 1, 2, 1))

    def test_broken_snapshot_cannot_block_cleanup(self):
        self.host.__path__.append(str(PACKAGE.parent / "assets/python/wumin"))
        sys.modules.pop("wumin.util.resources", None)
        resources = importlib.import_module("wumin.util.resources")
        self.execute("pass")
        cleanup = Mock()
        resources.on_exit(cleanup)
        with patch.object(resources, "_counts", side_effect=RuntimeError):
            self.runtime._finish("task")
        cleanup.assert_called_once_with()
        self.assertIsNone(self.runtime._resource_counts("task", True))

    def test_exit(self):
        for value, expected in [(None, 0), (0, 0), ("0", 1), (7, 7), (-3, -3), (2**50, 1)]:
            self.assertEqual(self.execute(f"raise SystemExit({value!r})")[:2], (expected, "EXIT"))
            self.runtime._finish("task")

    def test_debug_failure_never_runs_user_code(self):
        with patch("wumin._debugger.attach", side_effect=RuntimeError("no listener")):
            result = self.execute("import wumin; wumin.entered = True", debug=True)
        self.assertEqual(result[:2], (1, "DEBUG"))
        self.assertFalse(hasattr(self.host, "entered"))

    def test_cancel_during_owner_setup(self):
        self.host.should_stop.return_value = True
        with patch.object(self.runtime, "_set_current_script_id", side_effect=KeyboardInterrupt):
            result = self.execute("import wumin; wumin.entered = True")
        self.assertEqual(result[:2], (130, "CANCELLED"))
        self.assertFalse(hasattr(self.host, "entered"))

    def test_cancel_after_attach(self):
        self.host.should_stop.return_value = True
        self.host.check_stop.side_effect = [None, KeyboardInterrupt]
        with patch("wumin._debugger.attach"):
            result = self.execute("import wumin; wumin.entered = True", debug=True)
        self.assertEqual(result[:2], (130, "CANCELLED"))
        self.assertFalse(hasattr(self.host, "entered"))

    def test_code_and_error(self):
        result = self.execute("import __main__, sys\nassert __main__.__dict__ is globals()\n1 / 0")
        self.assertEqual(result[:2], (1, "EXECUTE"))
        self.assertIn("ZeroDivisionError", result[2])
        self.assertIn("<string>:3", result[2])


if __name__ == "__main__":
    unittest.main()
