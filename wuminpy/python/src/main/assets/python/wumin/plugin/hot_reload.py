"""热更新系统

支持：
- 文件变更监控
- 自动重载插件
- 版本追踪
- 重载回调

用法:
    from wumin.plugin.hot_reload import HotReloadManager, enable_hot_reload

    # 启用热更新
    enable_hot_reload("com.example.my_plugin", "/sdcard/wumin_plugins/my_plugin")

    # 注册重载回调
    hot_reload.on_reload("com.example.my_plugin", lambda pid: print(f"{pid} 已更新"))

    # 停止监控
    hot_reload.stop_watch()
"""

import os
import sys
import json
import hashlib
import threading
import time
import importlib
import importlib.util
from typing import Dict, List, Optional, Callable, Set

from wumin.util import resources as _resources
from dataclasses import dataclass, field
from pathlib import Path
from enum import Enum


class ChangeType(Enum):
    """变更类型"""
    CODE_CHANGED = "code_changed"       # plugin.py 变更
    MANIFEST_CHANGED = "manifest_changed"  # plugin.json 变更
    DEPS_CHANGED = "deps_changed"       # 依赖文件变更
    ADDED = "added"                     # 新增
    REMOVED = "removed"                 # 删除


@dataclass
class PluginVersion:
    """插件版本信息"""
    plugin_id: str
    version: str
    file_hash: str           # plugin.py 的 MD5
    manifest_hash: str       # plugin.json 的 MD5
    path: str
    loaded_at: float = 0.0
    last_check: float = 0.0

    # 额外监控的文件
    extra_files: Dict[str, str] = field(default_factory=dict)  # path -> hash


@dataclass
class ReloadEvent:
    """重载事件"""
    plugin_id: str
    change_type: ChangeType
    old_version: Optional[str] = None
    new_version: Optional[str] = None
    timestamp: float = 0.0
    success: bool = True
    error: Optional[str] = None


