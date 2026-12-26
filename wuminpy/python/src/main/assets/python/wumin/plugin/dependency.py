"""依赖管理系统

支持：
- 插件依赖声明
- 版本范围匹配（>=, ^, ~, *）
- 拓扑排序确定加载顺序
- 循环依赖检测

用法:
    from wumin.plugin.dependency import DependencyResolver, scan_plugins

    # 扫描插件
    plugins = scan_plugins("/sdcard/wumin_plugins")

    # 注册并解析依赖
    resolver = DependencyResolver()
    for p in plugins:
        resolver.register(p)

    # 获取加载顺序
    order = resolver.resolve("com.example.my_plugin")
    # ['com.example.base', 'com.example.network', 'com.example.my_plugin']
"""

import json
import os
import re
from typing import Dict, List, Set, Optional, Tuple
from dataclasses import dataclass, field


@dataclass
class PluginMeta:
    """插件元信息"""
    plugin_id: str
    name: str
    version: str
    entry: str
    dependencies: Dict[str, str] = field(default_factory=dict)
    optional_deps: Dict[str, str] = field(default_factory=dict)
    provides: Dict[str, str] = field(default_factory=dict)
    permissions: List[str] = field(default_factory=list)
    path: str = ""

    def __hash__(self):
        return hash(self.plugin_id)

    def __eq__(self, other):
        if isinstance(other, PluginMeta):
            return self.plugin_id == other.plugin_id
        return False


class Version:
    """语义版本号解析与比较"""

    def __init__(self, version_str: str):
        self.original = version_str
        self.parts = self._parse(version_str)

    def _parse(self, v: str) -> Tuple[int, ...]:
        """解析版本号为元组"""
        # 移除前缀如 'v1.0.0'
        v = re.sub(r'^v', '', v.strip())
        # 提取数字部分
        parts = []
        for p in v.split('.'):
            match = re.match(r'(\d+)', p)
            if match:
                parts.append(int(match.group(1)))
            else:
                break
        while len(parts) < 3:
            parts.append(0)
        return tuple(parts[:3])

    def __lt__(self, other):
        return self.parts < other.parts

    def __le__(self, other):
        return self.parts <= other.parts

    def __gt__(self, other):
        return self.parts > other.parts

    def __ge__(self, other):
        return self.parts >= other.parts

    def __eq__(self, other):
        if isinstance(other, Version):
            return self.parts == other.parts
        return False

    def __repr__(self):
        return f"Version({self.original})"

    @property
    def major(self) -> int:
        return self.parts[0]

    @property
    def minor(self) -> int:
        return self.parts[1]

    @property
    def patch(self) -> int:
        return self.parts[2]


class VersionRange:
    """版本范围匹配

    支持的格式:
        *           - 任意版本
        1.0.0       - 精确版本
        >=1.0.0     - 大于等于
        >1.0.0      - 大于
        <=1.0.0     - 小于等于
        <1.0.0      - 小于
        ^1.2.0      - 兼容版本 (>=1.2.0, <2.0.0)
        ~1.2.0      - 近似版本 (>=1.2.0, <1.3.0)
        1.0.0 - 2.0.0  - 范围
    """

    def __init__(self, range_str: str):
        self.original = range_str.strip()
        self.constraints = self._parse(self.original)

    def _parse(self, r: str) -> List[Tuple[str, Version]]:
        """解析版本范围约束"""
        r = r.strip()
        constraints = []

        if r == '*':
            return []  # 无约束

        # 范围格式: 1.0.0 - 2.0.0
        if ' - ' in r:
            parts = r.split(' - ')
            if len(parts) == 2:
                constraints.append(('>=', Version(parts[0])))
                constraints.append(('<=', Version(parts[1])))
                return constraints

        # 兼容版本 ^
        if r.startswith('^'):
            v = Version(r[1:])
            constraints.append(('>=', v))
            # ^1.2.3 -> <2.0.0
            constraints.append(('<', Version(f"{v.major + 1}.0.0")))
            return constraints

        # 近似版本 ~
        if r.startswith('~'):
            v = Version(r[1:])
            constraints.append(('>=', v))
            # ~1.2.3 -> <1.3.0
            constraints.append(('<', Version(f"{v.major}.{v.minor + 1}.0")))
            return constraints

        # 比较符
        for op in ['>=', '<=', '>', '<', '=']:
            if r.startswith(op):
                v = Version(r[len(op):])
                actual_op = '==' if op == '=' else op
                constraints.append((actual_op, v))
                return constraints

        # 精确匹配
        constraints.append(('==', Version(r)))
        return constraints

    def matches(self, version: Version) -> bool:
        """检查版本是否在范围内"""
        if not self.constraints:
            return True  # * 匹配任意

        for op, constraint_v in self.constraints:
            if op == '>=' and not (version >= constraint_v):
                return False
            elif op == '>' and not (version > constraint_v):
                return False
            elif op == '<=' and not (version <= constraint_v):
                return False
            elif op == '<' and not (version < constraint_v):
                return False
            elif op == '==' and not (version == constraint_v):
                return False

        return True

    def __repr__(self):
        return f"VersionRange({self.original})"


