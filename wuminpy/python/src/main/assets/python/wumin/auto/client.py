import json
import logging
import socket
import threading
import time

from wumin.util.context import show_toast


logging.basicConfig(level=logging.INFO, format="%(asctime)s - [wumin.auto] - %(message)s")


class AccessibilityUnavailable(RuntimeError):
    pass


DEFAULT_SOCKET_NAME = "\0com.wumin.automation.ipc"
_ISOLATED_POOL_MAX_IDLE = 4
_capabilities_cache = {}
_capabilities_lock = threading.Lock()
_SERVER_STAT_KEYS = (
    "nodes_visited", "nodes_returned", "cache_size", "cache_evictions",
    "expired_nodes", "active_waits", "merged_waits", "gesture_fallbacks",
    "find_calls", "wait_calls",
)
_client_stats_lock = threading.Lock()
_client_stats = {"ipc_calls": 0, "ipc_bytes_received": 0}


def _stat_int(value, default=0):
    try:
        return int(value)
    except (TypeError, ValueError):
        return default


def _record_ipc_call():
    with _client_stats_lock:
        _client_stats["ipc_calls"] += 1


def _record_ipc_bytes(count):
    if count:
        with _client_stats_lock:
            _client_stats["ipc_bytes_received"] += int(count)


def _snapshot_client_stats(reset=False):
    with _client_stats_lock:
        snapshot = dict(_client_stats)
        if reset:
            _client_stats["ipc_calls"] = 0
            _client_stats["ipc_bytes_received"] = 0
        return snapshot


def _snapshot_queries(reset=False):
    try:
        from .selector import get_query_count
        return int(get_query_count(reset=reset))
    except Exception:
        return 0


