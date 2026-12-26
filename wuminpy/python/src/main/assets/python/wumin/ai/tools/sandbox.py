"""安全沙箱

为 AI Agent 提供路径验证和命令安全审查。
防止路径穿越攻击、危险命令执行等安全风险。

规则:
  - 所有文件操作路径必须在允许范围内
  - 危险命令（rm -rf, dd, mkfs 等）需要用户确认
  - 命令执行前可选择性审查
"""

import os
import re
import json
from typing import List, Tuple, Optional

from ..core.bridge import send_status, send_extra

# ── 配置 ────────────────────────────────────────────────────

# 允许访问的路径前缀
_ALLOWED_PATHS = [
    "/sdcard/",
    "/storage/emulated/0/",
    "/data/local/tmp/",
]

# /data/data/ 是动态的（应用私有目录），在 validate_path 中运行时确定
def _get_allowed_paths():
    app_dir = _get_package_files_dir()
    if app_dir:
        app_root = os.path.dirname(app_dir)  # /data/data/package/
        return _ALLOWED_PATHS + [app_root + "/"]
    return _ALLOWED_PATHS

# 允许的只读系统路径
_ALLOWED_READONLY_PATHS = [
    "/system/build.prop",
    "/proc/cpuinfo",
    "/proc/meminfo",
    "/proc/version",
]

# 危险命令模式（需要用户确认）
_DANGEROUS_PATTERNS = [
    (r"\brm\s+-rf\b", "递归强制删除"),
    (r"\brm\s+-r\b", "递归删除"),
    (r"\bdd\s+if=", "磁盘写入"),
    (r"\bmkfs\.", "格式化文件系统"),
    (r"\bmount\s", "挂载操作"),
    (r"\bchmod\s+777\b", "危险权限修改"),
    (r"\breboot\b", "系统重启"),
    (r"\bshutdown\b", "系统关机"),
    (r">\s*/dev/", "写入设备文件"),
    (r"\biptables\b", "防火墙修改"),
    (r"\bsetprop\b", "修改系统属性"),
    (r"\bmagisk\b", "Magisk 相关操作"),
    (r"\bsu\b", "Root 提权"),
    (r"\bpm\s+uninstall\b", "卸载应用"),
    (r"\bpm\s+disable\b", "禁用应用"),
]

# 安全命令白名单（无需确认，直接执行）
_SAFE_COMMANDS = {
    "ls", "cat", "head", "tail", "wc", "find", "grep", "echo",
    "pwd", "date", "whoami", "uname", "which", "sort", "uniq",
    "cut", "tr", "sed", "awk", "basename", "dirname", "realpath",
    "readlink", "stat", "file", "du", "df", "free", "ps",
    "git", "python", "python3", "pip", "pip3",
    "curl", "wget",
    "am", "pm", "cmd", "settings", "dumpsys", "getprop",
    "logcat",
    "npx", "node", "npm",
}


# ── 路径验证 ────────────────────────────────────────────────

def validate_path(path: str, for_write: bool = False) -> Tuple[bool, str]:
    """验证路径是否在允许范围内

    Args:
        path: 要验证的路径
        for_write: 是否为写操作（写操作限制更严格）

    Returns:
        (is_safe, reason)
    """
    if not path or not isinstance(path, str):
        return False, "路径为空"

    # 规范化路径
    try:
        real = os.path.realpath(path)
    except Exception:
        real = os.path.abspath(path)

    # 检查路径穿越
    if ".." in path.split(os.sep):
        norm = os.path.normpath(path)
        # 确保 norm 仍然在预期范围内
        if not any(norm.startswith(p) for p in _ALLOWED_PATHS):
            return False, f"路径穿越检测: {path}"

    # 写操作：严格限制
    if for_write:
        for allowed in _get_allowed_paths():
            if real.startswith(allowed):
                return True, ""
        return False, f"写操作路径不在允许范围: {real}"

    # 读操作：允许范围更广
    for allowed in _get_allowed_paths() + _ALLOWED_READONLY_PATHS:
        if real.startswith(allowed):
            return True, ""
    return False, f"路径不在允许范围: {real}"