class DependencyResolver:
    """依赖解析器

    功能:
    - 注册插件元信息
    - 解析依赖关系
    - 拓扑排序确定加载顺序
    - 检测循环依赖
    - 版本兼容性检查
    """

    def __init__(self):
        self.plugins: Dict[str, PluginMeta] = {}
        self.provided: Dict[str, str] = {}  # capability -> plugin_id

    def register(self, meta: PluginMeta) -> None:
        """注册插件元信息"""
        self.plugins[meta.plugin_id] = meta
        # 注册提供的能力
        for cap, version in meta.provides.items():
            self.provided[cap] = meta.plugin_id

    def unregister(self, plugin_id: str) -> None:
        """取消注册插件"""
        meta = self.plugins.pop(plugin_id, None)
        if meta:
            for cap in meta.provides:
                self.provided.pop(cap, None)

    def get(self, plugin_id: str) -> Optional[PluginMeta]:
        """获取插件元信息"""
        return self.plugins.get(plugin_id)

    def resolve(self, plugin_id: str, include_optional: bool = False) -> List[str]:
        """
        解析依赖，返回加载顺序（拓扑排序）

        Args:
            plugin_id: 目标插件ID
            include_optional: 是否包含可选依赖

        Returns:
            插件ID列表，按加载顺序排列

        Raises:
            ValueError: 缺少依赖或循环依赖
        """
        if plugin_id not in self.plugins:
            raise ValueError(f"插件不存在: {plugin_id}")

        visited = set()
        result = []
        path = []  # 用于检测循环

        def visit(pid: str):
            if pid in path:
                cycle = ' -> '.join(path + [pid])
                raise ValueError(f"循环依赖: {cycle}")

            if pid in visited:
                return

            meta = self.plugins.get(pid)
            if not meta:
                raise ValueError(f"缺少依赖: {pid}")

            path.append(pid)

            # 处理必需依赖
            for dep_id, version_range in meta.dependencies.items():
                dep_meta = self.plugins.get(dep_id)
                if not dep_meta:
                    raise ValueError(f"缺少依赖: {dep_id} (required by {pid})")

                # 版本检查
                if not self._check_version(dep_meta.version, version_range):
                    raise ValueError(
                        f"版本不兼容: {dep_id}@{dep_meta.version} "
                        f"不满足 {version_range} (required by {pid})"
                    )

                visit(dep_id)

            # 处理可选依赖
            if include_optional:
                for dep_id, version_range in meta.optional_deps.items():
                    if dep_id in self.plugins:
                        dep_meta = self.plugins[dep_id]
                        if self._check_version(dep_meta.version, version_range):
                            visit(dep_id)

            path.pop()
            visited.add(pid)
            result.append(pid)

        visit(plugin_id)
        return result

    def _check_version(self, actual: str, required: str) -> bool:
        """检查版本是否满足要求"""
        version_range = VersionRange(required)
        actual_version = Version(actual)
        return version_range.matches(actual_version)

    def check_all(self) -> List[Tuple[str, str]]:
        """检查所有插件的依赖完整性

        Returns:
            问题列表 [(plugin_id, error_message), ...]
        """
        issues = []

        for plugin_id, meta in self.plugins.items():
            # 检查必需依赖
            for dep_id, version_range in meta.dependencies.items():
                if dep_id not in self.plugins:
                    issues.append((plugin_id, f"缺少依赖: {dep_id}"))
                else:
                    dep_meta = self.plugins[dep_id]
                    if not self._check_version(dep_meta.version, version_range):
                        issues.append((
                            plugin_id,
                            f"依赖版本不兼容: {dep_id}@{dep_meta.version} 不满足 {version_range}"
                        ))

        return issues

    def get_dependents(self, plugin_id: str) -> Set[str]:
        """获取依赖指定插件的所有插件"""
        dependents = set()

        for pid, meta in self.plugins.items():
            if plugin_id in meta.dependencies or plugin_id in meta.optional_deps:
                dependents.add(pid)

        return dependents

    def get_dependencies(self, plugin_id: str) -> Set[str]:
        """获取指定插件的所有依赖（递归）"""
        if plugin_id not in self.plugins:
            return set()

        all_deps = set()
        to_process = [plugin_id]

        while to_process:
            pid = to_process.pop()
            if pid not in self.plugins:
                continue

            meta = self.plugins[pid]
            for dep_id in meta.dependencies:
                if dep_id not in all_deps:
                    all_deps.add(dep_id)
                    to_process.append(dep_id)

        return all_deps