class IpcClient:
    """Small LocalSocket client for the Java accessibility service.

    The connection is lazy so importing wumin.auto is safe even when the
    accessibility service is disabled. Commands raise AccessibilityUnavailable
    with an actionable message when the service is not ready. A single client
    is shared by the process, so requests are serialized and bounded by a timeout.
    Long-running requests can pass ``isolated=True`` to run on a private
    connection without holding the shared lock.
    """

    DEFAULT_TIMEOUT = 30.0
    RECV_BUFFER_SIZE = 65536

    def __init__(self, socket_name=DEFAULT_SOCKET_NAME):
        self.socket_name = socket_name
        self.sock = None
        self._lock = threading.RLock()

    def _open_socket(self):
        sock = None
        try:
            sock = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
            sock.connect(self.socket_name)
            sock.settimeout(self.DEFAULT_TIMEOUT)
            return sock
        except Exception as exc:
            if sock is not None:
                try:
                    sock.close()
                except Exception:
                    pass
            raise AccessibilityUnavailable(
                "wumin.auto 无障碍服务未连接。请在系统无障碍设置中启用 WuminPy 服务后重试。"
            ) from exc

    def connect(self):
        with self._lock:
            if self.sock is not None:
                return True
            self.sock = self._open_socket()
            return True

    def is_connected(self):
        try:
            self.connect()
            return True
        except AccessibilityUnavailable:
            return False

    def close(self):
        with self._lock:
            sock = self.sock
            self.sock = None
            if sock is not None:
                try:
                    sock.close()
                except Exception:
                    pass

    def interrupt(self):
        """Wake a blocked request without waiting for the I/O lock."""
        sock = self.sock
        if sock is None:
            return
        try:
            sock.shutdown(socket.SHUT_RDWR)
        except Exception:
            pass
        try:
            sock.close()
        except Exception:
            pass

    def _resolve_timeout(self, cmd_dict, timeout=None):
        if timeout is not None:
            return timeout
        timeout = self.DEFAULT_TIMEOUT
        action = cmd_dict.get("action")
        if action == "wait_for_query":
            try:
                timeout = max(
                    timeout,
                    float(cmd_dict.get("timeout", 0)) / 1000.0 + 5.0,
                )
            except (TypeError, ValueError):
                pass
        elif action in ("gesture_long_press", "gesture_swipe", "gesture_custom"):
            try:
                timeout = max(
                    timeout,
                    float(cmd_dict.get("duration", 0)) / 1000.0 + 5.0,
                )
            except (TypeError, ValueError):
                pass
        elif action == "gesture_advanced":
            try:
                end = 0.0
                for stroke in cmd_dict.get("strokes") or []:
                    if not isinstance(stroke, dict):
                        continue
                    end = max(
                        end,
                        float(stroke.get("start_time", 0) or 0) / 1000.0
                        + float(stroke.get("duration", 0) or 0) / 1000.0,
                    )
                timeout = max(timeout, end + 5.0)
            except (TypeError, ValueError):
                pass
        return timeout

    def _recv_line(self, sock):
        """Read one response line (or up to EOF) into a bytearray."""
        buf = bytearray()
        while True:
            chunk = sock.recv(self.RECV_BUFFER_SIZE)
            if not chunk:
                break
            buf.extend(chunk)
            if b"\n" in chunk:
                break
        return buf

    def _exchange(self, sock, cmd_dict, timeout=None):
        if timeout is None:
            timeout = self._resolve_timeout(cmd_dict)
        track = cmd_dict.get("action") != "get_stats"
        if track:
            _record_ipc_call()
        msg = json.dumps(cmd_dict, ensure_ascii=False, separators=(",", ":")) + "\n"
        sock.settimeout(float(timeout))
        sock.sendall(msg.encode("utf-8"))
        response_data = self._recv_line(sock)
        if track:
            _record_ipc_bytes(len(response_data))
        if not response_data:
            raise ConnectionError("empty response from accessibility service")
        return json.loads(response_data)

    def _send_isolated(self, cmd_dict, timeout=None):
        """Run one command on a pooled private connection, never the shared one."""
        pool = _get_isolated_pool(self.socket_name)
        conn = pool.acquire()
        healthy = False
        try:
            res = conn.send_cmd(cmd_dict, timeout=timeout)
            healthy = True
            return res
        finally:
            pool.release(conn, healthy)

    def send_cmd(self, cmd_dict, timeout=None, isolated=False):
        if isolated:
            return self._send_isolated(cmd_dict, timeout)
        with self._lock:
            self.connect()
            try:
                return self._exchange(self.sock, cmd_dict, timeout)
            except socket.timeout as exc:
                self.close()
                raise TimeoutError("无障碍服务响应超时") from exc
            except Exception:
                self.close()
                raise

    def get_capabilities(self, timeout=1.5):
        """Return the cached server feature set (success cached per socket_name).

        Failures (old server without the command, transport errors) are treated
        as "no capabilities" and never raised to ordinary callers; failures are
        only cached briefly so a transient connect error does not disable the
        optimized paths for the rest of the process. The probe
        uses an isolated pooled connection so it neither holds the shared
        client's RLock nor recurses into it.
        """
        with _capabilities_lock:
            cached = _capabilities_cache.get(self.socket_name)
            if cached is not None:
                features, expires_at = cached
                if expires_at == 0.0 or time.monotonic() < expires_at:
                    return features
            features = frozenset()
            ok = False
            started = time.monotonic()
            try:
                res = self.send_cmd(
                    {"action": "get_capabilities"}, timeout=timeout, isolated=True)
                if isinstance(res, dict) and res.get("status") == "ok":
                    raw = res.get("features") or []
                    if isinstance(raw, (list, tuple, set, frozenset)):
                        features = frozenset(str(f) for f in raw)
                        ok = True
            except Exception:
                features = frozenset()
            elapsed = time.monotonic() - started
            if ok:
                # Successful probes stay cached for the process lifetime.
                expires_at = 0.0
            else:
                # 失败若耗时接近/达到预算，可能只是超时截断：短缓存 0.2s 以便尽快重试；
                # 其它失败（旧服务端/明确不支持）缓存 1.0s。
                try:
                    budget_exhausted = elapsed >= float(timeout) * 0.8
                except (TypeError, ValueError):
                    budget_exhausted = False
                expires_at = time.monotonic() + (0.2 if budget_exhausted else 1.0)
            _capabilities_cache[self.socket_name] = (features, expires_at)
            return features

    def supports(self, feature, timeout=None):
        """Return True if the accessibility service advertises ``feature``."""
        try:
            if timeout is None:
                return feature in self.get_capabilities()
            return feature in self.get_capabilities(timeout=timeout)
        except Exception:
            return False

    def get_stats(self, reset=False):
        """Return merged client + service diagnostics as a flat dict.

        The get_stats request itself is excluded from ipc_calls/ipc_bytes_received.
        Old servers without the command (or transport failures) yield zeroed
        server fields instead of raising. reset=True returns pre-reset values
        and zeroes the cumulative client and server counters.
        """
        reset = bool(reset)
        server_stats = None
        try:
            res = self.send_cmd({"action": "get_stats", "reset": reset})
            if isinstance(res, dict) and res.get("status") == "ok":
                raw = res.get("stats")
                if isinstance(raw, dict):
                    server_stats = raw
        except Exception:
            server_stats = None
        local = _snapshot_client_stats(reset=reset)
        queries = _snapshot_queries(reset=reset)
        out = {}
        for key in _SERVER_STAT_KEYS:
            out[key] = _stat_int(server_stats.get(key)) if server_stats else 0
        out["queries"] = _stat_int(queries)
        out["ipc_calls"] = _stat_int(local.get("ipc_calls"))
        out["ipc_bytes_received"] = _stat_int(local.get("ipc_bytes_received"))
        return out

    def delay(self, delay_ms):
        if delay_ms > 0:
            time.sleep(delay_ms / 1000.0)


