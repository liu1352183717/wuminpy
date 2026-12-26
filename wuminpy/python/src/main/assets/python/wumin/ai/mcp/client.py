"""MCP (Model Context Protocol) 客户端核心

实现 JSON-RPC 2.0 协议层，支持多种 Transport:
  - stdio: 子进程 stdin/stdout
  - sse: Server-Sent Events (HTTP + SSE)
  - streamable-http: HTTP streaming

协议参考: https://spec.modelcontextprotocol.io/specification/
"""

import json
import time
import threading
from typing import Dict, List, Optional, Callable, Any


class MCPError(Exception):
    """MCP 协议错误"""
    def __init__(self, code: int, message: str, data: Any = None):
        self.code = code
        self.message = message
        self.data = data
        super().__init__(f"MCP Error [{code}]: {message}")


class MCPTransport:
    """Transport 抽象基类"""

    def connect(self) -> bool:
        """建立连接"""
        raise NotImplementedError

    def disconnect(self):
        """断开连接"""
        raise NotImplementedError

    def send(self, message: str):
        """发送消息"""
        raise NotImplementedError

    def receive(self, timeout_ms: int = 30000) -> Optional[str]:
        """接收消息（阻塞）"""
        raise NotImplementedError

    @property
    def is_connected(self) -> bool:
        raise NotImplementedError


