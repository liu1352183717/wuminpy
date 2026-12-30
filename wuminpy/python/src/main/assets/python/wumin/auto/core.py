from .client import client

# 坐标缩放（setScreenMetrics 后按比例换算）
SCALE = {"x": 1.0, "y": 1.0}


def _sx(v):
    return int(round(float(v) * SCALE["x"]))


def _sy(v):
    return int(round(float(v) * SCALE["y"]))


# ── 坐标手势 ──────────────────────────────────────────────

def _ok(res):
    return isinstance(res, dict) and res.get("status") == "ok"


def click(x, y, delay=0):
    res = client.send_cmd({"action": "gesture_click", "x": _sx(x), "y": _sy(y)})
    client.delay(delay)
    return _ok(res)

def longClick(x, y, duration=1000, delay=0):
    res = client.send_cmd({"action": "gesture_long_press", "x": _sx(x), "y": _sy(y), "duration": int(duration)})
    client.delay(delay)
    return _ok(res)

def swipe(x1, y1, x2, y2, duration=500, delay=0):
    res = client.send_cmd({"action": "gesture_swipe", "x1": _sx(x1), "y1": _sy(y1), "x2": _sx(x2), "y2": _sy(y2), "duration": int(duration)})
    client.delay(delay)
    return _ok(res)

def gesture(*points, duration=1000, delay=0):
    """自定义手势：gesture((100,200), (300,400), (500,600))"""
    pts = [{"x": _sx(p[0]), "y": _sy(p[1])} for p in points]
    res = client.send_cmd({"action": "gesture_custom", "points": pts, "duration": int(duration)})
    client.delay(delay)
    return _ok(res)

def gestures(strokes, delay=0):
    """多指手势：gestures([{'path':[(x1,y1),(x2,y2)],'duration':300,'start_time':0}, ...])"""
    res = client.send_cmd({"action": "gesture_advanced", "strokes": strokes})
    client.delay(delay)
    return _ok(res)

# 不经过 setScreenMetrics 缩放的原始屏幕坐标手势（节点 clickCenter 用）
def clickScreen(x, y, delay=0):
    res = client.send_cmd({"action": "gesture_click",
                           "x": int(round(float(x))), "y": int(round(float(y)))})
    client.delay(delay)
    return _ok(res)

def longClickScreen(x, y, duration=1000, delay=0):
    res = client.send_cmd({"action": "gesture_long_press",
                           "x": int(round(float(x))), "y": int(round(float(y))),
                           "duration": int(duration)})
    client.delay(delay)
    return _ok(res)

# ── 全局操作 ──────────────────────────────────────────────

def home(): client.send_cmd({"action": "global_action", "code": 2})
def back(): client.send_cmd({"action": "global_action", "code": 1})
def recents(): client.send_cmd({"action": "global_action", "code": 3})
def notifications(): client.send_cmd({"action": "global_action", "code": 4})
def quickSettings(): client.send_cmd({"action": "global_action", "code": 5})
def powerDialog(): client.send_cmd({"action": "global_action", "code": 6})
def splitScreen(): client.send_cmd({"action": "global_action", "code": 7})

def keyCode(code, delay=0):
    """发送按键事件。常用：3=HOME, 4=BACK, 187=任务键, 82=通知栏。
    音量键（24/25）在 Android 16 上无法注入（系统限制 INJECT_EVENTS）。"""
    res = client.send_cmd({"action": "key_code", "code": int(code)})
    client.delay(delay)
    return res.get("status") == "ok"

# ── 文本输入 ──────────────────────────────────────────────

def inputText(text, delay=0):
    """在当前焦点输入框中输入文本"""
    res = client.send_cmd({"action": "input_text", "text": str(text)})
    client.delay(delay)
    return res.get("status") == "ok"

def paste(delay=0):
    """在当前焦点输入框中粘贴剪贴板内容"""
    res = client.send_cmd({"action": "paste", "node_id": ""})
    client.delay(delay)
    return res.get("status") == "ok"

# ── 文本查找点击 ──────────────────────────────────────────

def findAndClick(text, delay=0):
    """查找包含指定文本的节点并点击"""
    res = client.send_cmd({"action": "find_and_click", "text": str(text)})
    client.delay(delay)
    return res.get("status") == "ok"
