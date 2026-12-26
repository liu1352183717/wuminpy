"""子代理执行器

支持从主 Agent 派生独立的子代理来执行只读式调查任务。
子代理在独立线程中运行，只暴露安全工具（文件读取、搜索、命令执行），
不暴露写操作和手机操控工具。
"""

import json
import threading
from concurrent.futures import ThreadPoolExecutor, as_completed

from ..core.config import get_ai_config
from ..llm import get_llm

# 子代理最大并发数
_MAX_WORKERS = 3

# 子代理可使用的工具白名单（只读 + 安全操作）
_SUBAGENT_TOOLS = {
    "read_file", "list_scripts", "list_directory", "directory_tree",
    "search_content", "search_files", "glob",
    "execute_command", "web_search", "web_fetch",
    "list_tools", "list_skills", "use_skill",
    "recall", "list_memories", "python_eval",
    "mcp_list_servers",
}

# MCP 工具前缀白名单（mcp__* 工具，只要不是写操作就允许）
_MCP_READ_PREFIXES = {
    "mcp__filesystem__read",
    "mcp__filesystem__list",
    "mcp__filesystem__search",
    "mcp__memory__read",
    "mcp__memory__search",
    "mcp__github__search",
    "mcp__github__get",
    "mcp__github__list",
}

# 子代理系统提示词
_SUBAGENT_PROMPT = """你是一个代码分析子代理，运行在 Android 设备上。
你的任务是完成主代理分配给你的调查/分析工作，然后返回简洁的结论。

规则:
- 你只能使用只读工具（文件读取、搜索、命令执行等），不能修改文件。
- 执行命令时要谨慎，只使用安全的命令（如 ls, cat, grep, find, git status/log/diff 等）。
- 完成后返回简洁的结论，包含关键发现和文件位置。
- 如果任务涉及多个独立方面，可以用编号列出结果。
- 使用中文回复。"""


def _parse_tool_arguments(arguments) -> dict:
    if isinstance(arguments, dict):
        return arguments
    if arguments is None or arguments == "":
        return {}
    try:
        parsed = json.loads(arguments)
        return parsed if isinstance(parsed, dict) else {}
    except (json.JSONDecodeError, TypeError):
        return {}


def _build_subagent_tools(config: dict) -> list:
    """构建子代理工具列表（仅白名单工具）"""
    from . import get_all_tools
    all_tools = get_all_tools(config)
    result = []
    for t in all_tools:
        name = t.get("function", {}).get("name", "")
        if name in _SUBAGENT_TOOLS:
            result.append(t)
        # MCP 工具: 允许只读操作
        elif name.startswith("mcp__"):
            # 检查是否在已知只读前缀中，或者通过启发式判断
            if _is_safe_mcp_tool(name):
                result.append(t)
    return result


def _is_safe_mcp_tool(name: str) -> bool:
    """判断 MCP 工具是否安全（只读）"""
    # 已知安全的只读前缀
    for prefix in _MCP_READ_PREFIXES:
        if name.startswith(prefix):
            return True
    # 启发式: 包含 read/list/search/get/find/query 的视为只读
    tool_part = name.split("__")[-1].lower() if "__" in name else name.lower()
    safe_keywords = ("read", "list", "search", "get", "find", "query", "status", "info")
    for kw in safe_keywords:
        if kw in tool_part:
            return True
    return False


