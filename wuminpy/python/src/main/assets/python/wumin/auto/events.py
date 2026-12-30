# -*- coding: utf-8 -*-
"""无障碍事件监听（AutoJS 的 events.on 对应实现）。

通过后台线程轮询服务端事件缓冲实现，回调在轮询线程执行。
"""

import threading
import time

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
_epoch = 0
_EVENTS_WAIT_MS = 900
_EVENTS_TIMEOUT_MARGIN = 2.0
_LEGACY_IDLE_SLEEP = 0.12


def _ensure_thread():
    global _thread, _client, _stop_event, _exit_unregister, _epoch
    with _lock:
        if _thread is not None and _thread.is_alive():
            return
        _resources._check_open()
        event = threading.Event()
        client = IpcClient()
        epoch = _epoch + 1
        _epoch = epoch
        thread = threading.Thread(
            target=_loop, args=(epoch, event, client), name="wumin-auto-events", daemon=True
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


def _shutdown_thread(clear_listeners=False, only_if_idle=False):
    global _thread, _client, _stop_event, _exit_unregister, _epoch
    with _lock:
        if only_if_idle and any(_listeners.values()):
            return
        event = _stop_event
        client = _client
        thread = _thread
        unregister = _exit_unregister
        _epoch += 1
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
            client.interrupt()
        except Exception:
            pass
        try:
            client.close()
        except Exception:
            pass
    if thread is not None and thread is not threading.current_thread():
        thread.join(timeout=2.0)
    if client is not None:
        try:
            client.close()
        except Exception:
            pass
    if unregister is not None:
        try:
            unregister()
        except Exception:
            pass


def _is_active(epoch, stop_event):
    """当前线程代际是否仍有效且未收到停止信号。"""
    if stop_event.is_set():
        return False
    with _lock:
        return epoch == _epoch


def _dispatch(name, event, epoch=None):
    with _lock:
        if epoch is not None and epoch != _epoch:
            return
        callbacks = list(_listeners.get(name, []))
        if name != "accessibility_event":
            callbacks += list(_listeners.get("accessibility_event", []))
    for cb in callbacks:
        try:
            cb(event)
        except Exception as e:
            print("wumin.auto events callback error:", e)


def _advance_seq(seq, events, last):
    """推进已消费序号，保证只增不减；有事件时按事件自身 seq 推进避免跳过突发剩余项。"""
    next_seq = seq
    last_event_seq = None
    for ev in events or []:
        try:
            ev_seq = int(ev.get("seq"))
        except (TypeError, ValueError, AttributeError):
            continue
        if last_event_seq is None or ev_seq > last_event_seq:
            last_event_seq = ev_seq
    if last_event_seq is not None:
        if last_event_seq > next_seq:
            next_seq = last_event_seq
        return next_seq
    # 没有可用的逐事件 seq（空批次或旧格式）时，用响应的 last 兜底。
    try:
        resp_last = int(last)
    except (TypeError, ValueError):
        resp_last = seq
    if resp_last > next_seq:
        next_seq = resp_last
    return next_seq


def _loop(epoch, stop_event, client):
    first = True
    try:
        while _is_active(epoch, stop_event):
            wait_ms = 0 if first else _EVENTS_WAIT_MS
            with _lock:
                if not _is_active(epoch, stop_event):
                    break
                since = _state["seq"]
            started = time.monotonic()
            try:
                # 建连前、建连后（发送前）都检查停止/换代，避免停止与建连竞态留下阻塞 socket。
                if not _is_active(epoch, stop_event):
                    break
                client.connect()
                if not _is_active(epoch, stop_event):
                    break
                if stop_event.is_set():
                    break
                res = client.send_cmd(
                    {"action": "get_events", "since": since, "limit": 100, "wait_ms": wait_ms},
                    timeout=wait_ms / 1000.0 + _EVENTS_TIMEOUT_MARGIN)
                elapsed = time.monotonic() - started
                if not _is_active(epoch, stop_event):
                    break
                events = res.get("events") or []
                last = res.get("last")
                if first:
                    # 首次只对齐序号，不重放历史事件
                    with _lock:
                        if not _is_active(epoch, stop_event):
                            break
                        try:
                            aligned = int(last) if last is not None else _state["seq"]
                        except (TypeError, ValueError):
                            aligned = _state["seq"]
                        if aligned > _state["seq"]:
                            _state["seq"] = aligned
                    first = False
                    continue
                next_seq = _advance_seq(since, events, last)
                with _lock:
                    if not _is_active(epoch, stop_event):
                        break
                    _state["seq"] = max(_state["seq"], next_seq)
                for ev in events:
                    if not _is_active(epoch, stop_event):
                        break
                    if ev.get("k") == "key":
                        _dispatch("key", ev, epoch)
                    else:
                        name = _TYPE_NAMES.get(int(ev.get("type", 0)), "accessibility_event")
                        _dispatch(name, ev, epoch)
                if not _is_active(epoch, stop_event):
                    break
                # 旧服务端不认识 wait_ms 会立即返回空事件：短暂退避，避免忙等打满 IPC。
                if not events and elapsed < (wait_ms / 1000.0) * 0.5:
                    stop_event.wait(_LEGACY_IDLE_SLEEP)
            except Exception:
                if _is_active(epoch, stop_event):
                    stop_event.wait(0.5)
    finally:
        try:
            client.close()
        except Exception:
            pass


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
        listeners = _listeners.get(name)
        if listeners is not None:
            if callback is None:
                _listeners.pop(name, None)
            else:
                try:
                    listeners.remove(callback)
                except ValueError:
                    pass
                if not listeners:
                    _listeners.pop(name, None)
    # 必须在锁外清理；轮询线程内触发时 _shutdown_thread 会跳过自我 join。
    _shutdown_thread(only_if_idle=True)


def removeAllListeners(name=None):
    with _lock:
        if name is None:
            _listeners.clear()
        else:
            _listeners.pop(name, None)
    _shutdown_thread(only_if_idle=True)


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
