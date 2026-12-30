"""Host-only regression checks. Git operations use an isolated temporary repository."""
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

import quality_gate as quality
import structure_gate as design


class DesignTests(unittest.TestCase):
    def setUp(self):
        self.files = {}
        self.enterContext(patch.object(design, "INDEX", self.files))
        self.modules = {"first": "modules/base/first", "second": "modules/base/second"}
        self.put("settings.gradle.kts", "\n".join(
            f'relocated("{name}", "{path}")' for name, path in self.modules.items()))
        for path in self.modules.values():
            self.put(path + "/build.gradle.kts", "")

    def put(self, path, content):
        self.files[path] = content.encode()

    def test_registry_preserves_duplicates(self):
        self.assertFalse(design.check_module_registry(self.modules))
        self.files["settings.gradle.kts"] *= 2
        self.assertEqual(len(design.check_module_registry(self.modules)), 2)

    def test_no_substring_documentation(self):
        self.put("docs/module-map.md", "### `:first`\n| `:second-api` | ... |")
        self.assertEqual(len(design.check_module_doc(self.modules)), 1)

    def test_cycle_and_test_only_edge(self):
        self.put("modules/base/first/build.gradle.kts", 'api(project(path = ":second"))')
        self.put("modules/base/second/build.gradle.kts",
                 'testImplementation(project(":first"))\n// implementation(project(":first"))')
        self.assertFalse(design.check_dependency_graph(self.modules))
        self.put("modules/base/second/build.gradle.kts", 'implementation(\nproject(":first")\n)')
        self.assertIn("成环", design.check_dependency_graph(self.modules)[0])

    def test_layer_and_stale_exception(self):
        self.put("modules/base/first/build.gradle.kts", 'compileOnly(project(":editor"))')
        modules = dict(self.modules, editor="modules/feature/editor")
        self.assertTrue(design.check_layer_direction(modules))
        self.put("config/gate/layer-direction-allow.txt", "first -> editor")
        self.assertFalse(design.check_layer_direction(modules))
        self.put("modules/base/first/build.gradle.kts", "")
        self.assertTrue(design.check_layer_direction(modules))

    def test_shell_and_unknown_dependencies(self):
        self.put("settings.gradle.kts", 'include(":app")\ninclude(":python")')
        self.put("python/build.gradle.kts",
                 'debugImplementation(project(":app"))\nruntimeOnly(project(":missing"))')
        self.assertEqual(len(design.check_dependency_graph({})), 2)

    def test_missing_package_sync(self):
        self.put("python/src/main/assets/python/wumin_new/__init__.py", "")
        self.put(design.BOOTSTRAP.relative_to(design.ROOT).as_posix(), "FRAMEWORK_PACKAGES = {}")
        self.put("python/build.gradle.kts",
                 'assets.excludes("python/wumin_new/**")\nfrom(frameworkDir) { include("wumin_new/**") }')
        errors = design.check_framework_packages()
        self.assertEqual(len(errors), 1)
        self.assertIn("FRAMEWORK_PACKAGES", errors[0])

    def test_comment_is_not_a_registration(self):
        self.put("tests/ui/suite_new.ui.py", "")
        self.put("tests/ui/run_ui_all.py", 'SUITES = []  # ("suite_new.ui.py", "new.json")')
        self.assertTrue(design.check_ui_suite_registry())

    def test_ui_lifecycle_boundaries(self):
        folder = design.UI_INIT.parent.relative_to(design.ROOT).as_posix()
        self.put(folder + "/view.py", """
class Widget:
    def _mark_mounted(self):
        self._mounted = True
    def other(self):
        self._mounted = True
""")
        self.put(folder + "/extra/view.py", """
class Custom:
    def _dispose_subtree(self):
        self._parent = None
        setattr(self, "_pending_attached", False)
        self._prepare_tree()
        self._bind_reactive_tree()
""")
        errors = design.check_ui_boundaries()
        self.assertEqual(len(errors), 6, errors)
        self.assertIn("extra/view.py:3", "\n".join(errors))

    def test_float_uses_ui_mount_and_dispatch(self):
        folder = design.UI_INIT.parents[1].relative_to(design.ROOT).as_posix()
        self.put(folder + "/float/window.py", "root._prepare_tree()\nhost.handler.post(fn)")
        errors = design.check_ui_boundaries()
        self.assertEqual(len(errors), 2, errors)
        self.assertTrue(all("wumin/float/window.py:" in error for error in errors))

    def test_ui_dispatch_boundaries(self):
        folder = design.UI_INIT.parent.relative_to(design.ROOT).as_posix()
        self.put(folder + "/host.py", "host.handler.post(fn)\nhost._actions.append(fn)")
        self.put(folder + "/good.py", """
# host._enqueue(fn)
host.post(fn)
host.update_structure(self, apply, value)
host.run_sync(read)
child._claim_parent(self)
child._mark_mounted()
""")
        self.assertFalse(design.check_ui_boundaries())
        self.put(folder + "/bad.py", """
from .host import current_batch as frame
host.handler.post(fn)
host._actions.clear()
host._enqueue(fn)
""")
        errors = design.check_ui_boundaries()
        self.assertEqual(len(errors), 4, errors)
        self.assertTrue(all("bad.py:" in error for error in errors))

    def test_full_mode_cannot_drop_suite(self):
        self.put("tests/bridge/suite_new.py", "")
        self.put("tests/bridge/verify.py",
                 "SUITES = {'new': {'file': 'suite_new.py'}}\nMODE_SUITES = {'full': []}")
        self.assertTrue(design.check_bridge_suite_registry())

    def test_cython_needs_host_binary(self):
        violations = quality.structural_checks(["python/src/main/cython/proxy.py", "other/libwuminpy.so"])
        self.assertIn("native-lib-out-of-sync", [v["rule"] for v in violations])

    def test_terminal_command_needs_helper_binary(self):
        source = "modules/feature/merminal/src/main/cpp/terminal_command.c"
        binary = "modules/feature/merminal/src/main/jniLibs/arm64-v8a/libwumin_command.so"
        violations = quality.structural_checks([source])
        self.assertIn("terminal-command-out-of-sync", [v["rule"] for v in violations])
        violations = quality.structural_checks([source, binary])
        self.assertNotIn("terminal-command-out-of-sync", [v["rule"] for v in violations])

    def test_baseline_does_not_exempt_replacement(self):
        def fingerprints(source):
            with patch.object(quality, "INDEX", {"Sample.kt": source.encode()}):
                return [quality.fingerprint(v) for v in quality.scan_file(quality.ROOT / "Sample.kt")]

        old = fingerprints("a!!")
        self.assertEqual(old, fingerprints("// unrelated\na!!"))
        self.assertNotEqual(old, fingerprints("b!!"))
        self.assertEqual(len(set(fingerprints("a!!\na!!"))), 2)


