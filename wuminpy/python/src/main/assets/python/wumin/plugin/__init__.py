"""wumin.plugin — Python Plugin SDK

Python 插件在宿主 Python 运行时中执行，可直接使用 wumin.bridge 访问所有 Java 类。
与宿主 PluginManager 的通信通过 PythonPluginBridge Java 类完成。

⚠️ 重要规则：所有 Java API 调用（JavaClass / JavaObject）必须在主线程执行。
   后台线程 attach JVM 时 classloader 不完整，会触发 JNI abort 直接杀进程，
   Python traceback 不可见。可安全在后台线程调用的只有:
   - update_status()  —— SDK 内部排队到主线程
   - send_event()     —— SDK 内部排队到主线程

   定时任务请用 @on_tick 装饰器（主线程每秒调用一次），不要用 threading.Timer 或
   后台线程的 time.sleep 循环。

用法:
    from wumin.plugin import (
        PluginBridge, on_activate, on_deactivate, on_event, on_call, on_tick,
        send_event, call_plugin, load_plugin, request_host_service, update_status, wait_forever,
    )

    @on_activate
    def start(config):
        print("Plugin activated with config:", config)

    @on_event
    def handle_event(event_type, data):
        if event_type == "hello":
            send_event("reply", {"msg": "hi back!"})

    @on_tick
    def every_second():
        # 主线程执行，Java API 安全
        pass
"""

from wumin import JavaClass

PluginBridge = JavaClass("com.wumin.python.PythonPluginBridge")

import sys as _sys
import os as _os
import json as _json
import threading as _threading
import collections as _collections
from concurrent.futures import Future as _Future

# ---- Per-plugin context registry ----
# When running in plugin host (:plugin_host), multiple plugins share one process.
# Each plugin gets its own context (lifecycle, pending queue, tick callbacks, etc.)
# keyed by pluginId. PluginBridge.setPluginId() switches the active context.
_contexts = {}
_context_lock = _threading.Lock()


class _PluginContext:
    __slots__ = ('lifecycle', 'tick_callbacks', 'exports', 'pending', 'pending_lock', 'deactivate_flag')
    def __init__(self):
        self.lifecycle = {"on_activate": None, "on_deactivate": None, "on_event": None, "on_call": None}
        self.tick_callbacks = []
        self.exports = {}  # method_name -> callable registered by @export
        self.pending = _collections.deque()
        self.pending_lock = _threading.Lock()
        self.deactivate_flag = False


def _get_ctx():
    """Get or create the context for whichever plugin is currently active (via PluginBridge.getPluginId())."""
    pid = PluginBridge.getPluginId()
    if not pid:
        # Fallback to standalone default context
        pid = "__standalone__"
    with _context_lock:
        if pid not in _contexts:
            _contexts[pid] = _PluginContext()
        return _contexts[pid]


def _remove_ctx():
    pid = PluginBridge.getPluginId()
    if pid:
        with _context_lock:
            _contexts.pop(pid, None)


# runpy exposes the executing script as argv[0].
if _sys.argv and _sys.argv[0]:
    _plugin_dir = _os.path.dirname(_os.path.abspath(_sys.argv[0]))
    _manifest = _os.path.join(_plugin_dir, "plugin.json")
    try:
        with open(_manifest) as _f:
            _plugin_id = _json.load(_f).get("pluginId", "")
        if _plugin_id:
            PluginBridge.setPluginId(_plugin_id)
    except Exception:
        pass

# Hosted launcher reference — when set, wait_forever() delegates to the launcher instead of looping.
_hosted_launcher = None


# ---- Main-thread-safe JNI call dispatch ----
# All Java API calls must execute on the main thread (JNI classloader requirement).
# Background threads enqueue calls here; the main thread drains them in run_one_tick().

_pending_jni_calls = _collections.deque()
_jni_call_lock = _threading.Lock()


def _enqueue_jni_call(func, *args):
    """Enqueue a Java JNI call for main-thread execution. Returns a Future resolved later."""
    future = _Future()
    with _jni_call_lock:
        _pending_jni_calls.append((future, func, args))
    return future


