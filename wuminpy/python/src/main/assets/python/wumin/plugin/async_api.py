"""异步RPC调用支持 — 主线程安全

所有 Java JNI 调用自动排队到主线程执行，结果通过 Future/asyncio 返回。
后台线程仅用于协程调度和等待 Future，绝不直接调用 Java API。

用法:
    # 方式1: async/await (协程在后台线程运行，JNI 调用由主线程执行)
    async def main():
        plugin = load_plugin_async("com.example.hello")
        result = await plugin.echo(msg="hi")
        print(result)

    run_async(main())

    # 方式2: Future回调 (非阻塞)
    plugin = load_plugin_async("com.example.hello")
    future = plugin.echo.sync(msg="hi")
    future.add_done_callback(lambda f: print(f.result()))

    # 方式3: 同步阻塞等待
    plugin = load_plugin_async("com.example.hello")
    result = plugin.echo.blocking(msg="hi")
"""

import json as _json
import threading as _threading
import asyncio as _asyncio
from concurrent.futures import Future as _Future
from typing import Dict, Any, Optional

from wumin import JavaClass as _JavaClass
from wumin.util import resources as _resources

_PluginBridge = _JavaClass("com.wumin.python.PythonPluginBridge")

# ---- Main-thread dispatch (imported from package __init__) ----
from . import _enqueue_jni_call


def _parse_result(result_json: str) -> Dict[str, Any]:
    try:
        return _RpcResult(_json.loads(result_json))
    except Exception:
        return _RpcResult({"error": str(result_json)})


class _RpcResult(dict):
    """RPC 调用结果 — 支持 dict['key'] 和 result.key 两种访问方式"""
    def __getattr__(self, name):
        return self.get(name)


_AsyncRpcResult = _RpcResult  # 别名兼容旧代码


# ---- 后台 asyncio 事件循环（仅用于协程调度，不直接调用 Java） ----

_async_loop: Optional[_asyncio.AbstractEventLoop] = None
_async_thread: Optional[_threading.Thread] = None
_loop_lock = _threading.Lock()
_loop_exit_unregister = None


def _ensure_loop() -> _asyncio.AbstractEventLoop:
    global _async_loop, _async_thread, _loop_exit_unregister
    with _loop_lock:
        _resources._check_open()
        if _async_loop is None:
            unregister = _resources._auto_kind("worker", _shutdown_loop)
            loop = None
            try:
                loop = _asyncio.new_event_loop()
                thread = _threading.Thread(
                    target=_run_loop_forever, args=(loop,), daemon=True, name="PluginAsyncLoop"
                )
                thread.start()
            except BaseException:
                unregister()
                if loop is not None and not loop.is_running():
                    loop.close()
                raise
            _async_loop, _async_thread = loop, thread
            _loop_exit_unregister = unregister
        return _async_loop


def _run_loop_forever(loop):
    _asyncio.set_event_loop(loop)
    try:
        loop.run_forever()
    finally:
        # 关闭动作归循环线程，外部停止超时或自身发起停止也能释放 selector。
        loop.close()


def _stop_loop(loop):
    async def _cancel_pending():
        try:
            current = _asyncio.current_task(loop)
            tasks = [t for t in _asyncio.all_tasks(loop) if t is not current]
            for task in tasks:
                task.cancel()
            if tasks:
                await _asyncio.gather(*tasks, return_exceptions=True)
        except Exception:
            pass
        finally:
            loop.stop()

    try:
        loop.create_task(_cancel_pending())
    except Exception:
        loop.stop()


def _shutdown_loop():
    global _async_loop, _async_thread, _loop_exit_unregister
    with _loop_lock:
        loop = _async_loop
        thread = _async_thread
        unregister = _loop_exit_unregister
        _async_loop = None
        _async_thread = None
        _loop_exit_unregister = None
    if loop is not None:
        try:
            loop.call_soon_threadsafe(_stop_loop, loop)
        except Exception:
            pass
    if thread is not None and thread is not _threading.current_thread():
        thread.join(timeout=2.0)
    if unregister is not None:
        try:
            unregister()
        except Exception:
            pass


# ---- 主线程安全的 callPlugin ----

def _call_plugin_mainthread(plugin_id: str, method: str, params: dict = None) -> _Future:
    """将 callPlugin 排队到主线程执行，立即返回 Future。

    主线程在 run_one_tick() 中通过 _drain_jni_calls() 执行实际的 Java 调用。
    后台线程调用此函数是安全的（仅操作 Python 对象和入队）。
    """
    json_params = _json.dumps(params or {})
    return _enqueue_jni_call(_PluginBridge.callPlugin, plugin_id, method, json_params)


# ---- AsyncPluginProxy ----

