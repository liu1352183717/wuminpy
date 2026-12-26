"""MCP (Model Context Protocol) 模块

为 AI Agent 提供标准 MCP 协议支持，可对接:
  - 文件系统 Server (@modelcontextprotocol/server-filesystem)
  - 数据库 Server (@modelcontextprotocol/server-sqlite)
  - GitHub Server (@modelcontextprotocol/server-github)
  - 内存/知识图谱 Server (@modelcontextprotocol/server-memory)
  - 浏览器自动化 Server (@modelcontextprotocol/server-puppeteer)
  - 任意自定义 MCP Server

用法:
    from ..mcp.server_manager import MCPServerManager
    mgr = MCPServerManager.get_instance()
    mgr.set_config_path("/path/to/mcp_servers.json")
    mgr.connect_all()
    tools = mgr.get_all_tools()
"""

from .client import MCPClient, MCPError
from .stdio_transport import StdioTransport
from .sse_transport import SSETransport
from .server_manager import MCPServerManager