def scan_plugins(plugin_dir: str) -> List[PluginMeta]:
    """
    扫描目录，发现所有插件

    Args:
        plugin_dir: 插件目录路径

    Returns:
        插件元信息列表
    """
    plugins = []

    if not os.path.exists(plugin_dir):
        return plugins

    for name in os.listdir(plugin_dir):
        path = os.path.join(plugin_dir, name)

        # 检查目录
        if not os.path.isdir(path):
            continue

        # 检查 plugin.json
        manifest_path = os.path.join(path, "plugin.json")
        if not os.path.exists(manifest_path):
            continue

        try:
            with open(manifest_path, 'r', encoding='utf-8') as f:
                data = json.load(f)

            meta = PluginMeta(
                plugin_id=data.get("pluginId", name),
                name=data.get("name", name),
                version=data.get("version", "1.0.0"),
                entry=data.get("entry", "plugin.py"),
                dependencies=data.get("dependencies", {}),
                optional_deps=data.get("optionalDependencies", {}),
                provides=data.get("provides", {}),
                permissions=data.get("permissions", []),
                path=path
            )
            plugins.append(meta)

        except (json.JSONDecodeError, KeyError) as e:
            print(f"[Dependency] 解析插件清单失败: {manifest_path}, {e}")

    return plugins


def load_manifest(plugin_path: str) -> Optional[PluginMeta]:
    """
    加载单个插件的清单

    Args:
        plugin_path: 插件目录路径

    Returns:
        PluginMeta 或 None
    """
    manifest_path = os.path.join(plugin_path, "plugin.json")

    if not os.path.exists(manifest_path):
        return None

    try:
        with open(manifest_path, 'r', encoding='utf-8') as f:
            data = json.load(f)

        return PluginMeta(
            plugin_id=data.get("pluginId", ""),
            name=data.get("name", ""),
            version=data.get("version", "1.0.0"),
            entry=data.get("entry", "plugin.py"),
            dependencies=data.get("dependencies", {}),
            optional_deps=data.get("optionalDependencies", {}),
            provides=data.get("provides", {}),
            permissions=data.get("permissions", []),
            path=plugin_path
        )
    except Exception as e:
        print(f"[Dependency] 加载清单失败: {manifest_path}, {e}")
        return None
