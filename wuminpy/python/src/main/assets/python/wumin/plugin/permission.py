"""权限控制系统

支持：
- 插件权限声明
- 运行时权限检查
- 路径访问控制
- 权限组
- 动态授权/撤销

用法:
    from wumin.plugin.permission import (
        PermissionManager, Permission, require_permission, check_permission
    )

    # 在 plugin.json 中声明权限
    {
        "permissions": ["storage.read", "network.http"]
    }

    # 使用装饰器保护方法
    @require_permission("storage.write")
    def save_file(path, content):
        with open(path, 'w') as f:
            f.write(content)

    # 手动检查权限
    if check_permission("camera"):
        take_photo()
"""

import os
import json
from typing import Dict, Set, List, Optional, Callable
from dataclasses import dataclass, field
from enum import Enum
from functools import wraps

from wumin import JavaClass as _JavaClass

try:
    PermissionInterceptor = _JavaClass("com.wumin.python.PermissionInterceptor")
except Exception:
    PermissionInterceptor = None


class Permission(Enum):
    """预定义权限类型"""
    # 存储权限
    STORAGE_READ = "storage.read"
    STORAGE_WRITE = "storage.write"

    # 网络权限
    NETWORK_HTTP = "network.http"
    NETWORK_WEBSOCKET = "network.websocket"
    NETWORK_ALL = "network.all"

    # 硬件权限
    CAMERA = "camera"
    MICROPHONE = "microphone"
    LOCATION = "location"
    BLUETOOTH = "bluetooth"
    NFC = "nfc"

    # 系统权限
    PHONE = "phone"
    SMS = "sms"
    CONTACTS = "contacts"
    CALENDAR = "calendar"

    # 插件权限
    PLUGIN_CALL = "plugin.call"
    PLUGIN_EVENT = "plugin.event"

    # 宿主权限
    HOST_SERVICE = "host.service"
    NOTIFICATION = "notification"

    # 敏感权限
    CLIPBOARD = "clipboard"
    SCREENSHOT = "screenshot"
    OVERLAY = "overlay"


# 权限组定义
PERMISSION_GROUPS: Dict[str, Set[Permission]] = {
    "storage": {Permission.STORAGE_READ, Permission.STORAGE_WRITE},
    "network": {Permission.NETWORK_HTTP, Permission.NETWORK_WEBSOCKET, Permission.NETWORK_ALL},
    "hardware": {Permission.CAMERA, Permission.MICROPHONE, Permission.LOCATION, Permission.BLUETOOTH, Permission.NFC},
    "communication": {Permission.PHONE, Permission.SMS, Permission.CONTACTS},
    "plugin": {Permission.PLUGIN_CALL, Permission.PLUGIN_EVENT},
}

# 危险权限（需要用户明确授权）
DANGEROUS_PERMISSIONS: Set[Permission] = {
    Permission.STORAGE_WRITE,
    Permission.CAMERA,
    Permission.MICROPHONE,
    Permission.LOCATION,
    Permission.PHONE,
    Permission.SMS,
    Permission.CONTACTS,
    Permission.OVERLAY,
    Permission.SCREENSHOT,
}

# 权限说明
PERMISSION_DESCRIPTIONS: Dict[Permission, str] = {
    Permission.STORAGE_READ: "读取存储设备上的文件",
    Permission.STORAGE_WRITE: "写入或修改存储设备上的文件",
    Permission.NETWORK_HTTP: "发送HTTP网络请求",
    Permission.NETWORK_WEBSOCKET: "建立WebSocket连接",
    Permission.CAMERA: "使用摄像头拍照或录像",
    Permission.MICROPHONE: "使用麦克风录音",
    Permission.LOCATION: "获取设备位置信息",
    Permission.PHONE: "拨打电话或读取通话记录",
    Permission.SMS: "发送或读取短信",
    Permission.CONTACTS: "读取或修改联系人",
    Permission.PLUGIN_CALL: "调用其他插件的方法",
    Permission.HOST_SERVICE: "请求宿主服务",
}


@dataclass
class PermissionGrant:
    """权限授予状态"""
    permission: Permission
    granted: bool = False
    constraints: Dict = field(default_factory=dict)  # 额外限制条件
    granted_at: float = 0.0  # 授权时间戳


