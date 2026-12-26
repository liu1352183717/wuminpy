"""增强版插件SDK - 整合所有优化功能

整合功能:
- 异步RPC调用
- 依赖管理
- 权限控制
- 热更新

用法:
    from wumin.plugin.enhanced import EnhancedPluginSDK, get_sdk

    # 获取SDK实例
    sdk = get_sdk("/sdcard/wumin_plugins")

    # 扫描并注册插件
    sdk.scan_and_register()

    # 按依赖顺序加载
    sdk.load_with_deps("com.example.my_plugin")

    # 获取插件代理
    plugin = sdk.get("com.example.my_plugin")
    result = plugin.echo(msg="hi")

    # 异步调用
    async_plugin = sdk.get_async("com.example.my_plugin")
    result = await async_plugin.echo(msg="hi")

    # 启用热更新
    sdk.enable_hot_reload_all()
"""

import os
import json
from typing import Dict, List, Optional, Set
from dataclasses import dataclass

from .async_api import (
    load_plugin_async,
    AsyncPluginProxy,
    call_plugin_async,
    call_plugin_future,
)
from .dependency import (
    DependencyResolver,
    PluginMeta,
    scan_plugins,
    load_manifest,
    Version,
    VersionRange,
)
from .permission import (
    PermissionManager,
    Permission,
    PermissionGrant,
    require_permission,
    check_permission,
    grant_permission,
    revoke_permission,
    SecureFileOps,
)
from .hot_reload import (
    HotReloadManager,
    enable_hot_reload,
    disable_hot_reload,
    on_reload,
    force_reload,
    ReloadEvent,
)


@dataclass
class PluginInfo:
    """插件信息摘要"""
    plugin_id: str
    name: str
    version: str
    path: str
    loaded: bool = False
    has_permission: bool = False