def _drain_jni_calls():
    """Execute all pending JNI calls. MUST be called from the main thread."""
    with _jni_call_lock:
        if not _pending_jni_calls:
            return
        batch = list(_pending_jni_calls)
        _pending_jni_calls.clear()
    for future, func, args in batch:
        if not future.done():
            try:
                result = func(*args)
                future.set_result(result)
            except Exception as e:
                future.set_exception(e)


# ---- Internal helpers ----

def _drain_pending():
    ctx = _get_ctx()
    while True:
        with ctx.pending_lock:
            if not ctx.pending:
                break
            item = ctx.pending.popleft()
        try:
            if item[0] == "status":
                _, code, msg = item
                PluginBridge.updateStatus(code, msg)
            elif item[0] == "event":
                _, event_type, data = item
                PluginBridge.sendEvent(event_type, data)
        except Exception as e:
            print("[wumin.plugin] drain error:", e)


def _poll_events():
    ctx = _get_ctx()
    event_cb = ctx.lifecycle.get("on_event")
    call_cb = ctx.lifecycle.get("on_call")
    has_exports = bool(ctx.exports)
    if event_cb is None and call_cb is None and not has_exports:
        return
    try:
        events_json = PluginBridge.pollEvents()
        events = _json.loads(events_json)
        for evt in events:
            event_type = evt.get("type", "")
            data = evt.get("data", {})
            if event_type == "_plugin_status":
                continue
            if event_type == "_python_plugin_call":
                call_id = data.get("callId", "")
                method = data.get("method", "")
                params = data.get("params", {})
                if isinstance(params, str):
                    try:
                        params = _json.loads(params)
                    except Exception:
                        params = {}
                try:
                    # @export auto-dispatch: try exports registry first
                    export_fn = ctx.exports.get(method)
                    if export_fn is not None:
                        result = export_fn(**params) if isinstance(params, dict) else export_fn()
                    elif call_cb is not None:
                        result = call_cb(method, params)
                    else:
                        result = {"error": f"Unknown method: {method}"}
                    PluginBridge.setCallResult(call_id, _json.dumps(result or {}))
                except Exception as e:
                    print("[wumin.plugin] on_call error:", e)
                    PluginBridge.setCallResult(call_id, _json.dumps({"error": str(e)}))
                continue
            if event_type == "__deactivate__":
                ctx.deactivate_flag = True
                _trigger_deactivate()
                return
            if event_cb is not None:
                try:
                    event_cb(event_type, data)
                except Exception as e:
                    print("[wumin.plugin] on_event error:", e)
    except Exception as e:
        print("[wumin.plugin] pollEvents error:", e)


def _trigger_deactivate():
    ctx = _get_ctx()
    cb = ctx.lifecycle.get("on_deactivate")
    if cb:
        try:
            cb()
        except Exception as e:
            print("[wumin.plugin] on_deactivate error:", e)
    _remove_ctx()


# ---- Public decorators ----

def on_activate(func):
    _get_ctx().lifecycle["on_activate"] = func
    return func


def on_deactivate(func):
    _get_ctx().lifecycle["on_deactivate"] = func
    return func


def on_event(func):
    _get_ctx().lifecycle["on_event"] = func
    return func


def on_call(func):
    _get_ctx().lifecycle["on_call"] = func
    return func


def export(func=None, *, name=None):
    """注册一个可导出的 RPC 方法，自动暴露给调用方。

    不需要再写 @on_call 的 switch/case，直接用函数签名:

        @export
        def echo(msg=""):
            return {"echo": msg}

        @export(name="add_numbers")
        def add(a=0, b=0):
            return {"result": a + b}

    调用方通过 load_plugin().method() 或 call_plugin() 调用时，
    SDK 自动将 params 字典解包为 kwargs 传给函数。

    如果同时定义了 @on_call，则 @on_call 作为未匹配方法的 fallback。
    """
    def _register(f):
        _get_ctx().exports[name or f.__name__] = f
        return f

    if func is None:
        return _register  # called as @export(name="...")
    return _register(func)  # called as @export