class PermissionManager:
    """权限管理器

    功能:
    - 注册插件权限声明
    - 检查/授予/撤销权限
    - 路径访问控制
    - 域名访问控制
    """

    def __init__(self):
        # 插件权限表: plugin_id -> {Permission -> PermissionGrant}
        self.plugin_permissions: Dict[str, Dict[Permission, PermissionGrant]] = {}
        # 全局权限检查回调
        self._check_callbacks: List[Callable[[str, str], bool]] = []

    def register_plugin(self, plugin_id: str, permissions: List[str]) -> None:
        """注册插件权限声明

        Args:
            plugin_id: 插件ID
            permissions: 权限列表
        """
        self.plugin_permissions[plugin_id] = {}

        for p in permissions:
            try:
                perm = Permission(p) if isinstance(p, str) else p
                self.plugin_permissions[plugin_id][perm] = PermissionGrant(perm)
            except ValueError:
                # 未知权限，以字符串形式存储
                pass

    def unregister_plugin(self, plugin_id: str) -> None:
        """取消注册插件的权限"""
        self.plugin_permissions.pop(plugin_id, None)

    def grant(self, plugin_id: str, permission: str, constraints: Dict = None) -> bool:
        """授予权限

        Args:
            plugin_id: 插件ID
            permission: 权限名称
            constraints: 额外限制条件（如路径白名单）

        Returns:
            是否成功授予
        """
        try:
            perm = Permission(permission) if isinstance(permission, str) else permission
        except ValueError:
            return False

        if plugin_id not in self.plugin_permissions:
            return False

        if perm not in self.plugin_permissions[plugin_id]:
            # 权限未声明，但仍可授予（用于动态权限）
            self.plugin_permissions[plugin_id][perm] = PermissionGrant(perm)

        import time
        grant = self.plugin_permissions[plugin_id][perm]
        grant.granted = True
        grant.constraints = constraints or {}
        grant.granted_at = time.time()

        # 同步到Java侧
        if PermissionInterceptor:
            try:
                PermissionInterceptor.grantPermission(plugin_id, permission)
            except Exception:
                pass

        return True

    def revoke(self, plugin_id: str, permission: str) -> bool:
        """撤销权限

        Args:
            plugin_id: 插件ID
            permission: 权限名称

        Returns:
            是否成功撤销
        """
        try:
            perm = Permission(permission) if isinstance(permission, str) else permission
        except ValueError:
            return False

        if plugin_id not in self.plugin_permissions:
            return False

        if perm in self.plugin_permissions[plugin_id]:
            self.plugin_permissions[plugin_id][perm].granted = False
            self.plugin_permissions[plugin_id][perm].constraints = {}

        # 同步到Java侧
        if PermissionInterceptor:
            try:
                PermissionInterceptor.revokePermission(plugin_id, permission)
            except Exception:
                pass

        return True

    def check(self, plugin_id: str, permission: str) -> bool:
        """检查权限

        Args:
            plugin_id: 插件ID
            permission: 权限名称

        Returns:
            是否有权限
        """
        try:
            perm = Permission(permission) if isinstance(permission, str) else permission
        except ValueError:
            return False

        # 先检查Java侧
        if PermissionInterceptor:
            try:
                if not PermissionInterceptor.checkPermission(plugin_id, permission):
                    return False
            except Exception:
                pass

        # 检查Python侧
        if plugin_id not in self.plugin_permissions:
            return False

        grant = self.plugin_permissions[plugin_id].get(perm)
        return grant is not None and grant.granted

    def check_path_access(self, plugin_id: str, path: str, write: bool = False) -> bool:
        """检查文件路径访问权限

        Args:
            plugin_id: 插件ID
            path: 文件路径
            write: 是否写操作

        Returns:
            是否有权限访问该路径
        """
        perm = Permission.STORAGE_WRITE if write else Permission.STORAGE_READ

        if plugin_id not in self.plugin_permissions:
            return False

        grant = self.plugin_permissions[plugin_id].get(perm)
        if not grant or not grant.granted:
            return False

        # 检查路径约束
        allowed_paths = grant.constraints.get("paths", [])
        if not allowed_paths:
            return True  # 无约束，允许任意路径

        # 检查路径是否在允许范围内
        path = os.path.abspath(path)
        for allowed in allowed_paths:
            allowed = os.path.abspath(allowed)
            try:
                if os.path.commonpath([path, allowed]) == allowed:
                    return True
            except ValueError:
                continue

        return False

    def check_domain_access(self, plugin_id: str, domain: str) -> bool:
        """检查域名访问权限

        Args:
            plugin_id: 插件ID
            domain: 域名

        Returns:
            是否有权限访问该域名
        """
        if plugin_id not in self.plugin_permissions:
            return False

        grant = self.plugin_permissions[plugin_id].get(Permission.NETWORK_HTTP)
        if not grant or not grant.granted:
            return False

        allowed_domains = grant.constraints.get("domains", [])
        if not allowed_domains:
            return True  # 无约束

        # 检查域名匹配
        for allowed in allowed_domains:
            if domain == allowed or domain.endswith('.' + allowed):
                return True

        return False

    def get_plugin_permissions(self, plugin_id: str) -> Dict[Permission, PermissionGrant]:
        """获取插件的所有权限状态"""
        return self.plugin_permissions.get(plugin_id, {})

    def is_dangerous(self, permission: str) -> bool:
        """检查是否为危险权限"""
        try:
            perm = Permission(permission) if isinstance(permission, str) else permission
            return perm in DANGEROUS_PERMISSIONS
        except ValueError:
            return False

    def add_check_callback(self, callback: Callable[[str, str], bool]) -> None:
        """添加权限检查回调

        Args:
            callback: 回调函数 (plugin_id, permission) -> bool
        """
        self._check_callbacks.append(callback)


