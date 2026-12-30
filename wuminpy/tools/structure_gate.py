#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""结构门禁：模块登记、分层方向、UI 套件登记、模块文档覆盖。

这些检查只读源码，不需要 Gradle / 设备，可在提交前和 CI 中快速运行：

    python tools/structure_gate.py

退出码 1 表示有缺口。允许清单在 config/gate/layer-direction-allow.txt，
只减不增；新增一条要先写清理由。
"""
from __future__ import annotations

import argparse
import ast
import graphlib
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SETTINGS = ROOT / "settings.gradle.kts"
MODULES = ROOT / "modules"
DOC = ROOT / "docs" / "module-map.md"
ALLOW = ROOT / "config" / "gate" / "layer-direction-allow.txt"
UI_DIR = ROOT / "tests" / "ui"
RUN_ALL = UI_DIR / "run_ui_all.py"
UI_INIT = ROOT / "python" / "src" / "main" / "assets" / "python" / "wumin" / "ui" / "__init__.py"
BOOTSTRAP = ROOT / "app/src/main/java/com/wumin/wuminpy/EnvironmentBootstrapper.java"
BRIDGE_DIR = ROOT / "tests" / "bridge"
VERIFY = BRIDGE_DIR / "verify.py"

# 上层可以依赖下层，反向不允许。
LAYER_RANK = {"api": 0, "base": 1, "runtime": 2, "bridge": 2, "feature": 3}
LAYERS = ("api", "base", "runtime", "bridge", "feature")

RELOC_RE = re.compile(r'\brelocated\s*\(\s*"([^"]+)"\s*,\s*"([^"]+)"\s*,?\s*\)')
PROJECT_DEP_RE = re.compile(
    r'\b(\w*?(?:implementation|api|compileOnly|runtimeOnly))\s*\(\s*'
    r'project\s*\(\s*(?:path\s*=\s*)?":([^"]+)"', re.IGNORECASE
)
INDEX: dict[str, bytes] | None = None


def gate_input(name: str) -> bool:
    return (name in {"settings.gradle.kts", "config/gate/layer-direction-allow.txt", "docs/module-map.md",
                     BOOTSTRAP.relative_to(ROOT).as_posix()}
            or name.endswith("/build.gradle.kts")
            or (name.startswith(("tests/ui/", "tests/bridge/", "python/src/main/assets/python/wumin"))
                and name.endswith(".py")))


def exists(path: Path) -> bool:
    return path.is_file() if INDEX is None else path.relative_to(ROOT).as_posix() in INDEX


def files(folder: Path, pattern: str, recursive: bool = False):
    if INDEX is None:
        return folder.rglob(pattern) if recursive else folder.glob(pattern)
    prefix = folder.relative_to(ROOT).as_posix() + "/"
    return (ROOT / p for p in INDEX if p.startswith(prefix) and Path(p[len(prefix):]).match(pattern)
            and (recursive or "/" not in p[len(prefix):]))


def read(path: Path) -> str:
    if INDEX is not None:
        name = path.relative_to(ROOT).as_posix()
        if name not in INDEX:
            raise FileNotFoundError(name)
        return INDEX[name].decode("utf-8")
    return path.read_text(encoding="utf-8")


def gradle_code(path: Path) -> str:
    # 保留字符串（包括 URL），忽略注释里的旧依赖。
    return re.sub(r'"""[\s\S]*?"""|"(?:\\.|[^"\\])*"|//[^\n]*|/\*[\s\S]*?\*/',
                  lambda m: " " if m[0].startswith("/") else m[0], read(path))


def dependencies(module_dir: Path) -> list[tuple[str, str]]:
    build = module_dir / "build.gradle.kts"
    return PROJECT_DEP_RE.findall(gradle_code(build)) if exists(build) else []


def check_dependency_graph(rel: dict[str, str]) -> list[str]:
    roots = re.findall(r'\binclude\s*\(\s*":([^"]+)"\s*\)', gradle_code(SETTINGS))
    modules = {name: name.replace(":", "/") for name in roots}
    modules.update(rel)
    graph = {}
    out = []
    for name, path in modules.items():
        deps = dependencies(ROOT / path)
        for target in sorted({target for _, target in deps}):
            if target not in modules:
                out.append(f"{path}/build.gradle.kts 依赖了未登记的 :{target}")
            elif target == "app":
                out.append(f":{name} 不能依赖应用壳 :app")
        # 测试和互斥的变体不能拼成生产依赖环。
        graph[name] = sorted({target for config, target in deps
                              if config in {"api", "implementation", "compileOnly"}})
    try:
        graphlib.TopologicalSorter(graph).prepare()
    except graphlib.CycleError as error:
        out.append("生产依赖成环 " + " -> ".join(":" + n for n in error.args[1])
                   + "，请提取公共契约并通过服务注册表解耦")
    return out


def layer_of(name: str, rel: dict[str, str]) -> str | None:
    relpath = rel.get(name)
    if relpath is None:
        return None
    parts = Path(relpath).parts
    if len(parts) >= 2 and parts[0] == "modules" and parts[1] in LAYER_RANK:
        return parts[1]
    return None


def check_module_registry(rel: dict[str, str]) -> list[str]:
    out: list[str] = []
    seen: dict[str, str] = {}
    for name, relpath in RELOC_RE.findall(gradle_code(SETTINGS)):
        if name in seen:
            out.append("模块名重复登记：%s（%s 与 %s）" % (name, seen[name], relpath))
        seen[name] = relpath
        path = ROOT / relpath
        if path.name != name:
            out.append("模块名与目录不一致：%s -> %s（应叫 %s）" % (name, relpath, path.name))
        parts = Path(relpath).parts
        if len(parts) != 3 or parts[0] != "modules" or parts[1] not in LAYER_RANK:
            out.append("模块目录必须在 modules/<%s>/<name>：%s -> %s"
                       % ("|".join(LAYERS), name, relpath))
        elif layer_of(name, rel) is None:
            out.append("模块所在层未知：%s -> %s" % (name, relpath))
        if not exists(path / "build.gradle.kts"):
            out.append("登记了但找不到 build.gradle.kts：%s -> %s" % (name, relpath))

    registered = set(rel.values())
    for build in sorted(files(MODULES, "build.gradle.kts", recursive=True)):
        relpath = build.parent.relative_to(ROOT).as_posix()
        if relpath not in registered:
            out.append("目录 %s 还没有在 settings.gradle.kts 里 relocated() 登记" % relpath)
    return out


def check_layer_direction(rel: dict[str, str]) -> list[str]:
    allow: set[str] = set()
    if exists(ALLOW):
        for raw in read(ALLOW).splitlines():
            line = raw.split("#", 1)[0].strip()
            if line:
                allow.add(line)
    out: list[str] = []
    used: set[str] = set()
    for name, relpath in sorted(rel.items()):
        src_layer = layer_of(name, rel)
        if src_layer is None:
            continue
        for dep in sorted({target for _, target in dependencies(ROOT / relpath)}):
            dst_layer = layer_of(dep, rel)
            edge = "%s -> %s" % (name, dep)
            if dep == "app":
                continue  # check_dependency_graph 对所有模块强制执行，不能豁免。
            if dst_layer is not None and LAYER_RANK[dst_layer] <= LAYER_RANK[src_layer]:
                continue
            if edge in allow:
                used.add(edge)
                continue
            if dst_layer is None:
                out.append("%s 依赖了非分层模块 :%s（如确需，请登记 %s 并写明理由）" % (name, dep, ALLOW.name))
                continue
            if LAYER_RANK[dst_layer] > LAYER_RANK[src_layer]:
                out.append("%s（%s 层）依赖了更上层的 :%s（%s 层）—— 上层可依赖下层，反向禁止"
                           % (name, src_layer, dep, dst_layer))
    stale = allow - used
    if stale:
        out.append("请从 %s 删除不再需要的例外 %s" % (ALLOW.name, ", ".join(sorted(stale))))
    return out


def registry(path: Path, key: str):
    """只读取顶层字面量，忽略注释、示例、其他变量，不加载测试代码。"""
    for node in ast.parse(read(path), filename=str(path)).body:
        if not isinstance(node, ast.Assign) or not any(
                isinstance(t, ast.Name) and t.id == key for t in node.targets):
            continue
        value = ast.literal_eval(node.value)
        if isinstance(node.value, ast.Dict) and len(value) != len(node.value.keys):
            raise ValueError(f"{path.name} 的 {key} 有重复键")
        return value
    raise ValueError(f"{path.name} 缺少 {key} 登记表")


def check_ui_suite_registry() -> list[str]:
    out: list[str] = []
    suites = {p.name for p in files(UI_DIR, "suite_*.ui.py")}
    entries = registry(RUN_ALL, "SUITES")
    names = [e[0] for e in entries]
    results = [e[1] for e in entries]
    for name in sorted(suites - set(names)):
        out.append("UI 套件 tests/ui/%s 没有登记到 run_ui_all.py 的 SUITES" % name)
    for name in sorted(set(names) - suites):
        out.append("run_ui_all.py 登记了不存在的套件：%s" % name)
    dup = {n for n in names if names.count(n) > 1}
    for name in sorted(dup):
        out.append("run_ui_all.py 重复登记套件：%s" % name)
    dup = {n for n in results if results.count(n) > 1}
    for path in sorted(dup):
        out.append("run_ui_all.py 多个套件写同一个结果文件：%s" % path)
    return out


def check_module_doc(rel: dict[str, str]) -> list[str]:
    if not exists(DOC):
        return ["缺少 docs/module-map.md"]
    documented = set(re.findall(r"^(?:#{2,4}|\|)\s*`:([\w-]+)`", read(DOC), re.MULTILINE))
    return ["模块 :%s 没有写进 docs/module-map.md（加新模块时补一行说明）" % name
            for name in sorted(rel) if name not in documented]


def _top_level_names(tree: ast.Module) -> set[str]:
    names: set[str] = set()
    for node in tree.body:
        if isinstance(node, (ast.FunctionDef, ast.AsyncFunctionDef, ast.ClassDef)):
            names.add(node.name)
        elif isinstance(node, ast.Assign):
            for target in node.targets:
                if isinstance(target, ast.Name):
                    names.add(target.id)
        elif isinstance(node, ast.AnnAssign) and isinstance(node.target, ast.Name):
            names.add(node.target.id)
        elif isinstance(node, ast.ImportFrom):
            names.update(a.asname or a.name for a in node.names)
        elif isinstance(node, ast.Import):
            names.update(a.asname or a.name.split(".")[0] for a in node.names)
    return names


def check_framework_packages() -> list[str]:
    """源码存在、APK 打包、宿主同步必须覆盖同一组包。"""
    source = UI_INIT.parents[2]
    packages = {p.parent.name for p in files(source, "__init__.py", recursive=True)
                if p.parent.parent == source and p.parent.name.startswith("wumin")}
    bootstrap = gradle_code(BOOTSTRAP)
    table = re.search(r'\bFRAMEWORK_PACKAGES\s*=\s*\{([^}]*)\}', bootstrap)
    if not table:
        return ["EnvironmentBootstrapper.java 缺少 FRAMEWORK_PACKAGES"]
    build = gradle_code(ROOT / "python/build.gradle.kts")
    # 只看源码打包分支，预编译分支里的同名 include 不能补漏。
    source_build = build.partition("from(frameworkDir)")[2].partition("if (frameworkPrebuilt)")[0]
    rules = {
        "EnvironmentBootstrapper.FRAMEWORK_PACKAGES": re.findall(r'"(wumin\w*)"', table[1]),
        "python/build.gradle.kts 的源码 include": re.findall(r'\binclude\s*\(\s*"(wumin\w*)/\*\*"', source_build),
        "python/build.gradle.kts 的 assets 排除项": re.findall(r'"python/(wumin\w*)/\*\*"', build),
    }
    errors = []
    for label, names in rules.items():
        for pkg in sorted(packages | set(names)):
            if pkg not in packages:
                errors.append(f"{label} 中的 {pkg} 缺少包目录或 __init__.py")
            elif names.count(pkg) != 1:
                errors.append(f"{label} 应登记 {pkg} 一次，实际 {names.count(pkg)} 次")
    return errors


def check_py_ui_exports() -> list[str]:
    """wumin.ui 的 __all__ 必须与懒导出表对得上，懒导出的属性和模块必须存在。"""
    if not exists(UI_INIT):
        return ["找不到 wumin.ui 的 __init__.py：%s" % UI_INIT.relative_to(ROOT)]
    tree = ast.parse(read(UI_INIT))
    groups: dict[str, list[str]] = {}
    allnames: list[str] | None = None
    extras: set[str] = set()
    for node in tree.body:
        if not isinstance(node, ast.Assign):
            continue
        target = node.targets[0]
        if isinstance(target, ast.Name) and target.id == "_LAZY_GROUPS":
            try:
                groups = ast.literal_eval(node.value)
            except Exception:
                return ["_LAZY_GROUPS 不是字面量，structure_gate 无法静态检查"]
        elif isinstance(target, ast.Name) and target.id == "__all__":
            try:
                allnames = list(ast.literal_eval(node.value))
            except Exception:
                return ["__all__ 不是字面量，structure_gate 无法静态检查"]
        elif (isinstance(target, ast.Subscript) and isinstance(target.value, ast.Name)
              and target.value.id == "_LAZY_EXPORTS" and isinstance(target.slice, ast.Constant)
              and isinstance(target.slice.value, str)):
            extras.add(target.slice.value)
    if allnames is None:
        return ["wumin/ui/__init__.py 没有 __all__"]
    out: list[str] = []
    lazy = {name for names in groups.values() for name in names} | extras
    for name in sorted(lazy - set(allnames)):
        out.append("wumin.ui 懒导出 %r 不在 __all__ 里（from wumin.ui import * 拿不到）" % name)
    eager = _top_level_names(tree)
    for name in allnames:
        if name not in lazy and name not in eager:
            out.append("wumin.ui __all__ 的 %r 既不是顶层定义也没有懒导出（import 会 AttributeError）" % name)
    for module, names in groups.items():
        path = UI_INIT.parent / (module.lstrip(".") + ".py")
        if not exists(path):
            out.append("wumin.ui 懒导出模块不存在：%s -> %s" % (module, path.name))
            continue
        try:
            defined = _top_level_names(ast.parse(read(path)))
        except SyntaxError as error:
            out.append("wumin.ui 懒导出模块语法错误：%s（%s）" % (path.name, error))
            continue
        for name in names:
            if name not in defined:
                out.append("wumin.ui 懒导出 %s.%s 在该模块里找不到定义" % (module, name))
    return out


class _UiBoundaries(ast.NodeVisitor):
    """Check framework entry points without importing Android or executing scripts."""

    _writes = {
        "_parent": {"Widget.__init__", "Widget._claim_parent", "Widget._release_parent"},
        "_mounted": {"Widget.__init__", "Widget._mark_mounted", "Widget._dispose_contents"},
        "_pending_attached": {"Widget.__init__", "_MountBatch.__enter__", "_MountBatch.__exit__"},
    }
    _calls = {"_prepare_tree": "_MountBatch.prepare", "_bind_reactive_tree": "_MountBatch.bind"}
    _queue = {"_actions", "_queued_structures", "_enqueue", "_run_actions",
              "_drain_main", "post_merged", "current_batch"}

    def __init__(self, module: str, errors: list[str]):
        self.module = module
        self.errors = errors
        self.scope = []

    def report(self, node, message):
        self.errors.append(f"wumin/{self.module}:{node.lineno} {message}")

    def visit_ClassDef(self, node):
        self.scope.append(node.name)
        self.generic_visit(node)
        self.scope.pop()

    def visit_FunctionDef(self, node):
        self.scope.append(node.name)
        if node.name == "_dispose_subtree" and not self.owns({"Widget._dispose_subtree"}):
            self.report(node, "清理钩子使用 _dispose_contents，保留统一的销毁入口")
        self.generic_visit(node)
        self.scope.pop()

    visit_AsyncFunctionDef = visit_FunctionDef

    def owns(self, methods):
        return self.module == "ui/view.py" and ".".join(self.scope) in methods

    def check_write(self, node, field):
        if field in self._writes and not self.owns(self._writes[field]):
            self.report(node, f"禁止直接修改 {field}，请通过 Widget 和 _MountBatch 管理挂载")

    def visit_Attribute(self, node):
        if isinstance(node.ctx, (ast.Store, ast.Del)):
            self.check_write(node, node.attr)
        if node.attr in self._calls and not self.owns({self._calls[node.attr]}):
            self.report(node, f"{node.attr} 必须由 _MountBatch 调用")
        if self.module != "ui/host.py":
            direct_post = (node.attr in {"post", "postDelayed", "postAtTime"}
                           and isinstance(node.value, ast.Attribute) and node.value.attr == "handler")
            if direct_post or node.attr in self._queue:
                self.report(node, f"禁止绕过 UiHost 调度更新 ({node.attr})")
        self.generic_visit(node)

    def visit_Call(self, node):
        if (isinstance(node.func, ast.Name) and node.func.id in {"setattr", "delattr"}
                and len(node.args) >= 2 and isinstance(node.args[1], ast.Constant)):
            self.check_write(node, node.args[1].value)
        self.generic_visit(node)

    def visit_ImportFrom(self, node):
        if self.module != "ui/host.py" and (node.module or "").split(".")[-1] == "host":
            for alias in node.names:
                if alias.name in self._queue or alias.name in {"_BatchFrame", "_StructureUpdate"}:
                    self.report(node, f"禁止直接导入调度内部对象 {alias.name}，请使用 UiHost")


def check_ui_boundaries() -> list[str]:
    errors = []
    for package in ("ui", "float"):
        for path in sorted(files(UI_INIT.parents[1] / package, "*.py", recursive=True)):
            module = path.relative_to(UI_INIT.parents[1]).as_posix()
            _UiBoundaries(module, errors).visit(ast.parse(read(path), filename=module))
    return errors


def check_bridge_suite_registry() -> list[str]:
    """tests/bridge 的 suite_*.py 必须全部登记在 verify.py 的 SUITES 里。"""
    out: list[str] = []
    suites = {p.name for p in files(BRIDGE_DIR, "suite_*.py")}
    entries = registry(VERIFY, "SUITES")
    registered = {spec["file"] for spec in entries.values()}
    if len(registered) != len(entries):
        out.append("verify.py SUITES 重复登记了同一个套件文件")
    modes = registry(VERIFY, "MODE_SUITES")
    for mode, names in modes.items():
        if len(names) != len(set(names)) or set(names) - entries.keys():
            out.append(f"verify.py 的 {mode} 有重复或未登记的套件")
    missing = entries.keys() - set(modes["full"])
    if missing:
        out.append("verify.py 全量回归未包含 " + ", ".join(sorted(missing)))
    for name in sorted(suites - registered):
        out.append("桥接套件 tests/bridge/%s 没有登记到 verify.py 的 SUITES" % name)
    for name in sorted(registered - suites):
        out.append("verify.py SUITES 登记了不存在的套件：%s" % name)
    return out


CHECKS = (
    ("module-registry", check_module_registry, True),
    ("dependency-graph", check_dependency_graph, True),
    ("layer-direction", check_layer_direction, True),
    ("ui-suite-registry", check_ui_suite_registry, False),
    ("module-doc", check_module_doc, True),
    ("framework-packages", check_framework_packages, False),
    ("py-ui-exports", check_py_ui_exports, False),
    ("ui-lifecycle-and-dispatch", check_ui_boundaries, False),
    ("bridge-suite-registry", check_bridge_suite_registry, False),
)


def main() -> int:
    global INDEX
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--quiet", action="store_true", help="只打印违规，不打印通过项")
    parser.add_argument("--staged", action="store_true", help="私仓提交时只看暂存区")
    args = parser.parse_args()
    if args.staged:
        from repo_guard import staged_files
        INDEX = staged_files(gate_input)
    if not exists(SETTINGS):
        sys.exit("缺少 settings.gradle.kts")
    rel = dict(RELOC_RE.findall(gradle_code(SETTINGS)))
    bad = 0
    for name, fn, pass_rel in CHECKS:
        try:
            problems = fn(rel) if pass_rel else fn()
        except (OSError, SyntaxError, KeyError, TypeError, ValueError) as error:
            problems = [str(error)]
        if problems:
            bad += len(problems)
            print("FAIL %s（%d）" % (name, len(problems)))
            for p in problems:
                print("  - " + p)
        elif not args.quiet:
            print("OK   %s" % name)
    if bad:
        print("structure_gate: %d 项违规。模块/依赖/套件/文档要与 settings、run_ui_all、module-map 对齐。" % bad)
        return 1
    print("structure_gate: 通过")
    return 0


if __name__ == "__main__":
    sys.exit(main())
