"""wumin.agent —— 自定义 MCP 工具的支持包（工具实现可放在 /sdcard/PYLibs）。

注册表：/sdcard/PYLibs/wumin_tools.json
{
  "tools": [
    {"name": "demo_echo", "description": "示例工具",
     "inputSchema": {"type": "object", "properties": {"text": {"type": "string"}}},
     "module": "wumin_tool_demo", "function": "run"}
  ]
}
"""
