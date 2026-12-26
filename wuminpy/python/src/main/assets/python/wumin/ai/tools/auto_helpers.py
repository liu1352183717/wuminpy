"""手机自动化操作封装

将 wumin.auto 的能力封装为 AI 工具可调用的函数。
每个函数对应 builtin/ 中的一个 JSON 工具定义。

check_accessibility / open_accessibility_settings 两个函数
通过 wumin.bridge 直接调用 Android API，不依赖 wumin.auto socket，
可在无障碍服务未运行时正常工作。
"""

import os
import json

# wumin.auto 依赖无障碍服务 socket，可能不可用
try:
    import wumin.auto as auto
    _AUTO_AVAILABLE = True
except Exception:
    _AUTO_AVAILABLE = False
    auto = None


def _ensure_auto():
    """确保 wumin.auto 模块已加载，否则抛出友好提示"""
    if not _AUTO_AVAILABLE:
        raise RuntimeError("wumin.auto 模块不可用，无障碍服务可能未运行")


def _safe_import():
    """验证 wumin.auto 底层连接可用"""
    if not _AUTO_AVAILABLE:
        return False
    try:
        auto.device.width()
        return True
    except Exception:
        return False


# ── 屏幕信息 ────────────────────────────────────────────────────

def screenshot(**kwargs) -> str:
    """截屏，返回文件路径"""
    path = auto.takeScreenshot()
    if path:
        w, h = auto.getDeviceSize()
        return f"✅ 截图已保存: {path}\n屏幕分辨率: {w}x{h}"
    return "❌ 截图失败，请检查无障碍服务是否开启"


def dump_screen(max_depth: int = 10, max_nodes: int = 60, **kwargs) -> str:
    """获取 UI 层级树文本描述（仅含可交互节点，已过滤不可见元素）"""
    try:
        from wumin.auto.client import client
        res = client.send_cmd({
            "action": "dump_ai_context",
            "max_depth": int(max_depth),
            "max_nodes": int(max_nodes),
        })
        if res.get("status") == "ok":
            tree_text = res.get("context_text", res.get("data", str(res)))
            w, h = auto.getDeviceSize()
            header = f"屏幕: {w}x{h} | 当前应用: {auto.currentPackage()}\n--- 可交互节点 (已过滤不可见/系统窗口) ---\n"
            # Let the Agent's truncation (8000 chars) handle the real cap
            return header + str(tree_text)
        return f"❌ 获取 UI 信息失败: {res}"
    except Exception as e:
        return f"❌ dump_screen 失败: {e}"


def current_app_info(**kwargs) -> str:
    """当前前台应用"""
    pkg = auto.currentPackage()
    activity = auto.currentActivity()
    w, h = auto.getDeviceSize()
    lines = [
        f"当前应用包名: {pkg}",
        f"当前 Activity: {activity or '(无权限获取)'}",
        f"屏幕分辨率: {w}x{h}",
    ]
    return "\n".join(lines)


# ── 手势操作 ────────────────────────────────────────────────────

def click_at(x: int, y: int, **kwargs) -> str:
    auto.click(int(x), int(y))
    return f"✅ 已点击 ({x}, {y})"


def long_click_at(x: int, y: int, duration: int = 1000, **kwargs) -> str:
    auto.longClick(int(x), int(y), duration=int(duration))
    return f"✅ 已长按 ({x}, {y})，持续 {duration}ms"


def swipe_screen(x1: int, y1: int, x2: int, y2: int, duration: int = 300, **kwargs) -> str:
    auto.swipe(int(x1), int(y1), int(x2), int(y2), duration=int(duration))
    direction = "上" if y1 > y2 else "下" if y1 < y2 else "左" if x1 > x2 else "右"
    return f"✅ 已向{direction}滑动: ({x1},{y1}) → ({x2},{y2})"