def on_tick(func):
    _get_ctx().tick_callbacks.append(func)
    return func


# ---- Public API ----

def send_event(event_type: str, data: dict = None):
    ctx = _get_ctx()
    with ctx.pending_lock:
        ctx.pending.append(("event", event_type, _json.dumps(data or {})))


def call_plugin(plugin_id: str, method: str, params: dict = None,
                timeout_ms: int = 0) -> dict:
    """同步调用另一个插件的 RPC 方法。

    Args:
        plugin_id: 目标插件 ID (如 "com.example.clipboard")
        method:    方法名 (如 "echo", "slow_operation")
        params:    参数字典 (如 {"msg": "hi", "a": 3})
        timeout_ms: 超时毫秒数, 0 = 不超时, >0 超时后返回 {"error": "Call timeout"}

    Returns:
        结果字典，包含 error 键表示失败

    Example:
        # 无超时
        result = call_plugin("com.example.sysinfo", "echo", {"msg": "hi"})

        # 2 秒超时
        result = call_plugin("com.example.clipboard", "slow_operation", {}, timeout_ms=2000)
        # → {"error": "Call timeout"}
    """
    try:
        result_json = PluginBridge.callPluginWithTimeout(
            plugin_id, method, _json.dumps(params or {}), timeout_ms)
        return _json.loads(result_json)
    except Exception as e:
        print("[wumin.plugin] call_plugin error:", e)
        return {"error": str(e)}


class _RpcResult(dict):
    """RPC 调用结果 — 支持 dict['key'] 和 result.key 两种访问方式。
    缺字段时返回 None（不抛异常），匹配 AutoJS 风格。
    """
    def __getattr__(self, name):
        return self.get(name)


class PluginProxy:
    """插件代理 — 链式调用风格。

    aa = load_plugin("com.example.installed_hello")
    aa.echo(msg="hello")          # -> {"echo": "hello", ...}
    aa.add(a=3, b=5)              # -> {"result": 8, ...}
    info = aa.get_info()          # info.version, info.pluginId
    """

    def __init__(self, plugin_id: str):
        self._plugin_id = plugin_id

    def __getattr__(self, method: str):
        if method.startswith("_"):
            raise AttributeError(method)

        def caller(**kwargs):
            result = call_plugin(self._plugin_id, method, kwargs if kwargs else None)
            return _RpcResult(result)

        return caller

    def __repr__(self):
        return f"PluginProxy({self._plugin_id!r})"


def load_plugin(plugin_id: str) -> PluginProxy:
    """加载一个插件代理，支持链式 RPC 调用。

    Usage:
        hello = load_plugin("com.example.installed_hello")
        hello.echo(msg="hi")
        hello.add(a=3, b=5)
        info = hello.get_info()
        print(info.version, info.pluginId)
    """
    return PluginProxy(plugin_id)


def request_host_service(service_name: str, params: dict = None) -> dict:
    try:
        result_json = PluginBridge.requestHostService(service_name, _json.dumps(params or {}))
        return _json.loads(result_json)
    except Exception as e:
        print("[wumin.plugin] request_host_service error:", e)
        return {}


def update_status(status_code: int, message: str = ""):
    ctx = _get_ctx()
    with ctx.pending_lock:
        ctx.pending.append(("status", status_code, message))


# ---- Event loop ----

