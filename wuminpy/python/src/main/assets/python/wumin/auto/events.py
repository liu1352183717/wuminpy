# -*- coding: utf-8 -*-
"""无障碍事件监听（AutoJS 的 events.on 对应实现）。

通过后台线程轮询服务端事件缓冲实现，回调在轮询线程执行。
"""

import threading

from wumin.util import resources as _resources

from .client import IpcClient

# AccessibilityEvent 类型 → 事件名
_TYPE_NAMES = {
    1: "click",
    2: "long_click",
    4: "view_focused",
    8: "view_selected",
    16: "text_changed",
    32: "window_state_changed",
    64: "notification",
    2048: "text_changed",
    4096: "scroll",
    8192: "window_content_changed",
}

_listeners = {}
_lock = threading.RLock()
_thread = None
_client = None
_stop_event = None
_exit_unregister = None
_state = {"seq": 0, "running": False}


def _ensure_thread():
    global _thread, _client, _stop_event, _exit_unregister
    with _lock:
        if _thread is not None and _thread.is_alive():
            return
        _resources._check_open()
        event = threading.Event()
        client = IpcClient()
        thread = threading.Thread(
            target=_loop, args=(event, client), name="wumin-auto-events", daemon=True
        )
        unregister = _resources._auto_kind("worker", _shutdown_thread, True)
        try:
            thread.start()
        except BaseException:
            event.set()
            unregister()
            client.close()
            raise
        _client, _stop_event, _thread = client, event, thread
        _exit_unregister = unregister
        _state["running"] = True


def _shutdown_thread(clear_listeners=False):
    global _thread, _client, _stop_event, _exit_unregister
    with _lock:
        event = _stop_event
        client = _client
        thread = _thread
        unregister = _exit_unregister
        _stop_event = None
        _client = None
        _thread = None
        _exit_unregister = None
        _state["running"] = False
        if clear_listeners:
            _listeners.clear()
    if event is not None:
        event.set()
    if client is not None:
        try:
            client.close()
        except Exception:
            pass
    if thread is not None and thread is not threading.current_thread():
        thread.join(timeout=2.0)
    if unregister is not None:
        try:
            unregister()
        except Exception:
            pass


def _dispatch(name, event):
    with _lock:
        callbacks = list(_listeners.get(name, []))
        if name != "accessibility_event":
            callbacks += list(_listeners.get("accessibility_event", []))
    for cb in callbacks:
        try:
            cb(event)
        except Exception as e:
            print("wumin.auto events callback error:", e)


def _loop(stop_event, client):
    first = True
    while not stop_event.is_set():
        try:
            client.connect()
            sock = client.sock
            if sock is not None:
                try:
                    sock.settimeout(2.0)
                except Exception:
                    pass
            res = client.send_cmd({"action": "get_events", "since": _state["seq"], "limit": 100})
            if stop_event.is_set():
                break
            _state["seq"] = int(res.get("last") or _state["seq"])
            if first:
                # 首次只对齐序号，不重放历史事件
                first = False
                stop_event.wait(0.12)
                continue
            for ev in res.get("events") or []:
                if stop_event.is_set():
                    break
                if ev.get("k") == "key":
                    _dispatch("key", ev)
                else:
                    name = _TYPE_NAMES.get(int(ev.get("type", 0)), "accessibility_event")
                    _dispatch(name, ev)
        except Exception:
            stop_event.wait(0.5)
        stop_event.wait(0.12)


def on(name, callback):
    with _lock:
        _resources._check_open()
        _ensure_thread()
        _listeners.setdefault(name, []).append(callback)
    return callback


def once(name, callback):
    def wrapper(event):
        off(name, wrapper)
        callback(event)

    return on(name, wrapper)


def off(name, callback=None):
    with _lock:
        if name not in _listeners:
            return
        if callback is None:
            _listeners.pop(name, None)
        else:
            try:
                _listeners[name].remove(callback)
            except ValueError:
                pass


def removeAllListeners(name=None):
    with _lock:
        if name is None:
            _listeners.clear()
        else:
            _listeners.pop(name, None)


def getEventCount(name):
    with _lock:
        return len(_listeners.get(name, []))


def stop():
    _shutdown_thread()


def onKeyDown(callback):
    """物理按键按下（过滤 ACTION_UP）。"""
    def wrapper(event):
        if int(event.get("action", 1)) == 0:
            callback(event)

    return on("key", wrapper)


def onKeyUp(callback):
    def wrapper(event):
        if int(event.get("action", 0)) == 1:
            callback(event)

    return on("key", wrapper)
