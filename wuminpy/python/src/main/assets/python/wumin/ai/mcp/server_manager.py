"""MCP Server 管理器

管理多个 MCP Server 的生命周期:
  - 启动/停止 Server
  - 自动重连
  - 健康检查
  - 配置文件管理

配置文件格式 (mcp_servers.json，存储在 ai_tools 目录):
{
  "servers": [
    {
      "name": "filesystem",
      "transport": "stdio",
      "command": "npx",
      "args": ["-y", "@modelcontextprotocol/server-filesystem", "/sdcard"],
      "env": {},
      "enabled": true
    },
    {
      "name": "remote-tools",
      "transport": "sse",
      "url": "http://192.168.1.100:3000/sse",
      "headers": {"Authorization": "Bearer xxx"},
      "enabled": true
    }
  ]
}
"""

import json
import os
import time
import threading
from typing import Dict, List, Optional
from concurrent.futures import ThreadPoolExecutor, as_completed

from .client import MCPClient, MCPError
from .stdio_transport import StdioTransport
from .sse_transport import SSETransport


class MCPServerState:
    """单个 MCP Server 的运行状态"""
    def __init__(self, config: Dict):
        self.config = config
        self.name = config.get("name", "unknown")
        self.transport_type = config.get("transport", "stdio")
        self.enabled = config.get("enabled", True)
        self.client: Optional[MCPClient] = None
        self.tools: List[Dict] = []
        self.connected = False
        self.last_error: str = ""
        self.last_connect_time: float = 0


