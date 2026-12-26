"""Shizuku 权限与 shell 执行（需要安装并激活 Shizuku / Sui）。

示例：
    from wumin.util import shizuku
    if shizuku.installed():
        if not shizuku.has_permission():
            shizuku.open_manager()
        elif shizuku.is_pre_v11():
            print(shizuku.run_command("id"))
"""

from __future__ import annotations

from wumin.bridge import JavaClass

ShizukuApi = JavaClass("com.wumin.core.ShizukuApi")


def installed() -> bool:
    """设备是否安装了 Shizuku（或 Sui）。"""
    return bool(ShizukuApi.isInstalled())


def available() -> bool:
    """Shizuku 服务是否已运行且 binder 可达。"""
    return bool(ShizukuApi.isAvailable())


def is_pre_v11() -> bool:
    """是否为 v11 之前的旧版 Shizuku。"""
    return bool(ShizukuApi.isPreV11())


def has_permission() -> bool:
    return bool(ShizukuApi.hasPermission())


def should_show_request_permission_rationale() -> bool:
    return bool(ShizukuApi.shouldShowRequestPermissionRationale())


def request_permission() -> bool:
    """弹出 Shizuku 授权弹窗（结果异步返回，可用 has_permission 查询）。"""
    return bool(ShizukuApi.requestPermission())


def version() -> int:
    return int(ShizukuApi.getVersion())


def uid() -> int:
    return int(ShizukuApi.getUid())


def ready() -> bool:
    """已安装、服务运行且已授权。"""
    return bool(ShizukuApi.isReady())


def open_manager() -> bool:
    """打开 Shizuku 管理器。"""
    return bool(ShizukuApi.openManager())


def run_command(command: str, timeout: int = 30) -> str:
    """在 Shizuku UserService（shell 身份）中执行命令。

    返回 stdout；超时/非零退出/输出过大（>256KiB）会抛出异常。
    需要在后台线程（脚本线程）调用，不能阻塞主线程。
    """
    return str(ShizukuApi.runCommand(str(command), int(timeout)))


def shell(command: str, timeout: int = 30) -> str:
    """run_command 的别名。"""
    return run_command(command, timeout)