class EnhancedPluginSDK:
    """增强版插件SDK

    统一入口，整合所有优化功能:
    - 自动扫描注册
    - 依赖解析
    - 权限管理
    - 热更新
    - 异步调用
    """

    def __init__(self, plugin_dir: str = "/sdcard/wumin_plugins"):
        """
        Args:
            plugin_dir: 插件目录
        """
        self.plugin_dir = plugin_dir
        self.resolver = DependencyResolver()
        self.permissions = PermissionManager()
        self.hot_reload = HotReloadManager()

        # 已加载的插件代理
        self._loaded_plugins: Dict[str, AsyncPluginProxy] = {}

        # 插件元信息缓存
        self._meta_cache: Dict[str, PluginMeta] = {}

        # 加载状态
        self._scanned = False

    # ================== 插件发现 ==================

    def scan_and_register(self) -> List[PluginMeta]:
        """扫描插件目录并注册所有插件

        Returns:
            发现的插件列表
        """
        plugins = scan_plugins(self.plugin_dir)

        for meta in plugins:
            self.resolver.register(meta)
            self._meta_cache[meta.plugin_id] = meta

            # 注册权限声明
            self.permissions.register_plugin(meta.plugin_id, meta.permissions)

        self._scanned = True
        return plugins

    def rescan(self) -> List[PluginMeta]:
        """重新扫描（检测新增插件）"""
        return self.scan_and_register()

    def get_discovered_plugins(self) -> List[PluginInfo]:
        """获取所有已发现的插件信息"""
        result = []
        for plugin_id, meta in self._meta_cache.items():
            result.append(PluginInfo(
                plugin_id=plugin_id,
                name=meta.name,
                version=meta.version,
                path=meta.path,
                loaded=plugin_id in self._loaded_plugins,
                has_permission=self._check_has_permissions(plugin_id)
            ))
        return result

    def _check_has_permissions(self, plugin_id: str) -> bool:
        """检查插件是否有权限声明"""
        grants = self.permissions.get_plugin_permissions(plugin_id)
        return any(g.granted for g in grants.values())

    # ================== 加载管理 ==================

    def load_with_deps(self, plugin_id: str) -> bool:
        """按依赖顺序加载插件

        Args:
            plugin_id: 插件ID

        Returns:
            是否成功
        """
        # 解析依赖顺序
        try:
            load_order = self.resolver.resolve(plugin_id)
        except ValueError as e:
            print(f"[SDK] 依赖解析失败: {e}")
            return False

        # 按顺序加载
        for pid in load_order:
            if pid not in self._loaded_plugins:
                if not self._load_single(pid):
                    return False

        return True

    def _load_single(self, plugin_id: str) -> bool:
        """加载单个插件"""
        meta = self._meta_cache.get(plugin_id)
        if not meta:
            print(f"[SDK] 插件未注册: {plugin_id}")
            return False

        try:
            # 创建代理
            proxy = load_plugin_async(plugin_id)
            self._loaded_plugins[plugin_id] = proxy

            # 注册热更新
            self.hot_reload.register(plugin_id, meta.path)

            print(f"[SDK] 加载插件: {plugin_id}@{meta.version}")
            return True

        except Exception as e:
            print(f"[SDK] 加载失败: {plugin_id}, {e}")
            return False

    def unload(self, plugin_id: str) -> bool:
        """卸载插件

        Args:
            plugin_id: 插件ID

        Returns:
            是否成功
        """
        if plugin_id not in self._loaded_plugins:
            return True

        try:
            # 停用
            self._trigger_plugin_deactivate(plugin_id)

            # 移除代理
            del self._loaded_plugins[plugin_id]

            # 取消热更新监控
            self.hot_reload.unregister(plugin_id)

            print(f"[SDK] 卸载插件: {plugin_id}")
            return True

        except Exception as e:
            print(f"[SDK] 卸载失败: {plugin_id}, {e}")
            return False

    def reload(self, plugin_id: str) -> bool:
        """重新加载插件

        Args:
            plugin_id: 插件ID

        Returns:
            是否成功
        """
        return self.hot_reload.force_reload(plugin_id)

    def _trigger_plugin_deactivate(self, plugin_id: str) -> None:
        """触发插件停用"""
        try:
            from wumin import JavaClass
            PluginBridge = JavaClass("com.wumin.python.PythonPluginBridge")
            PluginBridge.setPluginId(plugin_id)
            PluginBridge.queueIncomingEvent("__deactivate__", "{}")
        except Exception:
            pass

    # ================== 插件访问 ==================

    def get(self, plugin_id: str) -> Optional[AsyncPluginProxy]:
        """获取已加载的插件代理（同步风格）

        Args:
            plugin_id: 插件ID

        Returns:
            AsyncPluginProxy 或 None
        """
        return self._loaded_plugins.get(plugin_id)

    def get_async(self, plugin_id: str) -> Optional[AsyncPluginProxy]:
        """获取已加载的插件代理（异步风格）

        Args:
            plugin_id: 插件ID

        Returns:
            AsyncPluginProxy 或 None
        """
        return self._loaded_plugins.get(plugin_id)

    def __getitem__(self, plugin_id: str) -> AsyncPluginProxy:
        """通过索引访问插件代理"""
        proxy = self._loaded_plugins.get(plugin_id)
        if proxy is None:
            raise KeyError(f"插件未加载: {plugin_id}")
        return proxy

    def is_loaded(self, plugin_id: str) -> bool:
        """检查插件是否已加载"""
        return plugin_id in self._loaded_plugins

    def get_loaded_plugins(self) -> Set[str]:
        """获取已加载的插件ID集合"""
        return set(self._loaded_plugins.keys())

    # ================== 依赖管理 ==================

    def get_load_order(self, plugin_id: str) -> List[str]:
        """获取插件加载顺序

        Args:
            plugin_id: 插件ID

        Returns:
            加载顺序列表
        """
        return self.resolver.resolve(plugin_id)

    def check_dependencies(self) -> List[tuple]:
        """检查所有插件的依赖完整性

        Returns:
            问题列表 [(plugin_id, error_message), ...]
        """
        return self.resolver.check_all()

    def get_dependencies(self, plugin_id: str) -> Set[str]:
        """获取插件的所有依赖"""
        return self.resolver.get_dependencies(plugin_id)

    def get_dependents(self, plugin_id: str) -> Set[str]:
        """获取依赖指定插件的所有插件"""
        return self.resolver.get_dependents(plugin_id)

    # ================== 权限管理 ==================

    def grant_permission(
        self,
        plugin_id: str,
        permission: str,
        constraints: Dict = None
    ) -> bool:
        """授予插件权限

        Args:
            plugin_id: 插件ID
            permission: 权限名称
            constraints: 约束条件

        Returns:
            是否成功
        """
        return self.permissions.grant(plugin_id, permission, constraints)

    def revoke_permission(self, plugin_id: str, permission: str) -> bool:
        """撤销插件权限

        Args:
            plugin_id: 插件ID
            permission: 权限名称

        Returns:
            是否成功
        """
        return self.permissions.revoke(plugin_id, permission)

    def check_permission(self, plugin_id: str, permission: str) -> bool:
        """检查插件权限"""
        return self.permissions.check(plugin_id, permission)

    def get_permissions(self, plugin_id: str) -> Dict[Permission, PermissionGrant]:
        """获取插件的权限状态"""
        return self.permissions.get_plugin_permissions(plugin_id)

    def grant_all_permissions(self, plugin_id: str) -> int:
        """授予插件所有声明的权限

        Returns:
            授予的权限数量
        """
        meta = self._meta_cache.get(plugin_id)
        if not meta:
            return 0

        count = 0
        for perm in meta.permissions:
            if self.permissions.grant(plugin_id, perm):
                count += 1

        return count

    # ================== 热更新 ==================

    def enable_hot_reload(self, plugin_id: str, interval: float = 2.0) -> None:
        """启用单个插件的热更新

        Args:
            plugin_id: 插件ID
            interval: 检查间隔
        """
        meta = self._meta_cache.get(plugin_id)
        if meta:
            self.hot_reload.check_interval = interval
            self.hot_reload.register(plugin_id, meta.path)
            self.hot_reload.start_watch()

    def enable_hot_reload_all(self, interval: float = 2.0) -> None:
        """启用所有已加载插件的热更新"""
        self.hot_reload.check_interval = interval
        for plugin_id, proxy in self._loaded_plugins.items():
            meta = self._meta_cache.get(plugin_id)
            if meta:
                self.hot_reload.register(plugin_id, meta.path)
        self.hot_reload.start_watch()

    def disable_hot_reload(self, plugin_id: str) -> None:
        """禁用插件热更新"""
        self.hot_reload.unregister(plugin_id)

    def on_reload(self, plugin_id: str, callback) -> None:
        """注册重载回调"""
        self.hot_reload.on_reload(plugin_id, callback)

    def on_any_reload(self, callback) -> None:
        """注册全局重载回调"""
        self.hot_reload.on_any_reload(callback)

    # ================== 工具方法 ==================

    def get_plugin_meta(self, plugin_id: str) -> Optional[PluginMeta]:
        """获取插件元信息"""
        return self._meta_cache.get(plugin_id)

    def get_plugin_info(self, plugin_id: str) -> Optional[PluginInfo]:
        """获取插件信息摘要"""
        meta = self._meta_cache.get(plugin_id)
        if not meta:
            return None
        return PluginInfo(
            plugin_id=plugin_id,
            name=meta.name,
            version=meta.version,
            path=meta.path,
            loaded=plugin_id in self._loaded_plugins,
            has_permission=self._check_has_permissions(plugin_id)
        )

    def create_secure_file_ops(self, plugin_id: str = None) -> SecureFileOps:
        """创建安全文件操作实例

        Args:
            plugin_id: 插件ID（可选）

        Returns:
            SecureFileOps 实例
        """
        return SecureFileOps(plugin_id)

    def validate_all(self) -> Dict[str, List[str]]:
        """验证所有插件

        Returns:
            {plugin_id: [问题列表]}
        """
        issues = {}

        # 检查依赖
        dep_issues = self.resolver.check_all()
        for plugin_id, msg in dep_issues:
            if plugin_id not in issues:
                issues[plugin_id] = []
            issues[plugin_id].append(msg)

        return issues


