"""系统事件订阅（屏幕/充电/网络/通知/前台应用/触发器）。"""

from __future__ import annotations

import json

from wumin.bridge import JavaClass

EventCenter = JavaClass("com.wumin.automation.EventCenter")


def _loads(value):
    if value is None:
        return None
    text = str(value.toString()) if hasattr(value, "toString") else str(value)
    if not text or text == "null":
        return None
    return json.loads(text)


def recent(limit: int = 20, type: str | None = None) -> list:
    """最近事件（时间正序）。"""
    arr = EventCenter.recent(type or "", int(limit))
    return _loads(arr) or []


def wait(type: str | None = None, timeout: float = 5.0, since_seq: int = 0):
    """等下一个事件；超时返回 None。type 省略表示任意事件。

    since_seq=0 时返回缓冲里最近一条（适合“发完再看”）；
    传入 events.seq() 则只等更新的新事件。
    """
    event = EventCenter.waitFor(type or "", int(max(0.0, timeout) * 1000), int(since_seq))
    return _loads(event)


def seq() -> int:
    """当前事件序号，可用于判断有没有新事件。"""
    return int(EventCenter.currentSeq())