@unittest.skipUnless(Path(__file__).with_name("repo_guard.py").exists(), "private hook only")
class StagedTests(unittest.TestCase):
    def setUp(self):
        self.root = Path(self.enterContext(tempfile.TemporaryDirectory()))
        self.env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
        self.env["PYTHONIOENCODING"] = "utf-8"
        self.project = self.root / "wuminpy"
        tools = self.project / "tools"
        tools.mkdir(parents=True)
        for script in ("repo_guard.py", "structure_gate.py", "quality_gate.py"):
            shutil.copy(Path(__file__).with_name(script), tools)
        self.git("init", "-q")
        self.version = self.project / quality.APP_BUILD
        self.version.parent.mkdir()
        self.version.write_text('buildConfigField("int", "ASSET_BUNDLE_VERSION", "7")', encoding="utf8")
        self.source = self.project / "python/src/main/assets/python/wumin/ui/示例.py"
        self.source.parent.mkdir(parents=True)
        self.source.write_text("value = 1", encoding="utf8")
        self.git("add", ".")
        self.git("-c", "user.name=Gate", "-c", "user.email=gate@example.invalid",
                 "-c", "core.hooksPath=.unused", "commit", "-qm", "fixture", "--no-gpg-sign")

    def git(self, *args):
        subprocess.run(["git", *args], cwd=self.root, env=self.env, capture_output=True, check=True)

    def gate(self, *args):
        return subprocess.run([sys.executable, "-B", "tools/quality_gate.py", *args],
                              cwd=self.project, env=self.env, capture_output=True, encoding="utf8")

    def test_deleted_source_and_unstaged_version(self):
        self.source.unlink()
        self.git("add", "-u")
        self.version.write_text('buildConfigField("int", "ASSET_BUNDLE_VERSION", "8")', encoding="utf8")
        result = self.gate("--staged")
        self.assertEqual(result.returncode, 1, result)
        self.assertIn("asset-bundle-version", result.stdout)
        self.assertEqual(self.gate("--changed").returncode, 0)
        self.git("add", "-u")
        self.version.write_text("", encoding="utf8")
        self.assertEqual(self.gate("--staged").returncode, 0)

    def test_stub_change_requires_version_bump(self):
        stub = self.project / "python/src/main/assets/python/wumin/ui/示例.pyi"
        stub.write_text("value: int\n", encoding="utf8")
        self.git("add", ".")
        result = self.gate("--staged")
        self.assertEqual(result.returncode, 1, result)
        self.assertIn("asset-bundle-version", result.stdout)
        self.version.write_text('buildConfigField("int", "ASSET_BUNDLE_VERSION", "8")', encoding="utf8")
        self.git("add", ".")
        self.assertEqual(self.gate("--staged").returncode, 0)

    def test_partial_commit_uses_blob_not_worktree(self):
        path = self.project / "示例.kt"
        path.write_text("val x = value!!", encoding="utf8")
        self.git("add", ".")
        path.write_text("val x = value", encoding="utf8")
        result = self.gate("--staged")
        self.assertEqual(result.returncode, 1, result)
        self.assertIn("kotlin-double-bang", result.stdout)
        self.assertEqual(self.gate("--changed").returncode, 0)

    def test_structure_uses_staged_module_tree(self):
        settings = self.project / "settings.gradle.kts"
        settings.write_text('relocated("a", "modules/base/a")', encoding="utf8")
        build = self.project / "modules/base/a/build.gradle.kts"
        build.parent.mkdir(parents=True)
        build.write_text('api(project(":a"))', encoding="utf8")
        self.git("add", ".")
        build.write_text("", encoding="utf8")
        # Run just the graph check, since this fixture deliberately has no Android resources.
        command = ("import structure_gate as gate; from repo_guard import staged_files; "
                   "gate.INDEX = staged_files(gate.gate_input); "
                   "print(gate.check_dependency_graph({'a': 'modules/base/a'}))")
        result = subprocess.run([sys.executable, "-B", "-c", command], cwd=self.project / "tools",
                                env=self.env, capture_output=True, encoding="utf8", check=True)
        self.assertIn("成环", result.stdout)


if __name__ == "__main__":
    unittest.main()
