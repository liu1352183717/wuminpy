from .client import client

def launchApp(package_name, delay=2000):
    """通过包名启动应用"""
    res = client.send_cmd({"action": "launch_app", "package_name": package_name})
    client.delay(delay)
    return res.get("status") == "ok"

def launch(package_name, delay=2000):
    """launchApp 别名"""
    return launchApp(package_name, delay)

def getDeviceSize():
    """获取屏幕分辨率 (width, height)"""
    res = client.send_cmd({"action": "get_device_size"})
    return res.get("width", 1080), res.get("height", 1920)

def width():
    return getDeviceSize()[0]

def height():
    return getDeviceSize()[1]

def currentPackage(fast=False):
    """获取当前前台应用包名。fast=False 时会遍历窗口树获取准确结果，fast=True 则更快但可能不准确"""
    res = client.send_cmd({"action": "current_package", "fast": bool(fast)})
    return res.get("package", "")

def currentActivity():
    """获取当前前台 Activity（需要 dumpsys 权限）"""
    try:
        import subprocess
        out = subprocess.check_output(["dumpsys", "activity", "activities"], timeout=3).decode()
        # 输出格式: mResumedActivity: ActivityRecord{xxx u0 com.example/.MainActivity t123}
        for line in out.splitlines():
            if "mResumedActivity" not in line:
                continue
            for p in line.strip().split():
                if '/' in p and p.startswith('com.'):
                    return p
            return line.strip()
        return ""
    except Exception:
        return ""

def vibrate(duration=500):
    """设备震动 duration 毫秒"""
    client.send_cmd({"action": "vibrate", "duration": int(duration)})

def wakeUp():
    """唤醒设备屏幕"""
    client.send_cmd({"action": "wake_up"})

def keepScreenOn(on=True):
    """保持屏幕常亮或取消"""
    res = client.send_cmd({"action": "keep_screen_on", "on": bool(on)})
    return res.get("status") == "ok"

def toast(message, long=False):
    """显示 Toast 消息"""
    from wumin.util.android import toast as _toast
    _toast(message, long=long)

def takeScreenshot(save_path=None):
    """截屏并保存到指定路径。如果 save_path 为 None，自动生成路径。返回文件路径"""
    if save_path is None:
        save_path = "/sdcard/screenshot_" + str(int(__import__('time').time() * 1000)) + ".png"
    res = client.send_cmd({"action": "take_screenshot", "save_path": save_path})
    if res.get("status") == "ok":
        return save_path
    return None

def checkAccessibility():
    """Return service status details for the accessibility backend."""
    return client.send_cmd({"action": "check_accessibility"})

def openAccessibilitySettings():
    """Open Android accessibility settings."""
    res = client.send_cmd({"action": "open_accessibility_settings"})
    return res.get("status") == "ok"