def _run_subagent(task: str, config: dict, tools: list) -> str:
    """在独立线程中运行一个子代理任务"""
    try:
        client = get_llm(config)
        messages = [
            {"role": "system", "content": _SUBAGENT_PROMPT},
            {"role": "user", "content": task},
        ]

        from . import execute_tool
        import json as json_mod

        MAX_ROUNDS = 3  # 子代理最多 3 轮工具调用
        use_stream = config.get("stream", True) and getattr(client, "supports_streaming", False)

        for round_i in range(MAX_ROUNDS):
            try:
                if use_stream:
                    # 流式调用：累积内容块，提取最终 tool_calls
                    content_parts = []
                    tool_calls = []
                    for chunk in client.chat_stream(messages, tools):
                        if chunk.error:
                            return f"子代理 LLM 调用失败: {chunk.error}"
                        if chunk.content:
                            content_parts.append(chunk.content)
                        if chunk.tool_calls:
                            tool_calls = chunk.tool_calls
                        if chunk.is_done():
                            break
                    content = "".join(content_parts) if content_parts else None
                else:
                    response = client.chat(messages, tools=tools)
                    content = response.get("content", "")
                    tool_calls = response.get("tool_calls", [])
            except Exception as e:
                return f"子代理 LLM 调用失败: {e}"

            if not tool_calls:
                return content or "(子代理未返回内容)"

            # 执行工具调用
            assistant_msg = {"role": "assistant", "content": content}
            if tool_calls:
                assistant_msg["tool_calls"] = tool_calls
            messages.append(assistant_msg)

            for tc in tool_calls:
                tool_name = tc.get("function", {}).get("name", "")
                tool_args = _parse_tool_arguments(
                    tc.get("function", {}).get("arguments", "{}"))

                # 安全检查：只允许白名单工具或安全 MCP 工具
                if tool_name not in _SUBAGENT_TOOLS:
                    if tool_name.startswith("mcp__") and _is_safe_mcp_tool(tool_name):
                        tool_result = execute_tool(tool_name, tool_args, config)
                    else:
                        tool_result = f"❌ 子代理不允许使用工具: {tool_name}"
                else:
                    tool_result = execute_tool(tool_name, tool_args, config)

                messages.append({
                    "role": "tool",
                    "tool_call_id": tc.get("id", ""),
                    "content": tool_result,
                })

        return "⚠️ 子代理达到工具调用上限"

    except Exception as e:
        import traceback
        return f"子代理执行异常: {traceback.format_exc()[:500]}"


def run_subagent(task: str, **kwargs) -> str:
    """运行单个子代理任务

    Args:
        task: 子代理任务描述

    Returns:
        子代理的结论文本
    """
    if not task or not task.strip():
        return "❌ 子代理任务不能为空"

    config = get_ai_config()
    if not config.get("api_key"):
        return "❌ 请先配置 API Key"

    tools = _build_subagent_tools(config)
    if not tools:
        return "❌ 子代理无可用的工具"

    return _run_subagent(task.strip(), config, tools)


def run_subagents_parallel(tasks_json: str, **kwargs) -> str:
    """并行运行多个子代理任务

    Args:
        tasks_json: JSON 数组字符串，每个元素是任务描述字符串
                    例如: '["查找所有 .kt 文件", "分析 Git 状态"]'

    Returns:
        所有子代理结果的汇总
    """
    if not tasks_json or not tasks_json.strip():
        return "❌ 任务列表不能为空"

    try:
        tasks = json.loads(tasks_json)
    except json.JSONDecodeError:
        # 尝试当作单个任务处理
        return run_subagent(tasks_json)

    if not isinstance(tasks, list) or len(tasks) == 0:
        return "❌ 任务列表格式错误，应为 JSON 数组"

    if len(tasks) == 1:
        return run_subagent(tasks[0])

    config = get_ai_config()
    if not config.get("api_key"):
        return "❌ 请先配置 API Key"

    tools = _build_subagent_tools(config)
    if not tools:
        return "❌ 子代理无可用的工具"

    results = []
    max_workers = min(_MAX_WORKERS, len(tasks))

    with ThreadPoolExecutor(max_workers=max_workers) as executor:
        futures = {
            executor.submit(_run_subagent, str(t).strip(), config, tools): i
            for i, t in enumerate(tasks)
        }
        for future in as_completed(futures):
            idx = futures[future]
            try:
                result = future.result(timeout=60)  # 每个子代理最多 60 秒
                results.append((idx, result))
            except Exception as e:
                results.append((idx, f"❌ 子代理 {idx+1} 超时或异常: {e}"))

    # 按原始顺序排列
    results.sort(key=lambda x: x[0])
    lines = [f"📋 并行子代理结果 (共 {len(results)} 个):"]
    for i, (idx, result) in enumerate(results):
        task_preview = str(tasks[idx])[:50]
        lines.append(f"\n--- 任务 {i+1}: {task_preview} ---")
        lines.append(result)

    return "\n".join(lines)