# ================== 全局实例 ==================

_sdk: Optional[EnhancedPluginSDK] = None


def get_sdk(plugin_dir: str = None) -> EnhancedPluginSDK:
    """获取全局SDK实例

    Args:
        plugin_dir: 插件目录（首次调用时使用）

    Returns:
        EnhancedPluginSDK 实例
    """
    global _sdk
    if _sdk is None:
        _sdk = EnhancedPluginSDK(plugin_dir or "/sdcard/wumin_plugins")
    return _sdk


def init_sdk(plugin_dir: str = "/sdcard/wumin_plugins") -> EnhancedPluginSDK:
    """初始化SDK

    Args:
        plugin_dir: 插件目录

    Returns:
        EnhancedPluginSDK 实例
    """
    global _sdk
    _sdk = EnhancedPluginSDK(plugin_dir)
    _sdk.scan_and_register()
    return _sdk


# ================== 便捷导出 ==================

__all__ = [
    # 核心类
    'EnhancedPluginSDK',
    'PluginInfo',

    # 全局函数
    'get_sdk',
    'init_sdk',

    # 异步API
    'load_plugin_async',
    'AsyncPluginProxy',
    'call_plugin_async',
    'call_plugin_future',

    # 依赖管理
    'DependencyResolver',
    'PluginMeta',
    'scan_plugins',
    'load_manifest',
    'Version',
    'VersionRange',

    # 权限管理
    'PermissionManager',
    'Permission',
    'PermissionGrant',
    'require_permission',
    'check_permission',
    'grant_permission',
    'revoke_permission',
    'SecureFileOps',

    # 热更新
    'HotReloadManager',
    'enable_hot_reload',
    'disable_hot_reload',
    'on_reload',
    'force_reload',
    'ReloadEvent',
]
