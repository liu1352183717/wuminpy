"""Host-side regressions for Theme token cache invalidation."""
import importlib
from pathlib import Path
import sys
import threading
import time
import types
import unittest
from unittest.mock import patch


class ThemeCacheTests(unittest.TestCase):
    def setUp(self):
        package = types.ModuleType("_theme_ui")
        package.__path__ = [str(Path(__file__).resolve().parents[2] / "python/src/main/assets/python/wumin/ui")]
        self.enterContext(patch.dict(sys.modules, {package.__name__: package}))
        self.mod = importlib.import_module("_theme_ui.theme")
        self.mod._system_dark = lambda: False

    def test_system_mode_tracks_ui_mode_after_token_was_cached(self):
        theme = self.mod.Theme(mode="system")
        day = theme.resolve_color("@on_surface")
        self.assertEqual(day, 0xFF1C1B1F)
        self.mod._system_dark = lambda: True
        night = theme.resolve_color("@on_surface")
        self.assertEqual(night, 0xFFE6E1E5)
        self.assertEqual(night, theme.colors()["on_surface"])
        self.mod._system_dark = lambda: False
        self.assertEqual(theme.resolve_color("@on_surface"), day)

    def test_explicit_theme_changes_invalidate_cached_tokens(self):
        theme = self.mod.Theme(mode="light", primary="#6750A4")
        day_primary = theme.resolve_color("@primary")
        day_surface = theme.resolve_color("@surface")
        theme.set_mode("dark")
        dark_surface = theme.resolve_color("@surface")
        self.assertEqual(dark_surface, theme.colors()["surface"])
        self.assertNotEqual(dark_surface, day_surface)
        self.assertEqual(theme.resolve_color("@primary"), day_primary)  # explicit primary wins over mode
        theme.set_primary("#00897B")
        changed = theme.resolve_color("@primary")
        self.assertEqual(changed, theme.colors()["primary"])
        self.assertNotEqual(changed, day_primary)
        theme.set_mode("light")
        self.assertEqual(theme.resolve_color("@surface"), day_surface)

    def test_mounted_host_reads_configuration_once_per_change(self):
        reads = []
        self.mod._system_dark = lambda: reads.append(1) or len(reads) == 2
        theme = self.mod.Theme(mode="system")
        self.mod._sync_configuration(True)
        day = theme.resolve_color("@surface")
        for _ in range(10000):
            self.assertEqual(theme.resolve_color("@surface"), day)
        self.assertEqual(len(reads), 1)
        events = []
        self.mod.subscribe_theme(lambda: events.append(theme.resolve_color("@surface")))
        self.mod.reapply_theme()
        self.assertNotEqual(events[0], day)
        self.assertEqual(len(reads), 2)
        self.mod._sync_configuration(False)
        self.assertEqual(theme.resolve_color("@surface"), day)

    def test_dynamic_accent_is_scoped_to_current_configuration_and_mode(self):
        accents = iter((0xff112233, 0xff445566))
        self.mod._system_accent = lambda: next(accents)
        theme = self.mod.Theme(mode="dynamic")
        self.mod._sync_configuration(True)
        self.assertEqual(theme.resolve_color("@primary"), 0xff112233)
        self.assertEqual(theme.resolve_color("@primary"), 0xff112233)
        self.mod.reapply_theme()
        self.assertEqual(theme.resolve_color("@primary"), 0xff445566)
        theme.set_mode("light").set_primary("#00897B")
        self.assertEqual(theme.resolve_color("@primary"), 0xff00897b)

    def test_colors_returns_copy_and_cache_is_not_shared(self):
        theme = self.mod.Theme(mode="light")
        exported = theme.colors()
        exported["surface"] = 0
        self.assertNotEqual(theme.colors()["surface"], 0)

    def test_concurrent_refresh_does_not_publish_old_token(self):
        theme = self.mod.Theme(mode="light", primary="#111111")
        old = theme.colors()["primary"]
        entered = threading.Event()
        release = threading.Event()
        original = theme._colors_map
        read = []

        def slow_map():
            value = original()
            entered.set()
            release.wait(2)
            return value

        theme._colors_map = slow_map
        reader = threading.Thread(target=lambda: read.append(theme.resolve_color("@primary")))
        reader.start()
        self.assertTrue(entered.wait(2))
        setter = threading.Thread(target=lambda: theme.set_primary("#0000FF"))
        setter.start()
        time.sleep(0.05)
        release.set()
        reader.join(2)
        setter.join(2)
        self.assertFalse(reader.is_alive())
        self.assertFalse(setter.is_alive())
        self.assertEqual(read, [old])
        del theme._colors_map
        self.assertEqual(theme.resolve_color("@primary"), theme.colors()["primary"])
        self.assertEqual(theme.resolve_color("@primary"), 0xFF0000FF)


if __name__ == "__main__":
    unittest.main()
