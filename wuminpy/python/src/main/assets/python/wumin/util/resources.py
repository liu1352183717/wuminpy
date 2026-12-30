"""脚本、UI 页面和 AI 服务的资源清理。常驻会话以整个会话为单位。"""

import threading
import weakref

from wumin.runtime import current_task_id

__all__ = ["on_exit", "manage"]


# The interpreter may already have imported this module before a task starts,
# or may run another virtual UI after the previous task's teardown.
_task_id = current_task_id()
_lock = threading.RLock()
_closing = False
_callbacks = {}
_buffers = weakref.WeakSet()
_by_kind = {}
_registered = _revoked = _executed = _failures = 0


def _counts(task_id):
    # GIL-held reads only. Diagnostics must not wait behind an exit callback.
    if task_id != _task_id:
        return (0,) * 9
    return (len(_callbacks), len(_buffers), _by_kind.get("receiver", 0),
            _by_kind.get("transport", 0), _by_kind.get("worker", 0),
            _registered, _revoked, _executed, _failures)


def _take(token):
    pending = _callbacks.pop(token, None)
    if pending is not None:
        kind, callback, args, kwargs = pending
        _by_kind[kind] -= 1
        return callback, args, kwargs
    return None


def _open_owner():
    """Called under _lock. Only a fresh runtime owner can reopen a finished registry."""
    global _task_id, _closing, _registered, _revoked, _executed, _failures
    owner = current_task_id()
    if owner and owner != _task_id:
        if _callbacks or _buffers:
            raise RuntimeError("previous task still owns resources")
        _task_id, _closing = owner, False
        _by_kind.clear()
        _registered = _revoked = _executed = _failures = 0
    if _closing:
        raise RuntimeError("script task is closing")
    return owner


def on_exit(callback, /, *args, **kwargs):
    """登记退出时执行的同步操作，返回撤销登记的函数。按登记逆序执行。"""
    return _register("user", callback, args, kwargs)


def _register(kind, callback, args, kwargs):
    global _registered
    if not callable(callback):
        raise TypeError("callback must be callable")
    token = object()
    with _lock:
        if not _open_owner():
            raise RuntimeError("no active script task")
        _callbacks[token] = (kind, callback, args, kwargs)
        _by_kind[kind] = _by_kind.get(kind, 0) + 1
        _registered += 1

    def unregister():
        global _revoked
        with _lock:
            if _take(token) is None:
                return False
            _revoked += 1
            return True

    return unregister


def _check_open():
    """可在创建昂贵资源前预检。登记时仍要在锁内复查。"""
    with _lock:
        _open_owner()


def _auto(callback, /, *args, **kwargs):
    """独立运行时允许不登记。受管任务开始收尾后，调用方须回滚已创建的资源。"""
    return _auto_kind("other", callback, *args, **kwargs)


def _auto_kind(kind, callback, /, *args, **kwargs):
    with _lock:
        if _open_owner():
            return _register(kind, callback, args, kwargs)
        if not callable(callback):
            raise TypeError("callback must be callable")
        return lambda: False  # 每次登记有独立身份，供 UI 识别迟到的投递


def manage(resource):
    """托管有 close() 方法的资源，例如文件和 socket，返回资源本身。"""
    on_exit(resource.close)
    return resource


def _track_buffer(buffer):
    # 不通过绑定方法强持有逐帧创建的缓冲区，正常离开作用域时仍可立即回收。
    with _lock:
        if _open_owner():
            _buffers.add(buffer)


def _untrack_buffer(buffer):
    with _lock:
        _buffers.discard(buffer)


def _run(callback, args=(), kwargs=None):
    global _failures
    try:
        callback(*args, **(kwargs or {}))
    except BaseException:
        _failures += 1
        # 包括 SystemExit，单个清理操作不能让后续资源失去回收机会。
        try:
            import traceback
            traceback.print_exc()
        except BaseException:
            pass


def _finish_task(task_id):
    global _closing, _executed
    with _lock:
        if not _task_id or task_id != _task_id or _closing:
            return
        _closing = True
        # 逐个认领清理项，允许较早执行的回调撤销尚未执行的登记。
        tokens = list(reversed(_callbacks))
        buffers = list(_buffers)
        _buffers.clear()
    # 用户代码可等待工作线程退出，不能在持锁期间调用。
    for token in tokens:
        with _lock:
            pending = _take(token)
            if pending is not None:
                _executed += 1
        if pending is not None:
            _run(*pending)
    for buffer in buffers:
        _run(buffer.close)