def scroll_screen(direction: str, **kwargs) -> str:
    w, h = auto.getDeviceSize()
    mid_x = w // 2
    mid_y = h // 2
    dist = h // 3

    if direction == "up":
        auto.swipe(mid_x, mid_y + dist // 2, mid_x, mid_y - dist // 2, duration=300)
    elif direction == "down":
        auto.swipe(mid_x, mid_y - dist // 2, mid_x, mid_y + dist // 2, duration=300)
    elif direction == "left":
        auto.swipe(mid_x + dist // 2, mid_y, mid_x - dist // 2, mid_y, duration=300)
    elif direction == "right":
        auto.swipe(mid_x - dist // 2, mid_y, mid_x + dist // 2, mid_y, duration=300)
    else:
        return f"❌ 不支持的滚动方向: {direction}"

    return f"✅ 已向{direction}滚动屏幕"


# ── 文本输入 ────────────────────────────────────────────────────

def type_text(text: str, **kwargs) -> str:
    ok = auto.inputText(str(text))
    return f"✅ 已输入文字: {text[:50]}" if ok else f"❌ 输入失败"


def find_and_click_text(text: str, **kwargs) -> str:
    ok = auto.findAndClick(str(text))
    return f"✅ 已点击包含 '{text}' 的元素" if ok else f"❌ 未找到包含 '{text}' 的可点击元素"


# ── 按键操作 ────────────────────────────────────────────────────

_KEY_MAP = {
    "back":      (lambda: auto.back(), "返回"),
    "home":      (lambda: auto.home(), "桌面"),
    "recents":   (lambda: auto.recents(), "最近任务"),
    "notifications": (lambda: auto.notifications(), "通知栏"),
    "quick_settings": (lambda: auto.quickSettings(), "快捷设置"),
    "power":     (lambda: auto.powerDialog(), "电源菜单"),
    "enter":     (lambda: auto.keyCode(66), "确认键"),
    "delete":    (lambda: auto.keyCode(67), "删除键"),
}


def press_key(key_name: str, **kwargs) -> str:
    entry = _KEY_MAP.get(key_name)
    if not entry:
        return f"❌ 未知按键: {key_name}，可用: {', '.join(_KEY_MAP.keys())}"
    action, label = entry
    try:
        action()
        return f"✅ 已按下 {label}"
    except Exception as e:
        return f"❌ 按键 {label} 失败: {e}"


# ── 应用启动 ────────────────────────────────────────────────────

def launch_app(package_name: str, **kwargs) -> str:
    ok = auto.launchApp(str(package_name))
    return f"✅ 已启动应用: {package_name}" if ok else f"❌ 启动应用失败: {package_name}"


# ── 无障碍服务状态 ────────────────────────────────────────────────

def check_accessibility(**kwargs) -> str:
    """检查无障碍服务是否已在系统设置中开启（通过 Java bridge，不依赖 wumin.auto socket）"""
    try:
        from ..core.bridge import JavaClass
        SettingsSecure = JavaClass("android.provider.Settings$Secure")
        ActivityThread = JavaClass("android.app.ActivityThread")
        ctx = ActivityThread.currentApplication()
        if ctx is None:
            return "❌ 无法获取应用上下文"
        enabled = SettingsSecure.getString(
            ctx.getContentResolver(),
            "enabled_accessibility_services",
        )
        if enabled and "pythonaccessibilityservice" in enabled.lower():
            return "✅ 无障碍服务已开启"
        else:
            return "❌ 无障碍服务未开启，请先开启后再使用手机操作功能"
    except Exception as e:
        return f"❌ 检查无障碍状态失败: {e}"


def open_accessibility_settings(**kwargs) -> str:
    """打开系统无障碍设置页面，引导用户手动开启（通过 Java bridge）"""
    try:
        from ..core.bridge import JavaClass
        Intent = JavaClass("android.content.Intent")
        ActivityThread = JavaClass("android.app.ActivityThread")
        ctx = ActivityThread.currentApplication()
        if ctx is None:
            return "❌ 无法获取应用上下文"
        intent = Intent("android.settings.ACCESSIBILITY_SETTINGS")
        intent.addFlags(0x10000000)  # FLAG_ACTIVITY_NEW_TASK
        ctx.startActivity(intent)
        return "✅ 已打开无障碍设置页面，请在列表中找到本应用并开启无障碍服务"
    except Exception as e:
        return f"❌ 打开无障碍设置失败: {e}"