class MCPClient:
    """MCP JSON-RPC 2.0 客户端

    用法:
        transport = StdioTransport(["python", "-m", "mcp_server"])
        client = MCPClient(transport)
        client.initialize()
        tools = client.list_tools()
        result = client.call_tool("tool_name", {"arg": "val"})
        client.close()
    """

    def __init__(self, transport: MCPTransport, client_name: str = "wumin-ai-agent",
                 client_version: str = "1.0.0"):
        self.transport = transport
        self.client_name = client_name
        self.client_version = client_version
        self._request_id = 0
        self._lock = threading.Lock()
        self._initialized = False
        self._server_capabilities: Dict = {}
        self._server_info: Dict = {}

    # ── 生命周期 ──────────────────────────────────────────────

    def initialize(self) -> Dict:
        """发送 initialize 请求，完成握手"""
        result = self._request("initialize", {
            "protocolVersion": "2025-06-18",
            "capabilities": {
                "tools": {},
            },
            "clientInfo": {
                "name": self.client_name,
                "version": self.client_version,
            }
        })

        self._server_capabilities = result.get("capabilities", {})
        self._server_info = result.get("serverInfo", {})

        # 发送 initialized 通知
        self._notify("notifications/initialized", {})
        self._initialized = True

        return result

    def close(self):
        """断开连接"""
        if self.transport.is_connected:
            self.transport.disconnect()
        self._initialized = False

    # ── 工具操作 ──────────────────────────────────────────────

    def list_tools(self) -> List[Dict]:
        """获取 Server 提供的工具列表

        Returns:
            [{"name": "tool_name", "description": "...",
              "inputSchema": {"type": "object", "properties": {...}}}]
        """
        result = self._request("tools/list", {})
        return result.get("tools", [])

    def call_tool(self, tool_name: str, arguments: Dict = None) -> str:
        """调用 MCP 工具

        Args:
            tool_name: 工具名称
            arguments: 参数 dict

        Returns:
            工具执行结果文本
        """
        result = self._request("tools/call", {
            "name": tool_name,
            "arguments": arguments or {},
        })

        # 解析 MCP 返回格式
        content = result.get("content", [])
        if isinstance(content, list):
            texts = []
            for item in content:
                if isinstance(item, dict):
                    if item.get("type") == "text":
                        val = item.get("text")
                        if val is not None:
                            texts.append(str(val))
                    elif item.get("type") == "image":
                        texts.append(f"[图片: {item.get('mimeType', 'unknown')}, "
                                     f"data={item.get('data', '')[:50]}...]")
                    elif item.get("type") == "resource":
                        res = item.get("resource", {})
                        if isinstance(res, dict):
                            res_uri = res.get("uri", "")
                            res_text = res.get("text", "")
                            lines = []
                            if res_uri:
                                lines.append(f"URI: {res_uri}")
                            if res_text:
                                if len(res_text) > 2000:
                                    res_text = res_text[:2000] + "..."
                                lines.append(res_text)
                            texts.append("\n".join(lines) if lines else f"[资源: {res}]")
                        else:
                            texts.append(f"[资源: {res}]")
                elif isinstance(item, str):
                    texts.append(item)
            return "\n".join(texts) if texts else "(空结果)"
        elif isinstance(content, str):
            return content

        is_error = result.get("isError", False)
        text = str(result)
        if is_error:
            text = "❌ [MCP Error] " + text
        return text

    def list_resources(self) -> List[Dict]:
        """获取资源列表"""
        result = self._request("resources/list", {})
        return result.get("resources", [])

    def read_resource(self, uri: str) -> Dict:
        """读取资源"""
        return self._request("resources/read", {"uri": uri})

    def list_prompts(self) -> List[Dict]:
        """获取提示模板列表"""
        result = self._request("prompts/list", {})
        return result.get("prompts", [])

    def get_prompt(self, name: str, arguments: Dict = None) -> Dict:
        """获取提示模板内容"""
        return self._request("prompts/get", {
            "name": name,
            "arguments": arguments or {},
        })

    # ── JSON-RPC 核心 ─────────────────────────────────────────

    def _request(self, method: str, params: Dict) -> Dict:
        """发送 JSON-RPC 请求并等待响应"""
        with self._lock:
            self._request_id += 1
            req_id = self._request_id

        request = {
            "jsonrpc": "2.0",
            "id": req_id,
            "method": method,
            "params": params,
        }

        self._send(json.dumps(request, ensure_ascii=False))

        # 接收响应（最多等待 60 秒）
        skipped_notifications = 0
        deadline = time.time() + 60
        while time.time() < deadline:
            response_str = self.transport.receive(timeout_ms=5000)
            if response_str is None:
                continue

            try:
                response = json.loads(response_str)
            except json.JSONDecodeError as e:
                # 打印部分内容助调试（含编码问题排查）
                preview = response_str[:200]
                print(f"[MCP] JSON 解析失败 (id={req_id}): {e} raw={preview}", flush=True)
                continue

            # 无 id → 可能是通知，也可能是 transport 层注入的错误
            if "id" not in response:
                if "error" in response:
                    # Transport 层注入的错误标记（非 JSON-RPC 标准错误），立即抛出
                    err = response["error"]
                    raise MCPError(
                        code=err.get("code", -32000),
                        message=err.get("message", "Transport error"),
                        data=err.get("data"),
                    )
                skipped_notifications += 1
                if skipped_notifications <= 3:
                    method_name = response.get("method", "?")
                    print(f"[MCP] 跳过通知: {method_name}", flush=True)
                if skipped_notifications > 50:
                    print(f"[MCP] 警告: 已跳过 {skipped_notifications}+ 条通知，可能影响响应接收", flush=True)
                continue

            if response.get("id") != req_id:
                # 不是我们的响应，可能是队头阻塞的其他请求
                continue

            if "error" in response:
                err = response["error"]
                raise MCPError(
                    code=err.get("code", -1),
                    message=err.get("message", "Unknown error"),
                    data=err.get("data"),
                )

            return response.get("result", {})

        raise MCPError(-1, f"MCP 请求超时: {method}")

    def _notify(self, method: str, params: Dict):
        """发送 JSON-RPC 通知（无需响应）"""
        notification = {
            "jsonrpc": "2.0",
            "method": method,
            "params": params,
        }
        self._send(json.dumps(notification, ensure_ascii=False))

    def _send(self, message: str):
        """发送原始消息"""
        self.transport.send(message)

    # ── 便捷属性 ──────────────────────────────────────────────

    @property
    def server_name(self) -> str:
        return self._server_info.get("name", "unknown")

    @property
    def server_version(self) -> str:
        return self._server_info.get("version", "")

    @property
    def capabilities(self) -> Dict:
        return self._server_capabilities

    @property
    def is_connected(self) -> bool:
        return self._initialized and self.transport.is_connected