def wait_forever():
    """触发 on_activate 并进入事件循环。

    在插件宿主进程(:plugin_host)中，自动检测到 _hosted_launcher 后，
    将控制权交给 launcher 统一调度，不对主线程造成阻塞。
    """
    ctx = _get_ctx()

    try:
        config_json = PluginBridge.getActivationConfig()
        config = _json.loads(config_json)
    except Exception:
        config = {}

    cb = ctx.lifecycle.get("on_activate")
    if cb:
        try:
            cb(config)
        except Exception as e:
            print("[wumin.plugin] on_activate error:", e)

    if _hosted_launcher is not None:
        # Hosted mode — launcher drives the event loop
        _hosted_launcher._register_plugin(ctx, PluginBridge.getPluginId())
        return

    # Standalone mode — own event loop
    _drain_jni_calls()
    _drain_pending()
    _poll_events()
    import time
    try:
        while not ctx.deactivate_flag:
            time.sleep(1)
            _drain_jni_calls()
            _drain_pending()
            _poll_events()
            for cb in ctx.tick_callbacks:
                try:
                    cb()
                except Exception as e:
                    print("[wumin.plugin] on_tick error:", e)
    except KeyboardInterrupt:
        _trigger_deactivate()
    finally:
        _drain_pending()


def run_one_tick():
    """由 launcher 主循环调用：执行 JNI 调用 + 发送积压消息 + 拉取事件 + 触发 tick。"""
    _drain_jni_calls()
    _drain_pending()
    _poll_events()
    ctx = _get_ctx()
    for cb in ctx.tick_callbacks:
        try:
            cb()
        except Exception as e:
            print("[wumin.plugin] on_tick error:", e)
    return not ctx.deactivate_flag  # True = keep running


# ============================================================
# 增强版 API（异步、依赖、权限、热更新）
# ============================================================

# 异步API
from .async_api import (
    load_plugin_async as load_plugin_async,
    AsyncPluginProxy as AsyncPluginProxy,
    call_plugin_async as call_plugin_async,
    call_plugin_future as call_plugin_future,
    run_async as run_async,
    create_task as create_task,
)

# 依赖管理
from .dependency import (
    DependencyResolver as DependencyResolver,
    PluginMeta as PluginMeta,
    scan_plugins as scan_plugins,
    load_manifest as load_manifest,
    Version as Version,
    VersionRange as VersionRange,
)

# 权限系统
from .permission import (
    Permission as Permission,
    PermissionManager as PermissionManager,
    require_permission as require_permission,
    check_permission as check_permission,
    grant_permission as grant_permission,
    revoke_permission as revoke_permission,
    check_path_access as check_path_access,
    check_domain_access as check_domain_access,
    SecureFileOps as SecureFileOps,
)

# 热更新
from .hot_reload import (
    HotReloadManager as HotReloadManager,
    enable_hot_reload as enable_hot_reload,
    disable_hot_reload as disable_hot_reload,
    on_reload as on_reload_callback,
    force_reload as force_reload,
    ReloadEvent as ReloadEvent,
)

# 增强版SDK整合
from .enhanced import (
    EnhancedPluginSDK as EnhancedPluginSDK,
    PluginInfo as PluginInfo,
    get_sdk as get_sdk,
    init_sdk as init_sdk,
)


# ============================================================
# 模块导出
# ============================================================

__all__ = [
    # 核心API
    'PluginBridge',
    'on_activate',
    'on_deactivate',
    'on_event',
    'on_call',
    'on_tick',
    'export',
    'send_event',
    'call_plugin',
    'load_plugin',
    'request_host_service',
    'update_status',
    'wait_forever',
    'run_one_tick',
    'PluginProxy',
    '_RpcResult',

    # 异步API
    'load_plugin_async',
    'AsyncPluginProxy',
    'call_plugin_async',
    'call_plugin_future',
    'run_async',
    'create_task',

    # 依赖管理
    'DependencyResolver',
    'PluginMeta',
    'scan_plugins',
    'load_manifest',
    'Version',
    'VersionRange',

    # 权限系统
    'Permission',
    'PermissionManager',
    'require_permission',
    'check_permission',
    'grant_permission',
    'revoke_permission',
    'check_path_access',
    'check_domain_access',
    'SecureFileOps',

    # 热更新
    'HotReloadManager',
    'enable_hot_reload',
    'disable_hot_reload',
    'on_reload_callback',
    'force_reload',
    'ReloadEvent',

    # 增强版SDK
    'EnhancedPluginSDK',
    'PluginInfo',
    'get_sdk',
    'init_sdk',
]