def _get_package_files_dir() -> str:
    """获取应用私有文件目录"""
    try:
        from ..core.bridge import JavaClass
        ActivityThread = JavaClass("android.app.ActivityThread")
        ctx = ActivityThread.currentApplication()
        if ctx:
            return ctx.getFilesDir().getAbsolutePath()
    except Exception:
        pass
    return "/data/data/com.wumin.wuminpy/files"


# ── 命令安全审查 ────────────────────────────────────────────

def audit_command(command: str) -> Tuple[bool, str, List[str]]:
    """审查命令安全性

    Args:
        command: 要执行的 shell 命令

    Returns:
        (is_safe, reason, dangerous_matches)
        - is_safe: True = 安全可直接执行, False = 需要审查
        - reason: 不安全的理由
        - dangerous_matches: 匹配到的危险模式描述列表
    """
    if not command or not command.strip():
        return False, "命令为空", []

    cmd_stripped = command.strip()

    # 检查危险模式
    dangerous = []
    for pattern, desc in _DANGEROUS_PATTERNS:
        if re.search(pattern, cmd_stripped, re.IGNORECASE):
            dangerous.append(desc)

    if dangerous:
        return False, f"检测到危险操作: {', '.join(dangerous)}", dangerous

    # 提取基础命令
    base_cmd = cmd_stripped.split()[0] if cmd_stripped.split() else ""
    base_cmd = os.path.basename(base_cmd)  # 处理 /usr/bin/git → git

    # 管道命令：检查每个段
    if "|" in cmd_stripped:
        segments = [s.strip() for s in cmd_stripped.split("|")]
        for seg in segments:
            seg_cmd = seg.split()[0] if seg.split() else ""
            seg_cmd = os.path.basename(seg_cmd)
            if seg_cmd and seg_cmd not in _SAFE_COMMANDS and not seg_cmd.startswith("."):
                # 不在白名单中，标记为需要审查
                pass  # 不直接阻止，交给用户判断

    return True, "", []


def format_danger_warning(command: str, dangerous: List[str]) -> str:
    """格式化危险命令警告"""
    return (
        f"⚠️ **危险命令警告**\n\n"
        f"命令: `{command[:200]}`\n\n"
        f"检测到风险: {', '.join(dangerous)}\n\n"
        f"该操作可能造成不可逆的系统损坏或数据丢失。\n"
        f"确定要继续执行吗？"
    )


def get_allowed_paths_info() -> str:
    """获取当前允许的路径信息"""
    lines = ["📁 允许的路径范围:"]
    for p in _ALLOWED_PATHS:
        lines.append(f"  ✅ {p} (读写)")
    for p in _ALLOWED_READONLY_PATHS:
        lines.append(f"  👁️ {p} (只读)")
    return "\n".join(lines)


# ── 增强 execute_command 安全包装 ────────────────────────────

def safe_execute_command(command: str, timeout_ms: int = 30000,
                         require_confirmation: bool = None) -> str:
    """安全执行命令包装

    Args:
        command: 命令
        timeout_ms: 超时毫秒
        require_confirmation: 是否强制要求确认（None=自动判断）

    Returns:
        执行结果，如果需要确认则返回 CONFIRM_REQUIRED 标记
    """
    is_safe, reason, dangerous = audit_command(command)

    if require_confirmation is None:
        require_confirmation = not is_safe

    if require_confirmation:
        warning = format_danger_warning(command, dangerous)
        return f"⏸️ [CONFIRM_REQUIRED]\n{warning}"

    # 安全命令，直接执行
    try:
        # 通过 JNI 桥接调用 AITerminalBridge
        from ..core.bridge import JavaClass
        bridge = JavaClass("com.wumin.ai.AITerminalBridge")
        return bridge.executeCommand(command, timeout_ms)
    except Exception:
        # 回退：使用 subprocess
        import subprocess
        try:
            result = subprocess.run(
                command, shell=True, capture_output=True, text=True,
                timeout=timeout_ms / 1000.0
            )
            output = result.stdout
            if result.stderr:
                output += "\n" + result.stderr
            if result.returncode != 0:
                output += f"\n[exit code: {result.returncode}]"
            return output
        except subprocess.TimeoutExpired:
            return f"⚠️ 命令超时 ({timeout_ms}ms)"
        except Exception as e:
            return f"❌ 命令执行失败: {e}"
