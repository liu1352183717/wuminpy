"""MCP SSE / Streamable HTTP Transport

通过 HTTP + Server-Sent Events 与远程 MCP Server 通信。

支持两种模式:
  - SSE: GET /sse 建立长连接接收服务端推送，POST /message 发送请求
  - Streamable HTTP: POST / 发送请求，通过响应流接收 SSE 事件

参考: https://spec.modelcontextprotocol.io/specification/basic/transports/
"""

import json
import threading
import queue
import time
import urllib.request
import urllib.error
import ssl
from typing import Optional
from .client import MCPTransport
from wumin.util import resources as _resources


class SSETransport(MCPTransport):
    """SSE 传输层

    通过 HTTP SSE 长连接接收消息，POST 发送消息。

    Args:
        url: MCP Server 的 SSE 端点 URL（如 http://localhost:3000/sse）
        headers: 额外的 HTTP 请求头
        timeout_sec: 连接超时秒数
    """

    def __init__(self, url: str, headers: dict = None, timeout_sec: int = 120):
        self.url = url.rstrip("/")
        self.headers = headers or {}
        self.timeout_sec = timeout_sec
        self._connected = False
        self._receive_queue = queue.Queue()
        self._reader_thread: Optional[threading.Thread] = None
        self._running = False
        self._stop_event = threading.Event()
        self._start_lock = threading.Lock()
        self._post_threads = []
        self._post_lock = threading.Lock()
        self._exit_unregister = None
        self._session_id: Optional[str] = None
        self._message_endpoint: Optional[str] = None  # POST endpoint

    def connect(self) -> bool:
        """Establish connection (SSE or Streamable HTTP).

        For Streamable HTTP mode we just validate the endpoint is reachable;
        the actual MCP initialize handshake is done by server_manager → client.initialize().
        """
        with self._start_lock:
            if self._connected:
                return True
            if self._running or (self._reader_thread and self._reader_thread.is_alive()):
                return False
            unregister = _resources._auto_kind("transport", self.disconnect)
            self._stop_event.clear()
            self._session_id = self._message_endpoint = None
            self._running = True
            self._exit_unregister = unregister
            try:
                if self._is_streamable_http():
                    self._connected = True
                    return True
                self._reader_thread = threading.Thread(
                    target=self._sse_read_loop, daemon=True, name="mcp-sse-reader"
                )
                self._reader_thread.start()
            except BaseException:
                self._stop_event.set()
                self._running = False
                self._exit_unregister = None
                unregister()
                raise

        # Wait for connection (max 10 seconds)
        deadline = time.monotonic() + 10
        while not self._stop_event.is_set():
            expired = time.monotonic() >= deadline
            with self._start_lock:
                if self._exit_unregister is not unregister:
                    return False
                # GET 响应可能先于 endpoint 事件到达，不能立即把 /sse 当成 POST 地址。
                endpoint = self._message_endpoint
                if self._session_id is not None or (endpoint is not None and
                        (endpoint != self.url or expired)):
                    self._connected = True
                    return True
            if expired:
                self.disconnect()
                break
            self._stop_event.wait(0.1)
        return False

    def disconnect(self):
        """断开连接"""
        with self._start_lock:
            self._running = False
            self._connected = False
            self._stop_event.set()
            unregister = self._exit_unregister
            self._exit_unregister = None
            reader = self._reader_thread
        if unregister is not None:
            try:
                unregister()
            except Exception:
                pass
        if reader and reader.is_alive() and reader is not threading.current_thread():
            reader.join(timeout=3)
        with self._post_lock:
            posts = list(self._post_threads)
            self._post_threads = []
        deadline = time.monotonic() + 2
        for thread in posts:
            if thread.is_alive() and thread is not threading.current_thread():
                thread.join(timeout=max(0, deadline - time.monotonic()))

    def send(self, message: str):
        """通过 HTTP POST 发送消息，使用短 connect 超时避免卡死"""
        token = self._exit_unregister
        if token is None or not self._connected:
            raise RuntimeError("MCP SSE 连接未建立或已断开")
        post_url = self._message_endpoint or self.url

        data = message.encode("utf-8")
        req_headers = {
            "Content-Type": "application/json",
            "Accept": "application/json, text/event-stream",
        }
        req_headers.update(self.headers)
        if self._session_id:
            req_headers["Mcp-Session-Id"] = self._session_id

        req = urllib.request.Request(
            post_url, data=data, headers=req_headers, method="POST"
        )

        try:
            ctx = ssl.create_default_context()
            # 短 connect 超时：POST 是对请求的响应，建连成功后就很快
            resp = urllib.request.urlopen(req, timeout=self.timeout_sec, context=ctx)
            handed_off = False
            try:
                if self._exit_unregister is not token:
                    return
                session_id = resp.headers.get("Mcp-Session-Id")
                if session_id:
                    self._session_id = session_id

                content_type = resp.headers.get("Content-Type", "")
                if "text/event-stream" in content_type:
                    def _bg_read_sse():
                        try:
                            self._read_sse_stream(resp, token)
                        except Exception as e:
                            if self._running:
                                print(f"[MCP SSE] 后台 SSE 读取异常: {e}", flush=True)
                        finally:
                            resp.close()
                    t = threading.Thread(target=_bg_read_sse, daemon=True,
                                         name="mcp-sse-post-reader")
                    with self._post_lock:
                        if self._exit_unregister is not token:
                            return
                        self._post_threads = [th for th in self._post_threads if th.is_alive()]
                        t.start()
                        handed_off = True
                        self._post_threads.append(t)
                elif ("application/json" in content_type
                      or resp.headers.get("Content-Length", "0") != "0"):
                    body = resp.read().decode("utf-8", errors="replace")
                    if body.strip() and self._exit_unregister is token:
                        self._receive_queue.put(body.strip())
            finally:
                if not handed_off:
                    resp.close()

        except urllib.error.HTTPError as e:
            with e:
                body = e.read().decode("utf-8", errors="replace")
            if self._exit_unregister is not token:
                return
            print(f"[MCP SSE] POST 失败 {e.code}: {body[:300]}", flush=True)
            self._receive_queue.put(json.dumps({
                "jsonrpc": "2.0",
                "error": {"code": -32000,
                          "message": f"SSE POST HTTP {e.code}: {body[:200]}"}
            }))
        except Exception as e:
            if self._exit_unregister is not token:
                return
            print(f"[MCP SSE] POST 异常: {e}", flush=True)
            self._receive_queue.put(json.dumps({
                "jsonrpc": "2.0",
                "error": {"code": -32000, "message": f"SSE POST 失败: {e}"}
            }))

    def receive(self, timeout_ms: int = 30000) -> Optional[str]:
        """从接收队列获取消息"""
        try:
            return self._receive_queue.get(timeout=timeout_ms / 1000.0)
        except queue.Empty:
            return None

    @property
    def is_connected(self) -> bool:
        return self._connected

    # ── 内部 ──────────────────────────────────────────────────

    def _is_streamable_http(self) -> bool:
        """Detect if using Streamable HTTP protocol"""
        return not self.url.endswith("/sse")

    def _sse_read_loop(self):
        """SSE 长连接读取循环"""
        sse_url = self.url
        if not sse_url.endswith("/sse"):
            sse_url = sse_url + "/sse" if not sse_url.endswith("/") else sse_url + "sse"

        headers = {
            "Accept": "text/event-stream",
            "Cache-Control": "no-cache",
        }
        headers.update(self.headers)

        while self._running and not self._stop_event.is_set():
            try:
                req = urllib.request.Request(sse_url, headers=headers, method="GET")
                ctx = ssl.create_default_context()
                with urllib.request.urlopen(req, timeout=self.timeout_sec, context=ctx) as resp:
                    self._session_id = resp.headers.get("Mcp-Session-Id")
                    self._message_endpoint = resp.headers.get("Location") or self.url
                    self._read_sse_stream(resp)

            except urllib.error.HTTPError as e:
                print(f"[MCP SSE] 连接失败 {e.code}: {e.reason}", flush=True)
                self._stop_event.wait(5)
            except Exception as e:
                if self._running:
                    print(f"[MCP SSE] 连接异常: {e}", flush=True)
                    self._stop_event.wait(5)

    def _read_sse_stream(self, response, token=None):
        """从 HTTP 响应中读取 SSE 事件流

        检测 Content-Type，若服务端返回的不是 SSE 流（如直接 JSON），
        则整个 body 作为一条消息放入队列，避免 JSON 被错误地逐行解析。
        """
        content_type = response.headers.get("Content-Type", "")
        if "text/event-stream" not in content_type:
            try:
                body = response.read().decode("utf-8", errors="replace")
                if body.strip():
                    for raw_line in body.splitlines():
                        line = raw_line.strip()
                        if line:
                            self._receive_queue.put(line)
            except Exception as e:
                if self._running:
                    print(f"[MCP SSE] 非 SSE 响应读取异常: {e}", flush=True)
            return

        # ── SSE 解析 ──────────────────────────────────────────
        event_type = None
        event_data = []

        try:
            while self._running and not self._stop_event.is_set():
                line_bytes = response.readline()
                if (not line_bytes or not self._running
                        or (token is not None and self._exit_unregister is not token)):
                    break

                line = line_bytes.decode("utf-8", errors="replace").rstrip("\n\r")

                if line.startswith("event: "):
                    event_type = line[7:].strip()
                elif line.startswith("data: "):
                    event_data.append(line[6:])
                elif line == "":
                    if event_data:
                        data = "\n".join(event_data)
                        if event_type == "message" or event_type is None:
                            self._receive_queue.put(data)
                        elif event_type == "endpoint":
                            self._message_endpoint = data.strip()
                        event_type = None
                        event_data = []

        except Exception as e:
            if self._running:
                print(f"[MCP SSE] 读取流异常: {e}", flush=True)
