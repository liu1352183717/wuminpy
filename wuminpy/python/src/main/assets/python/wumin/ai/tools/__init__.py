import re
"""工具模块入口 v2

统一导出:
  - get_all_tools(config) → 返回所有工具定义（静态 + 动态 + MCP）
  - execute_tool(name, args, config) → 执行指定工具
"""

from .registry import make_tools as make_static_tools
from .dynamic_loader import DynamicToolLoader

_loader = DynamicToolLoader()

# ── 工具定义缓存 ──────────────────────────────────────────────
# 首次构建后缓存结果，仅在 config 变化或 reload_tools 时失效
_tools_cache: dict = None          # 缓存的工具列表
_tools_cache_config_hash: int = 0  # 上次缓存的 config hash


def invalidate_tools_cache():
    """使工具缓存失效（供 reload_tools / 外部调用）"""
    global _tools_cache, _tools_cache_config_hash
    _tools_cache = None
    _tools_cache_config_hash = 0


def get_all_tools(config: dict) -> list:
    """返回所有工具的原始定义（供 build_tools 过滤用）— 带缓存

    工具优先级: 动态工具 > 静态工具 > MCP工具
    同名工具以高优先级版本为准（支持用户覆盖）。
    """
    global _tools_cache, _tools_cache_config_hash

    # 计算 config 哈希（忽略不可哈希的值如 nested dict）
    config_hash = hash(frozenset(
        (k, str(v)) for k, v in sorted(config.items())
        if isinstance(k, str)
    ))

    # 缓存命中：config 未变且未发生重载
    if _tools_cache is not None and config_hash == _tools_cache_config_hash:
        return _tools_cache

    static = make_static_tools(config)
    try:
        dynamic = _loader.load_tools()
    except Exception as e:
        print(f"[Tools] 动态工具加载失败: {e}", flush=True)
        dynamic = []

    # MCP 工具（最低优先级，除非匹配不到同名）
    mcp_tools = _get_mcp_tools()

    # 去重：动态 > 静态 > MCP
    seen = set()
    result = []
    for t in dynamic + static + mcp_tools:
        name = t.get("function", {}).get("name")
        if not name or not isinstance(name, str):
            continue
        if not re.match(r'^[a-zA-Z0-9_-]+$', name):
            continue
        if name not in seen:
            seen.add(name)
            result.append(t)

    # 更新缓存
    _tools_cache = result
    _tools_cache_config_hash = config_hash
    return result


def execute_tool(name: str, args: dict, config: dict) -> str:
    """执行工具，按优先级查找"""
    # 1. MCP 工具 (mcp__ 前缀)
    if name.startswith("mcp__"):
        return _execute_mcp_tool(name, args)

    # 2. 动态加载器
    if name in _loader.executors:
        try:
            return _loader.executors[name](args)
        except Exception as e:
            import traceback
            return f"❌ 动态工具执行出错:\n{traceback.format_exc()}"

    # 3. 静态执行器
    from .executor import call_tool
    result = call_tool(name, args, config)

    # reload_tools 需要让缓存失效
    if name == "reload_tools":
        invalidate_tools_cache()

    return result


# ── MCP 集成 ──────────────────────────────────────────────────

_mcp_manager = None


def _get_mcp_manager():
    """延迟初始化 MCP Server Manager"""
    global _mcp_manager
    if _mcp_manager is None:
        try:
            from ..mcp.server_manager import MCPServerManager
            _mcp_manager = MCPServerManager.get_instance()
            # 尝试加载配置
            from ..core.bridge import AIAgentBridge
            tools_dir = AIAgentBridge.getToolsDir()
            if tools_dir:
                import os
                config_path = os.path.join(tools_dir, "mcp_servers.json")
                _mcp_manager.set_config_path(config_path)
                _mcp_manager.connect_all()
        except Exception as e:
            print(f"[Tools] MCP 初始化失败: {e}", flush=True)
    return _mcp_manager


def _get_mcp_tools() -> list:
    """获取所有 MCP Server 的工具定义"""
    try:
        mgr = _get_mcp_manager()
        if mgr:
            return mgr.get_all_tools()
    except Exception as e:
        print(f"[Tools] MCP 工具获取失败: {e}", flush=True)
    return []


def _execute_mcp_tool(name: str, args: dict) -> str:
    """执行 MCP 工具 (mcp__<server>__<tool>)"""
    try:
        # 解析 mcp__server__tool_name
        parts = name.split("__", 2)
        if len(parts) < 3:
            return f"❌ 无效的 MCP 工具名: {name} (应为 mcp__<server>__<tool>)"

        server_name = parts[1]
        tool_name = parts[2]

        mgr = _get_mcp_manager()
        if mgr is None:
            return "❌ MCP Manager 未初始化"

        return mgr.call_tool(server_name, tool_name, args)

    except Exception as e:
        import traceback
        return f"❌ MCP 工具执行失败:\n{traceback.format_exc()}"