# 全局权限管理器
_permission_manager = PermissionManager()


def get_permission_manager() -> PermissionManager:
    """获取全局权限管理器"""
    return _permission_manager


def require_permission(permission: str, message: str = None):
    """权限装饰器 - 保护敏感方法

    Args:
        permission: 所需权限
        message: 权限不足时的错误信息

    用法:
        @require_permission("storage.write")
        def save_file(path, content):
            with open(path, 'w') as f:
                f.write(content)
    """
    def decorator(func):
        @wraps(func)
        def wrapper(*args, **kwargs):
            plugin_id = _get_current_plugin_id()
            if not _permission_manager.check(plugin_id, permission):
                msg = message or f"缺少权限: {permission}"
                raise PermissionError(msg)
            return func(*args, **kwargs)
        return wrapper
    return decorator


def check_permission(permission: str, plugin_id: str = None) -> bool:
    """检查当前插件是否有指定权限

    Args:
        permission: 权限名称
        plugin_id: 插件ID（可选，默认当前插件）

    Returns:
        是否有权限
    """
    if plugin_id is None:
        plugin_id = _get_current_plugin_id()
    return _permission_manager.check(plugin_id, permission)


def grant_permission(plugin_id: str, permission: str, constraints: Dict = None) -> bool:
    """授予权限

    Args:
        plugin_id: 插件ID
        permission: 权限名称
        constraints: 额外限制条件

    Returns:
        是否成功
    """
    return _permission_manager.grant(plugin_id, permission, constraints)


def revoke_permission(plugin_id: str, permission: str) -> bool:
    """撤销权限

    Args:
        plugin_id: 插件ID
        permission: 权限名称

    Returns:
        是否成功
    """
    return _permission_manager.revoke(plugin_id, permission)


def check_path_access(path: str, write: bool = False, plugin_id: str = None) -> bool:
    """检查文件路径访问权限

    Args:
        path: 文件路径
        write: 是否写操作
        plugin_id: 插件ID（可选）

    Returns:
        是否有权限
    """
    if plugin_id is None:
        plugin_id = _get_current_plugin_id()
    return _permission_manager.check_path_access(plugin_id, path, write)


def check_domain_access(domain: str, plugin_id: str = None) -> bool:
    """检查域名访问权限

    Args:
        domain: 域名
        plugin_id: 插件ID（可选）

    Returns:
        是否有权限
    """
    if plugin_id is None:
        plugin_id = _get_current_plugin_id()
    return _permission_manager.check_domain_access(plugin_id, domain)


def _get_current_plugin_id() -> str:
    """获取当前插件ID"""
    try:
        PluginBridge = _JavaClass("com.wumin.python.PythonPluginBridge")
        return PluginBridge.getPluginId() or "__unknown__"
    except Exception:
        return "__unknown__"


# ================== 安全文件操作包装 ==================

class SecureFileOps:
    """安全的文件操作类，自动检查权限"""

    def __init__(self, plugin_id: str = None):
        self.plugin_id = plugin_id

    def _check(self, path: str, write: bool = False):
        pid = self.plugin_id or _get_current_plugin_id()
        if not _permission_manager.check_path_access(pid, path, write):
            raise PermissionError(f"无权限访问路径: {path}")

    def read(self, path: str, encoding: str = 'utf-8') -> str:
        """读取文件"""
        self._check(path, write=False)
        with open(path, 'r', encoding=encoding) as f:
            return f.read()

    def read_bytes(self, path: str) -> bytes:
        """读取二进制文件"""
        self._check(path, write=False)
        with open(path, 'rb') as f:
            return f.read()

    def write(self, path: str, content: str, encoding: str = 'utf-8') -> None:
        """写入文件"""
        self._check(path, write=True)
        with open(path, 'w', encoding=encoding) as f:
            f.write(content)

    def write_bytes(self, path: str, content: bytes) -> None:
        """写入二进制文件"""
        self._check(path, write=True)
        with open(path, 'wb') as f:
            f.write(content)

    def exists(self, path: str) -> bool:
        """检查文件是否存在"""
        self._check(path, write=False)
        return os.path.exists(path)

    def list_dir(self, path: str) -> List[str]:
        """列出目录内容"""
        self._check(path, write=False)
        return os.listdir(path)

    def delete(self, path: str) -> None:
        """删除文件"""
        self._check(path, write=True)
        os.remove(path)

    def mkdir(self, path: str) -> None:
        """创建目录"""
        self._check(path, write=True)
        os.makedirs(path, exist_ok=True)