def _close_quietly(conn):
    if conn is None:
        return
    try:
        conn.close()
    except Exception:
        pass


class _IsolatedPool:
    """Thread-safe idle pool of detached IpcClient connections.

    Connections are created lazily on first use and at most ``max_idle``
    connections stay pooled; extra connections are closed on release. Sockets
    that timed out, raised, or were closed are discarded instead of pooled.
    """

    def __init__(self, socket_name, max_idle=_ISOLATED_POOL_MAX_IDLE):
        self.socket_name = socket_name
        self.max_idle = max(1, int(max_idle))
        self._idle = []
        self._lock = threading.Lock()

    def acquire(self):
        with self._lock:
            while self._idle:
                conn = self._idle.pop()
                sock = conn.sock
                if sock is not None and sock.fileno() != -1:
                    return conn
                _close_quietly(conn)
        return IpcClient(self.socket_name)

    def release(self, conn, healthy=True):
        if conn is None:
            return
        usable = False
        if healthy:
            try:
                sock = conn.sock
                usable = sock is not None and sock.fileno() != -1
            except Exception:
                usable = False
        if not usable:
            _close_quietly(conn)
            return
        with self._lock:
            if len(self._idle) < self.max_idle:
                self._idle.append(conn)
                return
        _close_quietly(conn)

    def close_idle(self):
        with self._lock:
            idle, self._idle = self._idle, []
        for conn in idle:
            _close_quietly(conn)


_isolated_pools = {}
_isolated_pools_lock = threading.Lock()


def _get_isolated_pool(socket_name):
    with _isolated_pools_lock:
        pool = _isolated_pools.get(socket_name)
        if pool is None:
            pool = _IsolatedPool(socket_name)
            _isolated_pools[socket_name] = pool
        return pool


def acquire_isolated_client(socket_name=None):
    """Borrow a private IpcClient from the idle pool (never the shared client)."""
    if socket_name is None:
        socket_name = client.socket_name
    return _get_isolated_pool(socket_name).acquire()


def release_isolated_client(conn, healthy=True):
    """Return ``conn`` to its idle pool, or close and discard it when unhealthy."""
    if conn is None:
        return
    _get_isolated_pool(conn.socket_name).release(conn, healthy)


client = IpcClient()


def get_stats(reset=False):
    """Module-level convenience returning stats for the shared client."""
    return client.get_stats(reset=reset)


def is_service_ready():
    return client.is_connected()


def require_service():
    try:
        client.connect()
        return True
    except AccessibilityUnavailable:
        show_toast("请先启用 WuminPy 无障碍服务")
        try:
            from wumin.util.android import open_accessibility_settings
            open_accessibility_settings()
        except Exception:
            pass
        raise