class MCPServerManager:
    """MCP Server 管理器（全局单例）"""

    _instance: Optional["MCPServerManager"] = None

    @classmethod
    def get_instance(cls) -> "MCPServerManager":
        if cls._instance is None:
            cls._instance = cls()
        return cls._instance

    def __init__(self):
        self._servers: Dict[str, MCPServerState] = {}
        self._config_path: str = ""
        self._lock = threading.Lock()

    # ── 配置管理 ──────────────────────────────────────────────

    def set_config_path(self, path: str):
        self._config_path = path

    def load_config(self) -> List[Dict]:
        """加载服务器配置"""
        if not self._config_path or not os.path.exists(self._config_path):
            return self._get_default_config()

        try:
            with open(self._config_path, "r", encoding="utf-8") as f:
                config = json.load(f)
            return config.get("servers", [])
        except Exception as e:
            print(f"[MCP Manager] 加载配置失败: {e}", flush=True)
            return self._get_default_config()

    def save_config(self, servers: List[Dict]):
        """保存服务器配置"""
        if not self._config_path:
            return

        config = {"servers": servers}
        os.makedirs(os.path.dirname(self._config_path), exist_ok=True)
        try:
            with open(self._config_path, "w", encoding="utf-8") as f:
                json.dump(config, f, indent=2, ensure_ascii=False)
        except Exception as e:
            print(f"[MCP Manager] 保存配置失败: {e}", flush=True)

    def _get_default_config(self) -> List[Dict]:
        """返回默认配置（内置 MCP Server）"""
        return []

    # ── 生命周期管理 ──────────────────────────────────────────

    def connect_all(self) -> Dict[str, bool]:
        """并行连接所有已启用的 Server，避免单个 Server 超时拖慢全局"""
        configs = self.load_config()
        results = {}

        enabled = [cfg for cfg in configs if cfg.get("enabled", True)]
        if not enabled:
            return results

        print(f"[MCP Manager] 开始并行连接 {len(enabled)} 个 Server...", flush=True)
        with ThreadPoolExecutor(max_workers=min(len(enabled), 4)) as executor:
            futures = {executor.submit(self.connect_server, cfg): cfg for cfg in enabled}
            for future in as_completed(futures):
                cfg = futures[future]
                name = cfg.get("name", "")
                try:
                    # 单 server 最长等待 8 秒，超时则标记失败
                    results[name] = future.result(timeout=8)
                except Exception as e:
                    results[name] = False
                    print(f"[MCP Manager] ❌ {name}: {e}", flush=True)

        return results

    def connect_server(self, config: Dict) -> bool:
        """连接单个 MCP Server"""
        name = config.get("name", "")
        if not name:
            return False

        with self._lock:
            # 如果已连接，先断开
            if name in self._servers and self._servers[name].connected:
                self.disconnect_server(name)

            state = MCPServerState(config)
            self._servers[name] = state

        try:
            transport = self._create_transport(config)
            if transport is None:
                state.last_error = f"不支持的 transport 类型: {config.get('transport')}"
                return False

            if not transport.connect():
                state.last_error = "传输层连接失败"
                return False

            client = MCPClient(transport, client_name="wumin-ai-agent")
            client.initialize()

            # 获取工具列表
            state.tools = client.list_tools()
            state.client = client
            state.connected = True
            state.last_connect_time = time.time()
            state.last_error = ""

            print(f"[MCP Manager] ✅ 已连接 {name}: {len(state.tools)} 个工具", flush=True)
            return True

        except MCPError as e:
            state.last_error = f"MCP 错误: {e.message}"
            print(f"[MCP Manager] ❌ {name}: {state.last_error}", flush=True)
            return False
        except Exception as e:
            state.last_error = str(e)
            print(f"[MCP Manager] ❌ {name}: {e}", flush=True)
            return False

    def disconnect_server(self, name: str):
        """断开单个 Server"""
        with self._lock:
            if name in self._servers:
                state = self._servers[name]
                if state.client:
                    try:
                        state.client.close()
                    except Exception:
                        pass
                state.connected = False
                state.client = None
                state.tools = []

    def disconnect_all(self):
        """断开所有 Server"""
        with self._lock:
            for name in list(self._servers.keys()):
                self.disconnect_server(name)
            self._servers.clear()

    def reconnect_server(self, name: str) -> bool:
        """重新连接单个 Server"""
        with self._lock:
            if name not in self._servers:
                return False
            config = self._servers[name].config
        self.disconnect_server(name)
        return self.connect_server(config)

    # ── 工具查询 ──────────────────────────────────────────────

    def get_all_tools(self) -> List[Dict]:
        """获取所有已连接 Server 的工具列表（OpenAI function 格式）

        Returns:
            [{"type": "function", "function": {"name": "mcp__server__tool", ...}}]
        """
        import re as _re
        all_tools = []
        with self._lock:
            for name, state in self._servers.items():
                if not state.connected:
                    continue
                # 清洗 server 名称：只保留 [a-zA-Z0-9_-]，避免 URL 中的 / : . 等导致
                # 工具名 mcp__<name>__<tool> 被 tools/__init__.py 的名称正则拒绝
                safe_name = _re.sub(r'[^a-zA-Z0-9_-]', '_', name).strip('_')
                if not safe_name:
                    safe_name = "mcp"
                for tool in state.tools:
                    mcp_name = f"mcp__{safe_name}__{tool.get('name', 'unknown')}"
                    all_tools.append({
                        "type": "function",
                        "function": {
                            "name": mcp_name,
                            "description": f"[MCP:{name}] {tool.get('description', '')}",
                            "parameters": tool.get("inputSchema", {
                                "type": "object",
                                "properties": {},
                            }),
                        },
                        "_mcp_server": safe_name,
                        "_mcp_tool": tool.get("name", ""),
                    })
        return all_tools

    def call_tool(self, name: str, tool_name: str, arguments: Dict) -> str:
        """调用指定 MCP Server 的工具

        Args:
            name: server 名称（原始名称或安全名称均可）
            tool_name: 工具名称
        """
        with self._lock:
            # 查找 server 时先用原始名称匹配，否则在所有 server 中找 safe_name
            match = self._servers.get(name)
            if match is None:
                import re as _re
                for orig_name, st in self._servers.items():
                    safe = _re.sub(r'[^a-zA-Z0-9_-]', '_', orig_name).strip('_')
                    if safe == name:
                        match = st
                        name = orig_name
                        break
            if match is None:
                return f"❌ MCP Server '{name}' 未连接"
            state = match
            if not state.connected or state.client is None:
                return f"❌ MCP Server '{name}' 未连接 (error: {state.last_error})"

        try:
            return state.client.call_tool(tool_name, arguments)
        except MCPError as e:
            return f"❌ MCP 调用失败 [{name}/{tool_name}]: {e.message}"
        except Exception as e:
            return f"❌ 调用异常 [{name}/{tool_name}]: {e}"

    # ── 状态查询 ──────────────────────────────────────────────

    def get_status(self) -> List[Dict]:
        """获取所有 Server 的状态摘要"""
        status = []
        with self._lock:
            for name, state in self._servers.items():
                status.append({
                    "name": name,
                    "transport": state.transport_type,
                    "connected": state.connected,
                    "tools_count": len(state.tools),
                    "error": state.last_error,
                })
        return status

    def list_servers(self) -> str:
        """格式化输出所有 Server 状态"""
        configs = self.load_config()
        lines = ["📡 MCP Server 状态:"]
        for cfg in configs:
            name = cfg.get("name", "?")
            enabled = cfg.get("enabled", True)
            transport = cfg.get("transport", "?")
            state = self._servers.get(name)
            if state and state.connected:
                lines.append(f"  ✅ {name} ({transport}) — {len(state.tools)} 工具")
            elif not enabled:
                lines.append(f"  ⏸️ {name} ({transport}) — 已禁用")
            elif state and state.last_error:
                lines.append(f"  ❌ {name} ({transport}) — {state.last_error[:60]}")
            else:
                lines.append(f"  ⬜ {name} ({transport}) — 未连接")
        if not configs:
            lines.append("  (无已配置的 MCP Server)")
        return "\n".join(lines)

    # ── 内部 ──────────────────────────────────────────────────

    def _create_transport(self, config: Dict):
        """根据配置创建 Transport"""
        transport_type = config.get("transport", "stdio")

        if transport_type == "stdio":
            command = config.get("command", "")
            args = config.get("args", [])
            if not command:
                return None
            full_command = [command] + args
            env = config.get("env") or None
            cwd = config.get("cwd") or None
            return StdioTransport(full_command, env=env, cwd=cwd)

        elif transport_type in ("sse", "streamable-http"):
            url = config.get("url", "")
            if not url:
                return None
            headers = config.get("headers") or None
            # 5s connect + 30s read: 本地 MCP 的大 JSON 响应需要足够 read 时间
            return SSETransport(url, headers=headers, timeout_sec=30)

        return None
