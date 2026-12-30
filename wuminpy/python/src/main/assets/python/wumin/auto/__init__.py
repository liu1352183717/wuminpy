from time import sleep

from .client import AccessibilityUnavailable, client, is_service_ready, require_service
from .core import (
    back,
    click,
    clickScreen,
    findAndClick,
    gesture,
    gestures,
    home,
    inputText,
    keyCode,
    longClick,
    longClickScreen,
    notifications,
    paste,
    powerDialog,
    quickSettings,
    recents,
    splitScreen,
    swipe,
)
from .device import (
    checkAccessibility,
    currentActivity,
    currentPackage,
    getDeviceSize,
    height,
    keepScreenOn,
    launch,
    launchApp,
    openAccessibilitySettings,
    takeScreenshot,
    toast,
    vibrate,
    wakeUp,
    width,
)
from .selector import (
    ActionResult,
    NodeUnavailableError,
    SnapshotPage,
    UiObject,
    UiSelector,
)
from . import events


def id(val): return UiSelector().id(val)
def text(val): return UiSelector().text(val)
def textContains(val): return UiSelector().textContains(val)
def textMatches(val): return UiSelector().textMatches(val)
def textStartsWith(val): return UiSelector().textStartsWith(val)
def textEndsWith(val): return UiSelector().textEndsWith(val)
def desc(val): return UiSelector().desc(val)
def descContains(val): return UiSelector().descContains(val)
def className(val): return UiSelector().className(val)
def classContains(val): return UiSelector().classContains(val)
def packageName(val): return UiSelector().packageName(val)
def clickable(val=True): return UiSelector().clickable(val)
def longClickable(val=True): return UiSelector().longClickable(val)
def scrollable(val=True): return UiSelector().scrollable(val)
def checkable(val=True): return UiSelector().checkable(val)
def checked(val=True): return UiSelector().checked(val)
def focusable(val=True): return UiSelector().focusable(val)
def focused(val=True): return UiSelector().focused(val)
def editable(val=True): return UiSelector().editable(val)
def enabled(val=True): return UiSelector().enabled(val)
def selected(val=True): return UiSelector().selected(val)
def depth(val): return UiSelector().depth(val)
def auto(): return require_service()
def exists(selector): return selector.exists()


def allNodes():
    """当前界面全部节点（按类名匹配所有）。"""
    return UiSelector().classContains("").find()


# ── AutoJS Pro 兼容层 ─────────────────────────────────────

from . import core as _core
from . import device as _device


def _as_selector(target):
    if isinstance(target, UiSelector):
        return target
    if isinstance(target, UiObject):
        return None
    if isinstance(target, str):
        return UiSelector().textContains(target)
    return None


def _click_target(target, delay):
    if isinstance(target, UiObject):
        return target.click(delay)
    sel = _as_selector(target)
    if sel is None:
        return False
    node = sel.findOne()
    return node.click(delay) if node else False


def click(target, y=None, delay=0):
    """click(x, y) 坐标点击；click("文字") / click(selector) 控件点击。"""
    if y is not None or isinstance(target, (int, float)):
        return _core.click(int(target), int(y), delay)
    return _click_target(target, delay)


def longClick(target, y=None, duration=1000, delay=0):
    if y is not None or isinstance(target, (int, float)):
        return _core.longClick(int(target), int(y), duration, delay)
    if isinstance(target, UiObject):
        return target.longClick(delay)
    sel = _as_selector(target)
    if sel is None:
        return False
    node = sel.findOne()
    return node.longClick(delay) if node else False


def press(x, y, duration=1000, delay=0):
    return _core.longClick(int(x), int(y), duration, delay)


def scrollUp(duration=300):
    w, h = _device.getDeviceSize()
    _core.swipe(w // 2, h // 3, w // 2, h * 2 // 3, duration)


def scrollDown(duration=300):
    w, h = _device.getDeviceSize()
    _core.swipe(w // 2, h * 2 // 3, w // 2, h // 3, duration)


def copy():
    return client.send_cmd({"action": "copy", "node_id": ""}).get("status") == "ok"


def cut():
    return client.send_cmd({"action": "cut", "node_id": ""}).get("status") == "ok"


def selectAll():
    return client.send_cmd({"action": "select_all", "node_id": ""}).get("status") == "ok"


def waitFor(timeout=3000):
    """等待无障碍服务就绪（AutoJS auto.waitFor）。"""
    import time as _time
    end = _time.time() + (timeout / 1000.0 if timeout else 3600)
    while _time.time() < end:
        if is_service_ready():
            return True
        _time.sleep(0.15)
    require_service()
    return False


def waitForPackage(package_name, timeout=5000):
    import time as _time
    end = _time.time() + timeout / 1000.0
    while _time.time() < end:
        try:
            if _device.currentPackage(fast=True) == package_name:
                return True
        except Exception:
            pass
        _time.sleep(0.1)
    return False


def waitForActivity(activity_name, timeout=5000):
    import time as _time
    end = _time.time() + timeout / 1000.0
    while _time.time() < end:
        try:
            if _device.currentActivity() == activity_name:
                return True
        except Exception:
            pass
        _time.sleep(0.1)
    return False


def setScreenMetrics(width_, height_):
    """按设计稿坐标自动缩放（AutoJS 的 setScreenMetrics）。"""
    real = _device.getDeviceSize()
    _core.SCALE["x"] = float(real[0]) / float(width_) if width_ else 1.0
    _core.SCALE["y"] = float(real[1]) / float(height_) if height_ else 1.0
def waitForSelector(selector, timeout=5000): return selector.waitFor(timeout)
def findOne(selector, timeout=0): return selector.findOne(timeout)
def find(selector): return selector.find()


def stats(reset=False):
    """返回无障碍诊断统计（客户端计数 + 服务端 get_stats，旧服务端零值兜底）。"""
    return client.get_stats(reset=reset)


def snapshot(fields=None):
    """返回快照页面上下文管理器：with auto.snapshot() as page: ..."""
    return SnapshotPage(fields=fields)


__all__ = [
    "AccessibilityUnavailable", "is_service_ready", "require_service",
    "ActionResult",
    "NodeUnavailableError",
    "stats",
    "snapshot",
    "click", "longClick", "swipe", "gesture", "gestures",
    "clickScreen", "longClickScreen",
    "home", "back", "recents", "notifications", "quickSettings", "powerDialog",
    "splitScreen", "keyCode", "inputText", "paste", "findAndClick",
    "click", "longClick", "press", "scrollUp", "scrollDown", "waitFor", "events",
    "waitForPackage", "waitForActivity", "setScreenMetrics", "copy", "cut", "selectAll",
    "id", "text", "textContains", "textMatches", "textStartsWith", "textEndsWith",
    "desc", "descContains", "className", "classContains", "packageName",
    "clickable", "longClickable", "scrollable", "checkable", "checked",
    "focusable", "focused", "editable", "enabled", "selected", "depth",
    "UiSelector", "UiObject", "launchApp", "launch", "getDeviceSize", "width", "height",
    "currentPackage", "currentActivity", "vibrate", "wakeUp", "keepScreenOn",
    "toast", "takeScreenshot", "checkAccessibility", "openAccessibilitySettings",
    "auto", "exists", "waitFor", "findOne", "find", "sleep",
]