class HotReloadManager:
    """热更新管理器

    功能:
    - 文件变更监控
    - 自动重载插件代码
    - 版本追踪
    - 重载事件通知
    """

    def __init__(self, check_interval: float = 2.0):
        """
        Args:
            check_interval: 检查间隔（秒）
        """
        self.versions: Dict[str, PluginVersion] = {}
        self.check_interval = check_interval
        self._running = False
        self._thread: Optional[threading.Thread] = None
        self._lock = threading.Lock()
        self._stop_event: Optional[threading.Event] = None
        self._exit_unregister = None

        # 回调
        self._on_reload_callbacks: Dict[str, List[Callable]] = {}
        self._on_change_callbacks: List[Callable[[ReloadEvent], None]] = []

        # 重载历史
        self._reload_history: List[ReloadEvent] = []

    def register(self, plugin_id: str, path: str, extra_files: List[str] = None) -> None:
        """注册插件监控

        Args:
            plugin_id: 插件ID
            path: 插件目录路径
            extra_files: 额外监控的文件列表（相对路径）
        """
        plugin_py = os.path.join(path, "plugin.py")
        manifest = os.path.join(path, "plugin.json")

        # 计算文件hash
        def file_hash(p: str) -> str:
            if os.path.exists(p):
                with open(p, 'rb') as f:
                    return hashlib.md5(f.read()).hexdigest()
            return ""

        # 额外文件hash
        extra_hashes = {}
        if extra_files:
            for ef in extra_files:
                ef_path = os.path.join(path, ef) if not os.path.isabs(ef) else ef
                extra_hashes[ef_path] = file_hash(ef_path)

        version_info = self._read_version(manifest)

        with self._lock:
            self.versions[plugin_id] = PluginVersion(
                plugin_id=plugin_id,
                version=version_info,
                file_hash=file_hash(plugin_py),
                manifest_hash=file_hash(manifest),
                path=path,
                loaded_at=time.time(),
                extra_files=extra_hashes
            )

    def unregister(self, plugin_id: str) -> None:
        """取消注册插件监控"""
        with self._lock:
            self.versions.pop(plugin_id, None)

    def _read_version(self, manifest_path: str) -> str:
        """读取版本号"""
        try:
            with open(manifest_path, 'r', encoding='utf-8') as f:
                data = json.load(f)
                return data.get("version", "1.0.0")
        except Exception:
            return "1.0.0"

    def _compute_hash(self, path: str) -> str:
        """计算文件hash"""
        try:
            with open(path, 'rb') as f:
                return hashlib.md5(f.read()).hexdigest()
        except Exception:
            return ""

    def check_changes(self) -> Dict[str, ChangeType]:
        """检查所有注册插件的变更

        Returns:
            {plugin_id: change_type}
        """
        changes = {}
        now = time.time()

        with self._lock:
            for plugin_id, ver in self.versions.items():
                plugin_py = os.path.join(ver.path, "plugin.py")
                manifest = os.path.join(ver.path, "plugin.json")

                # 检查主文件变更
                current_hash = self._compute_hash(plugin_py)
                if current_hash and current_hash != ver.file_hash:
                    changes[plugin_id] = ChangeType.CODE_CHANGED
                    ver.file_hash = current_hash
                    continue

                # 检查清单变更
                manifest_hash = self._compute_hash(manifest)
                if manifest_hash and manifest_hash != ver.manifest_hash:
                    changes[plugin_id] = ChangeType.MANIFEST_CHANGED
                    ver.manifest_hash = manifest_hash
                    ver.version = self._read_version(manifest)
                    continue

                # 检查额外文件变更
                for ef_path, old_hash in ver.extra_files.items():
                    new_hash = self._compute_hash(ef_path)
                    if new_hash != old_hash:
                        changes[plugin_id] = ChangeType.DEPS_CHANGED
                        ver.extra_files[ef_path] = new_hash
                        break

                ver.last_check = now

        return changes

    def reload(self, plugin_id: str) -> bool:
        """重新加载插件

        Args:
            plugin_id: 插件ID

        Returns:
            是否成功
        """
        ver = self.versions.get(plugin_id)
        if not ver:
            return False

        event = ReloadEvent(
            plugin_id=plugin_id,
            change_type=ChangeType.CODE_CHANGED,
            old_version=ver.version,
            new_version=None,
            timestamp=time.time()
        )

        try:
            # 1. 触发停用
            self._trigger_deactivate(plugin_id)

            # 2. 清理模块缓存
            module_name = self._get_module_name(plugin_id)

            # 清理所有相关模块
            to_remove = [m for m in sys.modules if m == module_name or m.startswith(module_name + '.')]
            for m in to_remove:
                del sys.modules[m]

            # 3. 重新导入
            entry_path = os.path.join(ver.path, "plugin.py")
            if os.path.exists(entry_path):
                spec = importlib.util.spec_from_file_location(module_name, entry_path)
                module = importlib.util.module_from_spec(spec)
                sys.modules[module_name] = module
                spec.loader.exec_module(module)

            # 4. 更新版本信息
            manifest = os.path.join(ver.path, "plugin.json")
            new_version = self._read_version(manifest)
            event.new_version = new_version

            # 5. 触发激活
            self._trigger_activate(plugin_id)

            event.success = True
            print(f"[HotReload] 插件 {plugin_id} 已重载 ({ver.version} -> {new_version})")

        except Exception as e:
            event.success = False
            event.error = str(e)
            print(f"[HotReload] 重载失败: {plugin_id}, {e}")
            import traceback
            traceback.print_exc()

        # 记录历史
        self._reload_history.append(event)

        # 触发回调
        self._notify_reload(plugin_id, event)

        return event.success

    def _get_module_name(self, plugin_id: str) -> str:
        """获取模块名"""
        return f"plugin_{plugin_id.replace('.', '_').replace('-', '_')}"

    def _trigger_deactivate(self, plugin_id: str) -> None:
        """触发停用"""
        try:
            from wumin import JavaClass
            PluginBridge = JavaClass("com.wumin.python.PythonPluginBridge")
            PluginBridge.setPluginId(plugin_id)
            PluginBridge.queueIncomingEvent("__deactivate__", "{}")

            # 运行一个tick处理事件
            try:
                import wumin.plugin
                if hasattr(wumin.plugin, 'run_one_tick'):
                    wumin.plugin.run_one_tick()
            except Exception:
                pass

        except Exception as e:
            print(f"[HotReload] 停用失败: {e}")

    def _trigger_activate(self, plugin_id: str) -> None:
        """触发激活"""
        try:
            from wumin import JavaClass
            PluginBridge = JavaClass("com.wumin.python.PythonPluginBridge")
            PluginBridge.setPluginId(plugin_id)
            PluginBridge.queueIncomingEvent("__activate__", "{}")

        except Exception as e:
            print(f"[HotReload] 激活失败: {e}")

    def _notify_reload(self, plugin_id: str, event: ReloadEvent) -> None:
        """通知重载回调"""
        # 插件级别回调
        callbacks = self._on_reload_callbacks.get(plugin_id, [])
        for cb in callbacks:
            try:
                cb(event)
            except Exception as e:
                print(f"[HotReload] 回调错误: {e}")

        # 全局回调
        for cb in self._on_change_callbacks:
            try:
                cb(event)
            except Exception as e:
                print(f"[HotReload] 全局回调错误: {e}")

    def on_reload(self, plugin_id: str, callback: Callable[[ReloadEvent], None]) -> None:
        """注册重载回调

        Args:
            plugin_id: 插件ID
            callback: 回调函数 (ReloadEvent) -> None
        """
        if plugin_id not in self._on_reload_callbacks:
            self._on_reload_callbacks[plugin_id] = []
        self._on_reload_callbacks[plugin_id].append(callback)

    def on_any_reload(self, callback: Callable[[ReloadEvent], None]) -> None:
        """注册全局重载回调"""
        self._on_change_callbacks.append(callback)

    def start_watch(self) -> None:
        """启动后台监控"""
        with self._lock:
            if self._running:
                return
            stop_event = threading.Event()
            thread = threading.Thread(
                target=self._watch_loop, args=(stop_event,), daemon=True, name="HotReload"
            )
            unregister = _resources._auto_kind("worker", self.stop_watch)
            try:
                thread.start()
            except BaseException:
                stop_event.set()
                unregister()
                raise
            self._stop_event, self._thread = stop_event, thread
            self._exit_unregister = unregister
            self._running = True
        print("[HotReload] 监控已启动")

    def stop_watch(self) -> None:
        """停止监控"""
        with self._lock:
            self._running = False
            event = self._stop_event
            thread = self._thread
            unregister = self._exit_unregister
            self._stop_event = None
            self._thread = None
            self._exit_unregister = None
        if event is not None:
            event.set()
        if thread is not None and thread is not threading.current_thread():
            thread.join(timeout=2.0)
        if unregister is not None:
            try:
                unregister()
            except Exception:
                pass
        print("[HotReload] 监控已停止")

    def _watch_loop(self, stop_event: threading.Event) -> None:
        """监控循环"""
        while not stop_event.is_set():
            try:
                changes = self.check_changes()
                for plugin_id, change_type in changes.items():
                    print(f"[HotReload] 检测到变更: {plugin_id} ({change_type.value})")
                    self.reload(plugin_id)
            except Exception as e:
                print(f"[HotReload] 检查错误: {e}")

            stop_event.wait(self.check_interval)

    def get_history(self, plugin_id: str = None, limit: int = 10) -> List[ReloadEvent]:
        """获取重载历史

        Args:
            plugin_id: 插件ID（可选，不指定则返回所有）
            limit: 最大数量

        Returns:
            重载事件列表
        """
        history = self._reload_history
        if plugin_id:
            history = [e for e in history if e.plugin_id == plugin_id]
        return history[-limit:]

    def force_reload(self, plugin_id: str) -> bool:
        """强制重载（不管是否有变更）

        Args:
            plugin_id: 插件ID

        Returns:
            是否成功
        """
        return self.reload(plugin_id)


# 全局热更新管理器
_hot_reload = HotReloadManager()


def get_hot_reload_manager() -> HotReloadManager:
    """获取全局热更新管理器"""
    return _hot_reload


def enable_hot_reload(
    plugin_id: str,
    path: str,
    interval: float = 2.0,
    extra_files: List[str] = None
) -> None:
    """启用插件热更新

    Args:
        plugin_id: 插件ID
        path: 插件目录路径
        interval: 检查间隔（秒）
        extra_files: 额外监控的文件
    """
    _hot_reload.check_interval = interval
    _hot_reload.register(plugin_id, path, extra_files)
    _hot_reload.start_watch()


def disable_hot_reload(plugin_id: str) -> None:
    """禁用插件热更新"""
    _hot_reload.unregister(plugin_id)


def on_reload(plugin_id: str, callback: Callable[[ReloadEvent], None]) -> None:
    """注册重载回调"""
    _hot_reload.on_reload(plugin_id, callback)


def force_reload(plugin_id: str) -> bool:
    """强制重载插件"""
    return _hot_reload.force_reload(plugin_id)