class AsyncPluginProxy:
    """异步插件代理 — 所有 Java 调用自动排队到主线程

    用法:
        proxy = AsyncPluginProxy("com.example.hello")

        # 异步调用 (awaitable)
        result = await proxy.echo(msg="hi")

        # 非阻塞调用 (返回 Future)
        future = proxy.echo.sync(msg="hi")
        result = future.result(timeout=5)

        # 阻塞同步调用
        result = proxy.echo.blocking(msg="hi")
    """

    def __init__(self, plugin_id: str):
        self._plugin_id = plugin_id

    def __getattr__(self, method: str):
        if method.startswith("_"):
            raise AttributeError(f"'{type(self).__name__}' has no attribute '{method}'")

        def sync_caller(**kwargs) -> _Future:
            """非阻塞调用，返回 Future。Java 调用在主线程执行，Future 由主线程 resolve。"""
            return _call_plugin_mainthread(self._plugin_id, method, kwargs if kwargs else None)

        async def async_caller(**kwargs) -> Dict[str, Any]:
            """异步调用（awaitable）。协程在后台线程运行但 Java 调用由主线程执行。"""
            future = _call_plugin_mainthread(self._plugin_id, method, kwargs if kwargs else None)
            wrapped = _asyncio.wrap_future(future, loop=_ensure_loop())
            result_json = await wrapped
            return _parse_result(result_json)

        def blocking_caller(**kwargs) -> Dict[str, Any]:
            """阻塞同步调用，等待主线程执行完成后返回结果。"""
            future = _call_plugin_mainthread(self._plugin_id, method, kwargs if kwargs else None)
            return _parse_result(future.result(timeout=30))

        async_caller.sync = sync_caller
        async_caller.blocking = blocking_caller
        return async_caller

    def __repr__(self):
        return f"AsyncPluginProxy({self._plugin_id!r})"


def load_plugin_async(plugin_id: str) -> AsyncPluginProxy:
    """加载异步插件代理

    Args:
        plugin_id: 插件ID

    Returns:
        AsyncPluginProxy 实例

    用法:
        plugin = load_plugin_async("com.example.hello")

        # 异步调用
        result = await plugin.echo(msg="hi")

        # 非阻塞同步调用
        future = plugin.echo.sync(msg="hi")
    """
    return AsyncPluginProxy(plugin_id)


async def call_plugin_async(plugin_id: str, method: str, params: Dict = None) -> Dict:
    """异步调用插件方法

    Args:
        plugin_id: 插件ID
        method: 方法名
        params: 参数字典

    Returns:
        结果字典
    """
    future = _call_plugin_mainthread(plugin_id, method, params)
    wrapped = _asyncio.wrap_future(future, loop=_ensure_loop())
    result_json = await wrapped
    return _parse_result(result_json)


def call_plugin_future(plugin_id: str, method: str, params: Dict = None) -> _Future:
    """非阻塞调用插件方法，返回 Future

    Args:
        plugin_id: 插件ID
        method: 方法名
        params: 参数字典

    Returns:
        concurrent.futures.Future 实例
    """
    return _call_plugin_mainthread(plugin_id, method, params)


# ---- 批量调用 ----

async def call_batch_async(calls: list) -> list:
    """批量异步调用多个插件方法

    Args:
        calls: 调用列表，格式: [
            {"plugin": "id1", "method": "echo", "params": {"msg": "hi"}},
            {"plugin": "id2", "method": "add", "params": {"a": 1, "b": 2}},
        ]

    Returns:
        结果列表，顺序与输入一致
    """
    tasks = []
    for call in calls:
        task = call_plugin_async(
            call["plugin"],
            call["method"],
            call.get("params")
        )
        tasks.append(task)
    return await _asyncio.gather(*tasks)


def call_batch_future(calls: list) -> _Future:
    """批量非阻塞调用，返回 Future（其结果为结果列表）"""
    child_futures = [
        _call_plugin_mainthread(c["plugin"], c["method"], c.get("params"))
        for c in calls
    ]
    combined = _Future()
    if not child_futures:
        combined.set_result([])
        return combined
    results = [None] * len(child_futures)
    remaining = [len(child_futures)]
    lock = _threading.Lock()

    def _on_done(index, future):
        try:
            value = _parse_result(future.result())
        except BaseException as exc:
            with lock:
                if not combined.done():
                    combined.set_exception(exc)
            return
        with lock:
            results[index] = value
            remaining[0] -= 1
            if remaining[0] == 0 and not combined.done():
                combined.set_result(results)

    for index, future in enumerate(child_futures):
        future.add_done_callback(lambda f, i=index: _on_done(i, f))
    return combined


# ---- 协程调度工具 ----

def run_async(coro):
    """在后台事件循环中运行异步协程，阻塞等待结果。

    协程在后台线程运行，但其内部的所有 JNI 调用自动排队到主线程执行。
    因此 await plugin.method() 是安全的。

    Args:
        coro: 异步协程对象

    Returns:
        协程返回值
    """
    loop = _ensure_loop()
    future = _asyncio.run_coroutine_threadsafe(coro, loop)
    return future.result()


def create_task(coro):
    """在后台事件循环中创建异步任务（非阻塞，立即返回）。

    协程在后台线程运行，JNI 调用自动排队到主线程执行。

    Args:
        coro: 异步协程对象

    Returns:
        asyncio.Task
    """
    loop = _ensure_loop()
    return _asyncio.run_coroutine_threadsafe(coro, loop)
