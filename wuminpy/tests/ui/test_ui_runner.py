"""A JSON report is only valid after the matching UI task finishes."""
import unittest
from unittest.mock import Mock, patch

import run_ui_all


class UiRunnerTests(unittest.TestCase):
    def test_waits_for_own_task_to_finish(self):
        call = Mock(side_effect=[
            {"scriptId": "mine"},
            {"tasks": [{"id": "other", "finishedAtMs": 10, "state": "FINISHED"},
                       {"id": "mine", "state": "RUNNING"}]},
            {"tasks": [{"id": "mine", "finishedAtMs": 20, "state": "FINISHED"}]},
        ])
        sample = Mock()
        with patch.object(run_ui_all.time, "sleep"):
            run_ui_all.run_task(call, "test.ui.py", on_poll=sample)
        sample.assert_called_once_with()
        self.assertEqual(call.call_count, 3)

    def test_failed_sample_cancels_own_task(self):
        call = Mock(side_effect=[
            {"scriptId": "mine"},
            {"tasks": [{"id": "mine", "state": "RUNNING"}]},
            {},
        ])
        with self.assertRaisesRegex(RuntimeError, "sample failed"):
            run_ui_all.run_task(call, "test.ui.py",
                                on_poll=Mock(side_effect=RuntimeError("sample failed")))
        call.assert_called_with("runtime_cancel", script_id="mine")

    def test_crash_does_not_pass_or_cancel_another_task(self):
        call = Mock(side_effect=[
            {"scriptId": "mine"},
            {"tasks": [{"id": "mine", "finishedAtMs": 10, "state": "CRASHED"}]},
        ])
        with self.assertRaisesRegex(RuntimeError, "CRASHED"):
            run_ui_all.run_task(call, "test.ui.py")
        self.assertEqual(call.call_count, 2)

    def test_timeout_cancels_only_the_started_task(self):
        call = Mock(return_value={"scriptId": "mine"})
        with self.assertRaises(TimeoutError):
            run_ui_all.run_task(call, "test.ui.py", timeout=0)
        call.assert_called_with("runtime_cancel", script_id="mine")

    def test_active_ui_is_not_replaced(self):
        call = Mock(return_value={"tasks": [{"id": "active", "type": "ui_script"}]})
        with patch.object(run_ui_all, "call_tool", call), self.assertRaisesRegex(RuntimeError, "active UI"):
            run_ui_all.run_suites(run_ui_all.SUITES)
        call.assert_called_once_with("runtime_list_tasks", limit=64)
