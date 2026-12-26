"""工具执行器

静态定义的工具（文件操作、脚本执行、日志读取等）的执行逻辑。
动态加载的工具在 dynamic_loader.py 中处理。
"""

import json
import os
import re
import traceback
from ..core.bridge import get_scripts_dir, run_script, _get_cached
from ..skills.loader import _skill_loader
from ..core.bridge import JavaClass


def _git_backup(filepath: str) -> None:
    """如果文件在 git 仓库中，自动提交备份（安全网）"""
    import subprocess
    try:
        repo_dir = os.path.dirname(os.path.abspath(filepath))
        # 向上查找 .git 目录
        while repo_dir and repo_dir != os.path.dirname(repo_dir):
            if os.path.isdir(os.path.join(repo_dir, ".git")):
                break
            repo_dir = os.path.dirname(repo_dir)
        if not repo_dir or not os.path.isdir(os.path.join(repo_dir, ".git")):
            return  # 不在 git 仓库中

        rel = os.path.relpath(filepath, repo_dir)
        subprocess.run(
            ["git", "-C", repo_dir, "add", rel],
            capture_output=True, timeout=5
        )
        subprocess.run(
            ["git", "-C", repo_dir, "commit", "-m",
             f"auto: backup before AI edit — {os.path.basename(filepath)}"],
            capture_output=True, timeout=5
        )
    except Exception:
        pass  # git 不可用时静默跳过


def call_tool(name: str, args: dict, config: dict) -> str:
    """执行指定的静态工具 — O(1) 字典调度

    Args:
        name: 工具名称
        args: 工具参数 dict
        config: AI 配置（用于权限检查）

    Returns:
        工具执行结果文本
    """
    handler = _TOOL_MAP.get(name)
    if handler is None:
        return f"❌ 未知工具: {name}"
    try:
        # smart_remember / smart_recall 需要 config 参数
        if name in ("smart_remember", "smart_recall"):
            return handler(args, config)
        return handler(args)
    except Exception as e:
        return f"❌ {name} 执行失败: {e}"


def _create_file(args: dict) -> str:
    from .sandbox import validate_path
    path = args.get("file_path", "")
    if not os.path.isabs(path):
        scripts_dir = get_scripts_dir()
        path = os.path.join(scripts_dir, path)
    # 沙箱检查
    safe, reason = validate_path(path, for_write=True)
    if not safe:
        return f"🛡️ 安全限制: {reason}"
    _git_backup(path)
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "w", encoding="utf-8") as f:
        f.write(args.get("content", ""))
    return f"✅ 文件已写入: {path}"


def _read_file(args: dict) -> str:
    from .sandbox import validate_path
    path = args.get("file_path", "")
    if not os.path.isabs(path):
        scripts_dir = get_scripts_dir()
        path = os.path.join(scripts_dir, path)
    # 沙箱检查（读操作限制更松）
    safe, reason = validate_path(path, for_write=False)
    if not safe:
        return f"🛡️ 安全限制: {reason}"
    if not os.path.exists(path):
        return f"❌ 文件不存在: {path}"

    # 检查文件大小，超过 1MB 拒绝完整读取
    file_size = os.path.getsize(path)
    MAX_SIZE = 1_048_576  # 1 MiB
    if file_size > MAX_SIZE:
        return f"❌ 文件过大 ({file_size / 1048576:.1f} MB)，请使用 head/tail/range 参数分段读取"

    try:
        with open(path, "r", encoding="utf-8", errors="replace") as f:
            lines = f.readlines()
    except Exception as e:
        return f"❌ 读取文件失败: {e}"

    head = args.get("head")
    tail = args.get("tail")
    range_str = args.get("range")

    if range_str is not None:
        # range 格式: "A-B" (1-indexed, inclusive)
        try:
            parts = str(range_str).split("-")
            start = int(parts[0]) - 1
            end = int(parts[1]) if len(parts) > 1 else start + 1
            start = max(0, start)
            end = min(len(lines), end)
            selected = lines[start:end]
            return f"[行 {start+1}-{end} / 共 {len(lines)} 行]\n" + "".join(selected)
        except (ValueError, IndexError):
            return f"❌ range 参数格式错误，应为 'A-B' (如 '1-50')"

    if head is not None:
        n = int(head)
        selected = lines[:n]
        suffix = f"\n... (仅显示前 {n} 行，共 {len(lines)} 行)" if n < len(lines) else ""
        return "".join(selected) + suffix

    if tail is not None:
        n = int(tail)
        selected = lines[-n:]
        prefix = f"(仅显示后 {n} 行，共 {len(lines)} 行)\n" if n < len(lines) else ""
        return prefix + "".join(selected)

    # 默认：完整返回，但限制行数
    MAX_LINES = 2000
    if len(lines) > MAX_LINES:
        return "".join(lines[:MAX_LINES]) + f"\n... (文件共 {len(lines)} 行，已截断，使用 head/tail/range 参数查看更多)"
    return "".join(lines)


# ── 文件探索工具（委托给 builtin_helpers 统一实现） ──────────

# 复用 builtin_helpers 中的常量（供 _find_definition 使用）
from .builtin_helpers import _SKIP_DIRS, _BINARY_EXT


def _search_content(args: dict) -> str:
    """委托给 builtin_helpers.search_content"""
    from .builtin_helpers import search_content
    return search_content(**args)


def _search_files(args: dict) -> str:
    """委托给 builtin_helpers.search_files"""
    from .builtin_helpers import search_files
    return search_files(**args)


def _glob(args: dict) -> str:
    """委托给 builtin_helpers.glob_search"""
    from .builtin_helpers import glob_search
    return glob_search(**args)


def _directory_tree(args: dict) -> str:
    """委托给 builtin_helpers.directory_tree"""
    from .builtin_helpers import directory_tree
    return directory_tree(**args)


def _list_directory(args: dict) -> str:
    """委托给 builtin_helpers.list_directory"""
    from .builtin_helpers import list_directory
    return list_directory(**args)


def _list_scripts() -> str:
    scripts_dir = get_scripts_dir()
    if not os.path.exists(scripts_dir):
        return "脚本目录不存在"
    files = sorted([f for f in os.listdir(scripts_dir) if f.endswith(".py")])
    return "\n".join(files) if files else "目录为空"


def _exec_script(args: dict) -> str:
    path = args.get("file_path", "")
    result = run_script(path)
    return result or "脚本已提交执行"


def _read_logs(args: dict) -> str:
    limit = int(args.get("limit", 50))
    bridge = _get_cached("com.wumin.ai.AIAgentBridge")
    raw = bridge.getRecentLogs(limit)
    logs = json.loads(raw) if raw else []
    if not logs:
        return "暂无日志"
    lines = [
        f"{'❌' if e.get('isError') else 'ℹ️'} {e.get('text', '')}"
        for e in logs
    ]
    return "\n".join(lines)


def _python_eval(args: dict) -> str:
    """执行 Python 表达式，允许标准库 import。

    安全限制：禁止 os.system/subprocess/os.chmod/os.remove 等危险操作。
    允许 import math, json, re, datetime, collections, itertools, random 等标准库。
    """
    import math, json as _json, re as _re, datetime as _dt
    import collections as _col, itertools as _it, random as _rand

    code = args.get("code", "")
    local_ns = {}

    # 安全内置：排除危险函数
    safe_builtins = {
        k: v for k, v in __builtins__.items()
        if k not in ("exec", "eval", "compile", "open", "input",
                      "__import__", "breakpoint")
    }
    # 允许安全的 __import__ 用于标准库
    def _safe_import(name, *args, **kwargs):
        allowed = (
            "math", "json", "re", "datetime", "collections", "itertools",
            "random", "functools", "operator", "statistics", "hashlib",
            "base64", "binascii", "struct", "io", "csv", "string",
            "textwrap", "typing", "enum", "dataclasses", "copy",
            "pathlib", "os.path", "shutil", "tempfile", "glob",
            "fnmatch", "urllib.parse", "html", "xml.etree.ElementTree",
            "zipfile", "tarfile", "gzip",
        )
        if name in allowed or name.startswith(tuple(allowed)):
            return __import__(name, *args, **kwargs)
        raise ImportError(f"导入 {name} 不被允许（仅限标准库中的安全模块）")

    safe_builtins["__import__"] = _safe_import
    # DO NOT add "open" — file I/O must go through sandbox.validate_path
    # via the create_file/read_file tools, not through python_eval.

    try:
        exec(code, {"__builtins__": safe_builtins}, local_ns)
    except Exception as e:
        return f"❌ 执行错误: {e}"

    result = local_ns.get("result") or local_ns.get("_")
    if result is None and local_ns:
        for v in reversed(list(local_ns.values())):
            result = v
            break
    return str(result) if result is not None else "(无返回值)"


def _list_skills() -> str:
    skills = _skill_loader.scan_skills()
    if not skills:
        return "暂无可用技能"
    lines = [
        f"- {s['id']}: {s.get('description', '无描述')}"
        for s in skills
    ]
    return "\n".join(lines)


def _use_skill(args: dict) -> str:
    skill_id = args.get("skill_name", "")
    if not skill_id:
        return "请指定技能名称"
    return _skill_loader.get_skill_content(skill_id)


def _open_app(args: dict) -> str:
    pkg = args.get("package_name", "")
    if not pkg:
        return "❌ 请提供 package_name"
    return _get_cached('com.wumin.ai.AIAgentBridge').openApp(pkg)


# ── 记忆系统 (v2: 支持 priority/scope/expires/tags) ──────────

def _remember(args: dict) -> str:
    """保存扩展记忆"""
    key = args.get("key", "")
    content = args.get("content", "")
    category = args.get("category", "general")

    # 构建元数据
    meta = {}
    for field in ("priority", "scope", "expires"):
        if field in args and args[field]:
            meta[field] = args[field]
    if "tags" in args and args["tags"]:
        tags_str = args["tags"]
        if isinstance(tags_str, str):
            tags = [t.strip() for t in tags_str.split(",") if t.strip()]
            if tags:
                meta["tags"] = tags

    meta_json = json.dumps(meta) if meta else "{}"

    try:
        bridge = _get_cached("com.wumin.ai.AIMemoryStore")
        return bridge.rememberExt(key, content, category, meta_json)
    except Exception as e:
        return f"ERROR: remember 不可用 - {e}"


def _recall(args: dict) -> str:
    key = args.get("key", "")
    if not key:
        return "❌ key 不能为空"
    try:
        bridge = _get_cached("com.wumin.ai.AIMemoryStore")
        return bridge.recall(key)
    except Exception as e:
        return f"ERROR: recall 不可用 - {e}"


def _forget(args: dict) -> str:
    key = args.get("key", "")
    if not key:
        return "❌ key 不能为空"
    results = []
    try:
        bridge = _get_cached("com.wumin.ai.AIMemoryStore")
        results.append(str(bridge.forget(key)))
    except Exception as e:
        results.append(f"ERROR: 键值记忆删除不可用 - {e}")

    try:
        from .vector_utils import delete_embedding
        if _vector_memory_exists(key):
            delete_embedding(key)
            results.append(f"🧠 已删除同名向量记忆: {key}")
    except Exception as e:
        results.append(f"ERROR: 向量记忆删除不可用 - {e}")

    return "\n".join(results)


def _list_memories(args: dict) -> str:
    category = args.get("category", "")
    tag = args.get("tag", "")
    try:
        if tag:
            bridge = _get_cached("com.wumin.ai.AIMemoryStore")
            return bridge.searchByTag(tag)
        return _list_all_memory_sources(category)
    except Exception as e:
        return f"ERROR: listMemories 不可用 - {e}"


def _list_all_memory_sources(category: str = "") -> str:
    category = (category or "").strip()
    category_lower = category.lower()
    file_items = []
    vector_items = []

    try:
        bridge = _get_cached("com.wumin.ai.AIMemoryStore")
        file_items = _json_array(str(bridge.listAll()))
        for item in file_items:
            item["source"] = "file"
    except Exception:
        file_items = []

    try:
        bridge = _get_cached("com.wumin.ai.AIAgentBridge")
        vector_items = _json_array(str(bridge.listAllMemories()))
        for item in vector_items:
            item["source"] = "vector"
    except Exception:
        vector_items = []

    items = file_items + vector_items
    if category_lower:
        items = [
            item for item in items
            if str(item.get("category", "")).lower() == category_lower
        ]

    if not items:
        suffix = f"（分类: {category}）" if category else ""
        return f"📋 暂无记忆{suffix}"

    items.sort(key=lambda item: _memory_updated_at(item), reverse=True)
    file_count = sum(1 for item in items if item.get("source") == "file")
    vector_count = sum(1 for item in items if item.get("source") == "vector")
    title = f"📋 记忆列表 (共 {len(items)} 条: 键值 {file_count}, 向量 {vector_count})"
    if category:
        title += f" | 分类: {category}"

    lines = [title]
    for item in items[:80]:
        source = "键值" if item.get("source") == "file" else "向量"
        key = item.get("id") or item.get("key") or "?"
        cat = item.get("category", "general")
        text = item.get("summary") or item.get("preview") or item.get("text") or ""
        preview = str(text).replace("\n", " ")[:120]
        updated = _memory_updated_at(item)
        updated_text = f" | {updated}" if updated else ""
        lines.append(f"• [{source}] {key} [{cat}]{updated_text}: {preview}")

    if len(items) > 80:
        lines.append(f"... 还有 {len(items) - 80} 条未显示")
    return "\n".join(lines)


def _vector_memory_exists(memory_id: str) -> bool:
    try:
        bridge = _get_cached("com.wumin.ai.AIAgentBridge")
        memories = _json_array(str(bridge.listAllMemories()))
        return any(str(item.get("id", "")) == memory_id for item in memories)
    except Exception:
        return False


def _json_array(raw: str) -> list:
    try:
        data = json.loads(raw or "[]")
        return data if isinstance(data, list) else []
    except Exception:
        return []


def _memory_updated_at(item: dict) -> int:
    value = item.get("updated_at") or item.get("last_accessed") or 0
    try:
        return int(value)
    except Exception:
        return 0


def _list_tools() -> str:
    from . import _loader
    return _loader.list_tools()


def _reload_tools() -> str:
    from . import _loader
    count_before = len(_loader.tool_definitions)
    _loader.reload()
    count_after = len(_loader.tool_definitions)
    return f"✅ 工具已重新加载（{count_before} → {count_after} 个工具）"


# ── Plan 审批系统 ──────────────────────────────────────────────

def _submit_plan(args: dict) -> str:
    from .plan_executor import submit_plan as _sp
    return _sp(
        plan=args.get("plan", ""),
        steps=args.get("steps", "[]"),
        summary=args.get("summary", ""),
    )


def _revise_plan(args: dict) -> str:
    from .plan_executor import revise_plan as _rp
    return _rp(
        reason=args.get("reason", ""),
        remaining_steps=args.get("remaining_steps", "[]"),
        summary=args.get("summary", ""),
    )


def _mark_step_complete(args: dict) -> str:
    from .plan_executor import mark_step_complete as _msc
    return _msc(
        step_id=args.get("step_id", ""),
        result=args.get("result", ""),
        notes=args.get("notes", ""),
    )


def _get_plan_status(args: dict) -> str:
    from .plan_executor import get_plan_status as _gps
    return _gps()


# ── Todo 跟踪 ──────────────────────────────────────────────────

def _todo_write(args: dict) -> str:
    """管理会话级任务列表"""
    from .todo_tracker import update_todos
    todos_json = args.get("todos", "[]")
    try:
        todos = json.loads(todos_json) if isinstance(todos_json, str) else todos_json
    except json.JSONDecodeError:
        return "❌ todos 格式错误，应为 JSON 数组"
    return update_todos(todos)


# ── 分支选择 ──────────────────────────────────────────────────

def _ask_choice(args: dict) -> str:
    """弹出分支选择器，暂停等待用户选择"""
    from .choice_handler import ask_choice as _ac
    return _ac(
        question=args.get("question", ""),
        options=args.get("options", "[]"),
        allow_custom=args.get("allow_custom", False),
    )


# ── 精确编辑 ──────────────────────────────────────────────────

def _edit_file(args: dict) -> str:
    """SEARCH/REPLACE 编辑单个文件"""
    path = args.get("path", "")
    search = args.get("search", "")
    replace = args.get("replace", "")

    if not path:
        return "❌ path 不能为空"
    if not search:
        return "❌ search 不能为空"

    # 路径规范化
    if not os.path.isabs(path):
        scripts_dir = get_scripts_dir()
        path = os.path.join(scripts_dir, path)

    if not os.path.exists(path):
        return f"❌ 文件不存在: {path}"

    try:
        with open(path, "r", encoding="utf-8") as f:
            content = f.read()
    except Exception as e:
        return f"❌ 读取文件失败: {e}"

    # 检查 search 是否唯一
    count = content.count(search)
    if count == 0:
        return f"❌ 未找到匹配文本。请检查 search 内容是否与文件中完全一致（含空白）。\n文件: {path}"
    if count > 1:
        # 显示每个匹配的位置预览
        lines = content.split("\n")
        positions = []
        for i, line in enumerate(lines):
            if search in line:
                preview = line.strip()[:80]
                positions.append(f"  行 {i+1}: {preview}")
        return (
            f"❌ search 文本在文件中出现了 {count} 次（必须唯一）。\n"
            f"文件: {path}\n匹配位置:\n" + "\n".join(positions[:5]) +
            ("\n..." if len(positions) > 5 else "")
        )

    # 执行替换
    _git_backup(path)
    new_content = content.replace(search, replace, 1)
    try:
        with open(path, "w", encoding="utf-8") as f:
            f.write(new_content)
    except Exception as e:
        return f"❌ 写入文件失败: {e}"

    return f"✅ 编辑成功: {path}\n已替换 1 处匹配"


def _multi_edit(args: dict) -> str:
    """跨文件批量 SEARCH/REPLACE"""
    edits_json = args.get("edits", "[]")
    try:
        edits = json.loads(edits_json) if isinstance(edits_json, str) else edits_json
    except json.JSONDecodeError:
        return "❌ edits 格式错误，应为 JSON 数组"

    if not edits:
        return "❌ edits 不能为空"

    # 第一阶段：验证所有编辑
    errors = []
    file_contents = {}

    for i, edit in enumerate(edits):
        path = edit.get("path", "")
        search = edit.get("search", "")
        replace = edit.get("replace", "")

        if not path:
            errors.append(f"编辑 #{i+1}: path 不能为空")
            continue
        if not search:
            errors.append(f"编辑 #{i+1}: search 不能为空")
            continue

        if not os.path.isabs(path):
            scripts_dir = get_scripts_dir()
            path = os.path.join(scripts_dir, path)

        if path not in file_contents:
            if not os.path.exists(path):
                errors.append(f"编辑 #{i+1}: 文件不存在 {path}")
                continue
            try:
                with open(path, "r", encoding="utf-8") as f:
                    file_contents[path] = f.read()
            except Exception as e:
                errors.append(f"编辑 #{i+1}: 读取失败 {path}: {e}")
                continue

        content = file_contents[path]
        count = content.count(search)
        if count == 0:
            errors.append(f"编辑 #{i+1}: 未找到匹配文本 in {path}")
        elif count > 1:
            errors.append(f"编辑 #{i+1}: search 出现 {count} 次（必须唯一）in {path}")

    if errors:
        return "❌ 验证失败，所有编辑未写入:\n" + "\n".join(errors)

    # 第二阶段：按序写入（同一文件多次编辑按序累积）
    file_writes = {}  # path → accumulated content
    for edit in edits:
        path = edit.get("path", "")
        search = edit.get("search", "")
        replace = edit.get("replace", "")
        if not os.path.isabs(path):
            scripts_dir = get_scripts_dir()
            path = os.path.join(scripts_dir, path)

        if path not in file_writes:
            file_writes[path] = file_contents[path]
        current = file_writes[path]
        # 在当前累积内容上替换（支持同文件多次编辑）
        if search in current:
            current = current.replace(search, replace, 1)
        file_writes[path] = current

    # 写回文件
    write_errors = []
    for path, content in file_writes.items():
        _git_backup(path)
        try:
            with open(path, "w", encoding="utf-8") as f:
                f.write(content)
        except Exception as e:
            write_errors.append(f"写入失败 {path}: {e}")

    if write_errors:
        return "❌ 写入阶段失败（部分文件可能已修改）:\n" + "\n".join(write_errors)

    files_done = list(file_writes.keys())
    return f"✅ 批量编辑成功: {len(edits)} 处编辑 / {len(files_done)} 个文件\n" + "\n".join(f"  - {f}" for f in files_done)


# ── MCP 管理工具 ──────────────────────────────────────────────

def _mcp_list_servers() -> str:
    """列出所有 MCP Server 状态"""
    try:
        from ..mcp.server_manager import MCPServerManager
        mgr = MCPServerManager.get_instance()
        return mgr.list_servers()
    except Exception as e:
        return f"❌ MCP Manager 错误: {e}"


def _mcp_connect(args: dict) -> str:
    """连接 MCP Server"""
    server_name = args.get("server_name", "").strip()
    try:
        from ..mcp.server_manager import MCPServerManager
        mgr = MCPServerManager.get_instance()

        if server_name:
            success = mgr.reconnect_server(server_name)
            if success:
                return f"✅ 已连接 MCP Server: {server_name}"
            else:
                return f"❌ 连接失败: {server_name}"
        else:
            results = mgr.connect_all()
            if not results:
                return "⚠️ 没有可连接的 MCP Server（请先用 mcp_add_server 添加配置）"
            connected = sum(1 for v in results.values() if v)
            failed = len(results) - connected
            return f"📡 MCP 连接完成: {connected} 成功, {failed} 失败"
    except Exception as e:
        return f"❌ MCP 连接异常: {e}"


def _mcp_disconnect(args: dict) -> str:
    """断开 MCP Server"""
    server_name = args.get("server_name", "").strip()
    try:
        from ..mcp.server_manager import MCPServerManager
        mgr = MCPServerManager.get_instance()

        if server_name:
            mgr.disconnect_server(server_name)
            return f"✅ 已断开 MCP Server: {server_name}"
        else:
            mgr.disconnect_all()
            return "✅ 已断开所有 MCP Server"
    except Exception as e:
        return f"❌ MCP 断开异常: {e}"


def _mcp_add_server(args: dict) -> str:
    """添加 MCP Server 配置"""
    name = args.get("name", "").strip()
    transport = args.get("transport", "stdio").strip()

    if not name:
        return "❌ Server 名称不能为空"
    if transport not in ("stdio", "sse", "streamable-http"):
        return f"❌ 不支持的 transport 类型: {transport}（支持 stdio/sse/streamable-http）"

    try:
        from ..mcp.server_manager import MCPServerManager
        mgr = MCPServerManager.get_instance()

        # 构建配置
        cfg = {
            "name": name,
            "transport": transport,
            "enabled": True,
        }

        if transport == "stdio":
            command = args.get("command", "").strip()
            args_json = args.get("args", "[]")
            try:
                cmd_args = json.loads(args_json) if isinstance(args_json, str) else args_json
            except json.JSONDecodeError:
                return "❌ args 格式错误，应为 JSON 数组（如 '[\"-y\", \"@modelcontextprotocol/server-filesystem\"]'）"

            if not command:
                return "❌ stdio 模式需要 command 参数（如 npx / python / uvx）"
            cfg["command"] = command
            cfg["args"] = cmd_args

        elif transport in ("sse", "streamable-http"):
            url = _normalize_mcp_remote_url(
                args.get("url", "") or args.get("ip", "") or args.get("host", "")
            )
            if not url:
                return "❌ sse 模式需要 url/ip/host 参数"
            if not name:
                name = _make_mcp_server_name(url)
                cfg["name"] = name
            cfg["url"] = url

            headers_json = args.get("headers", "{}")
            try:
                headers = json.loads(headers_json) if isinstance(headers_json, str) else headers_json
                if headers:
                    cfg["headers"] = headers
            except json.JSONDecodeError:
                pass

        # 保存配置
        existing = mgr.load_config()
        # 检查是否已存在同名配置
        existing = [s for s in existing if s.get("name") != name]
        existing.append(cfg)
        mgr.save_config(existing)

        # 自动连接
        success = mgr.connect_server(cfg)

        if success:
            return f"✅ MCP Server 已添加并连接: {name} ({transport})"
        else:
            return f"⚠️ MCP Server 配置已保存，但连接失败: {name}。请检查 command/url 是否正确。"

    except Exception as e:
        return f"❌ 添加 MCP Server 失败: {e}"


def _normalize_mcp_remote_url(value) -> str:
    """Accept a plain IP/host and expand it to the app's default MCP SSE URL."""
    from urllib.parse import urlparse, urlunparse

    text = str(value or "").strip()
    if not text:
        return ""
    if "://" not in text:
        text = "http://" + text

    parsed = urlparse(text)
    if not parsed.hostname:
        return text

    netloc = parsed.hostname
    if parsed.port is not None:
        netloc += f":{parsed.port}"
    else:
        netloc += ":3000"
    path = parsed.path if parsed.path and parsed.path != "/" else "/sse"
    return urlunparse((parsed.scheme or "http", netloc, path, "", parsed.query, ""))


def _make_mcp_server_name(url: str) -> str:
    from urllib.parse import urlparse
    import re

    host = urlparse(url).hostname or "mcp"
    return "remote-" + re.sub(r"[^A-Za-z0-9]+", "-", host).strip("-")


# ── 代码审查 ──────────────────────────────────────────────────

def _review(args: dict) -> str:
    from .review_agent import run_review, run_review_on_text
    code = args.get("code", "")
    if code and code.strip():
        return run_review_on_text(
            code_text=code,
            language=args.get("language", ""),
            focus=args.get("task", ""),
            review_type="general",
        )
    return run_review(
        task=args.get("task", ""),
        repo_path=args.get("repo_path", ""),
        file_path=args.get("file_path", ""),
    )


def _security_review(args: dict) -> str:
    from .review_agent import run_security_review, run_review_on_text
    code = args.get("code", "")
    if code and code.strip():
        return run_review_on_text(
            code_text=code,
            language=args.get("language", ""),
            focus=args.get("task", ""),
            review_type="security",
        )
    return run_security_review(
        task=args.get("task", ""),
        repo_path=args.get("repo_path", ""),
        file_path=args.get("file_path", ""),
    )


# ── 文件信息 ──────────────────────────────────────────────────

def _get_file_info(args: dict) -> str:
    path = args.get("path", "")
    if not os.path.isabs(path):
        scripts_dir = get_scripts_dir()
        path = os.path.join(scripts_dir, path)
    if not os.path.exists(path):
        return f"❌ 文件不存在: {path}"

    try:
        stat = os.stat(path)
        size = stat.st_size
        mtime = stat.st_mtime
        import datetime
        mtime_str = datetime.datetime.fromtimestamp(mtime).strftime("%Y-%m-%d %H:%M:%S")

        lines = [
            f"📄 {os.path.basename(path)}",
            f"路径: {path}",
            f"大小: {_format_size(size)}",
            f"修改时间: {mtime_str}",
        ]

        # 如果是文本文件，统计行数
        ext = os.path.splitext(path)[1].lower()
        _BINARY = {".apk", ".jar", ".so", ".o", ".png", ".jpg", ".mp3", ".mp4", ".zip", ".dex"}
        if ext not in _BINARY and size < 10 * 1024 * 1024:  # 小于 10MB
            try:
                with open(path, "r", encoding="utf-8", errors="ignore") as f:
                    line_count = sum(1 for _ in f)
                lines.append(f"行数: {line_count}")
            except Exception:
                pass

        return "\n".join(lines)
    except Exception as e:
        return f"❌ 获取文件信息失败: {e}"


def _format_size(size: int) -> str:
    if size < 1024:
        return f"{size} B"
    elif size < 1024 * 1024:
        return f"{size / 1024:.1f} KB"
    elif size < 1024 * 1024 * 1024:
        return f"{size / (1024 * 1024):.1f} MB"
    else:
        return f"{size / (1024 * 1024 * 1024):.2f} GB"


# ── 智能记忆（向量化存储） ─────────────────────────────────────

def _smart_remember(args: dict, config: dict) -> str:
    """保存智能记忆（优先远程语义向量，失败则使用本地轻量向量）"""
    from .vector_utils import store_text, get_embedding_with_source

    content = args.get("content", "")
    category = args.get("category", "note")
    tags_str = args.get("tags", "")
    summary = args.get("summary", "")

    if not content:
        return "❌ content 不能为空"

    # 生成唯一 key
    import time as _time
    key = f"{category}_{int(_time.time() * 1000)}"

    # 先尝试向量存储：远程 embedding 不可用时会生成本地轻量向量
    emb_error = None
    try:
        emb, source, emb_error = get_embedding_with_source(content, config)
        store_id = f"local_{key}" if source == "local" else key
        sid = store_text(
            category=category,
            text=content,
            embedding=emb,
            id=store_id,
            summary=summary if summary else None,
        )
        if isinstance(sid, str) and sid.startswith("ERROR:"):
            raise RuntimeError(sid)
        count = _count_embeddings(category)
        source_label = "本地轻量向量" if source == "local" else "远程语义向量"
        warning = f"\n⚠️ 远程嵌入不可用，已使用本地向量: {emb_error}" if source == "local" and emb_error else ""
        return f"✅ 已保存智能记忆: {sid}\n模式: {source_label}\n分类: {category} | 标签: {tags_str}\n该分类现有 {count} 条记忆{warning}"
    except RuntimeError as e:
        emb_error = str(e)
    except Exception as e:
        emb_error = str(e)

    # 降级：使用文件存储（不需要 embedding）
    try:
        bridge = _get_cached("com.wumin.ai.AIMemoryStore")
        meta = json.dumps({"tags": tags_str.split(",") if tags_str else []})
        result = bridge.rememberExt(
            key, content, category,
            json.dumps({"priority": "medium", "tags": tags_str.split(",") if tags_str else []})
        )
        return f"⚠️ 向量存储不可用（{emb_error}），已降级保存到文件: {key}\n✅ {result}"
    except Exception as e2:
        return f"❌ 保存失败:\n- 向量存储: {emb_error}\n- 文件存储: {e2}"


def _smart_recall(args: dict, config: dict) -> str:
    """语义搜索知识库；向量不可用时降级为本地关键词召回。"""
    from .vector_utils import search_similar, get_embedding_with_source, get_local_embedding

    query = args.get("query", "")
    category = args.get("category", "")
    top_k = min(int(args.get("top_k", 3)), 5)  # 强制最大 5 条

    if not query:
        return "❌ query 不能为空"

    try:
        emb, source, emb_error = get_embedding_with_source(query, config)
        results = search_similar(emb, category if category else None, top_k)
        if results and isinstance(results[0], dict) and results[0].get("error"):
            raise RuntimeError(results[0].get("error"))

        if not results:
            if source == "remote":
                local_results = search_similar(
                    get_local_embedding(query),
                    category if category else None,
                    top_k
                )
                if local_results and isinstance(local_results[0], dict) and local_results[0].get("error"):
                    raise RuntimeError(local_results[0].get("error"))
                if local_results:
                    results = local_results
                    source = "local"
                    emb_error = "远程向量未命中，已切换到本地向量"
                else:
                    return _fallback_smart_recall(query, category, top_k, "向量库未命中")
            else:
                reason = emb_error if source == "local" else "向量库未命中"
                return _fallback_smart_recall(query, category, top_k, reason)

        # Touch accessed memories (decay tracking)
        for r in results:
            try:
                _touch_memory(r.get("id", ""))
            except Exception:
                pass

        lines = []
        total_chars = 0
        MAX_TOTAL_CHARS = 2000  # 严格限制总输出

        for i, r in enumerate(results):
            score_pct = int(r.get("score", 0) * 100)
            summary = r.get("summary", "")[:150]
            text = r.get("text", "")[:200]
            line = f"[{score_pct}%] {summary}"
            if total_chars + len(line) + len(text) < MAX_TOTAL_CHARS:
                lines.append(line)
                if text and text != summary:
                    lines.append(f"  {text}")
                total_chars += len(line) + len(text)
            else:
                break

        source_label = "本地轻量向量" if source == "local" else "远程语义向量"
        warning = f"\n⚠️ 远程嵌入不可用，已使用本地向量: {emb_error}" if source == "local" and emb_error else ""
        header = f"🔍 {source_label}找到 {len(results)} 条相关记忆（显示前 {len(lines)//2 + 1} 条，≤{MAX_TOTAL_CHARS}字）:"
        if warning:
            header += warning
        return header + "\n" + "\n".join(lines)
    except Exception as e:
        return _fallback_smart_recall(query, category, top_k, str(e))


def _fallback_smart_recall(query: str, category: str = "", top_k: int = 3, reason: str = "") -> str:
    """Embedding 不可用时，从文件记忆中做轻量关键词评分召回。"""
    try:
        bridge = _get_cached("com.wumin.ai.AIMemoryStore")
        raw = bridge.listAll()
        memories = json.loads(str(raw) if raw else "[]")
    except Exception as e:
        return f"❌ 检索失败: {reason or e}（本地记忆降级也不可用: {e}）"

    if not memories:
        return "📭 暂无可检索的本地记忆"

    tokens = _memory_query_tokens(query)
    query_lower = query.lower()
    category_lower = category.lower().strip()
    ranked = []

    for item in memories:
        item_category = str(item.get("category", "")).lower()
        if category_lower and item_category != category_lower:
            continue

        key = str(item.get("id", ""))
        summary = str(item.get("summary", ""))
        text = str(item.get("text", ""))
        searchable = {
            "key": key.lower(),
            "category": item_category,
            "summary": summary.lower(),
            "text": text.lower(),
        }

        score = 0.0
        if query_lower:
            if query_lower in searchable["key"]:
                score += 8
            if query_lower in searchable["category"]:
                score += 5
            if query_lower in searchable["summary"]:
                score += 6
            if query_lower in searchable["text"]:
                score += 4

        for token in tokens:
            if token in searchable["key"]:
                score += 4
            if token in searchable["category"]:
                score += 3
            if token in searchable["summary"]:
                score += 2
            if token in searchable["text"]:
                score += 1

        try:
            score += float(item.get("weight", 1.0)) * 0.25
        except Exception:
            score += 0.25

        if score > 0:
            ranked.append((score, item))

    if not ranked:
        return f"📭 未找到匹配 '{query}' 的本地记忆\n⚠️ 向量检索不可用: {reason}"

    ranked.sort(key=lambda pair: pair[0], reverse=True)
    lines = [
        f"⚠️ 向量检索不可用，已使用本地关键词召回: {reason}",
        f"🔍 找到 {len(ranked)} 条相关记忆（显示前 {min(top_k, len(ranked))} 条）:",
    ]
    for score, item in ranked[:top_k]:
        key = item.get("id", "?")
        cat = item.get("category", "general")
        text = item.get("text") or item.get("summary", "")
        preview = text[:220] + ("..." if len(text) > 220 else "")
        lines.append(f"[{score:.1f}] {key} [{cat}]: {preview}")
    return "\n".join(lines)


def _memory_query_tokens(query: str) -> list:
    query = (query or "").lower().strip()
    if not query:
        return []

    tokens = re.findall("[a-z0-9_]+|[\u4e00-\u9fff]+", query)
    expanded = []
    for token in tokens:
        expanded.append(token)
        if re.fullmatch("[\u4e00-\u9fff]{3,}", token):
            expanded.extend(token[i:i + 2] for i in range(len(token) - 1))

    seen = set()
    result = []
    for token in expanded:
        if token and token not in seen:
            seen.add(token)
            result.append(token)
    return result


def _touch_memory(memory_id: str):
    """记录记忆被访问（用于衰退权重更新）"""
    try:
        _get_cached("com.wumin.ai.AIAgentBridge").touchMemory(memory_id)
    except Exception:
        pass


def _count_embeddings(category: str = None) -> int:
    try:
        from .vector_utils import count_embeddings
        return count_embeddings(category)
    except Exception:
        return 0


# ── 符号查找 ─────────────────────────────────────────────────

_KW = {
    "class", "def", "interface", "fun", "val", "var", "object",
    "enum", "data class", "sealed class", "abstract class",
}

def _find_definition(args: dict) -> str:
    """在代码库中查找符号的定义位置"""
    import fnmatch as _fn
    name = args.get("name", "")
    search_root = args.get("path") or get_scripts_dir()
    file_pattern = args.get("file_pattern", "")

    if not name:
        return "❌ name 不能为空"
    if not os.path.isdir(search_root):
        # Try to find project root from scripts_dir
        p = get_scripts_dir()
        if p and os.path.isdir(p):
            search_root = p
        else:
            return f"❌ 目录不存在: {search_root}"

    matches = []
    seen_files = 0
    MAX_RESULTS = 30

    for root, dirs, files in os.walk(search_root):
        dirs[:] = [d for d in dirs if d not in _SKIP_DIRS and not d.startswith(".")]
        for filename in files:
            if seen_files >= 500:
                break
            if file_pattern and not _fn.fnmatch(filename, file_pattern):
                continue
            ext = os.path.splitext(filename)[1].lower()
            if ext in _BINARY_EXT or ext == ".jar":
                continue
            filepath = os.path.join(root, filename)
            seen_files += 1
            try:
                with open(filepath, "r", encoding="utf-8", errors="ignore") as f:
                    for i, line in enumerate(f):
                        stripped = line.strip()
                        # Match various definition patterns
                        hit = False
                        if any(stripped.startswith(k + " ") for k in _KW):
                            # Extract the symbol name after the keyword
                            parts = stripped.split()
                            for j, p in enumerate(parts):
                                if p in _KW and j + 1 < len(parts):
                                    candidate = parts[j + 1].rstrip("(:{<")
                                    if candidate.lower() == name.lower():
                                        hit = True
                                        break
                        if not hit and name.lower() in stripped.lower():
                            # Secondary: substring match in definition-like lines
                            rel = os.path.relpath(filepath, search_root)
                            ctx = stripped[:120]
                            matches.append(f"{rel}:{i+1}: {ctx}")
                            if len(matches) >= MAX_RESULTS:
                                break
            except Exception:
                continue
        if len(matches) >= MAX_RESULTS:
            break

    if not matches:
        return f"未找到 '{name}' 的定义 (扫描 {seen_files} 个文件)"
    return "\n".join(matches[:MAX_RESULTS])


# ── O(1) 工具调度表（模块末尾，所有 handler 已定义） ──────────

def _create_skill(args: dict) -> str:
    """创建新技能：在 skills/ 目录下生成 SKILL.md"""
    name = (args.get("name", "") or "").strip()
    description = (args.get("description", "") or "").strip()
    content = (args.get("content", "") or "").strip()
    version = (args.get("version", "") or "1.0").strip()

    if not name:
        return "❌ name 不能为空"
    if not content:
        return "❌ content 不能为空"

    # 将 name 转换为安全的目录名（只保留字母数字、连字符、下划线）
    import re
    safe_name = re.sub(r"[^a-zA-Z0-9_\\-.]", "_", name).strip("_")
    if not safe_name:
        safe_name = "custom_skill"

    from ..core.bridge import get_skills_dir
    skills_dir = get_skills_dir()
    if not skills_dir or not os.path.isdir(skills_dir):
        return "❌ 技能目录不可用"

    skill_dir = os.path.join(skills_dir, safe_name)
    os.makedirs(skill_dir, exist_ok=True)

    skill_md = os.path.join(skill_dir, "SKILL.md")

    # 构建带 YAML front matter 的内容
    desc_escaped = description.replace('"', '\\"')
    front_matter = f"---\nname: {name}\ndescription: \"{desc_escaped}\"\nversion: {version}\n---\n\n"
    full_content = front_matter + content

    try:
        with open(skill_md, "w", encoding="utf-8") as f:
            f.write(full_content)
    except Exception as e:
        return f"❌ 写入失败: {e}"

    return (
        f"✅ 技能已创建: {name}\n"
        f"路径: skills/{safe_name}/SKILL.md\n"
        f"版本: {version}\n"
        f"AI 可通过 use_skill(skill_name=\"{safe_name}\") 加载此技能"
    )


_TOOL_MAP = {
    "create_file":       _create_file,
    "read_file":         _read_file,
    "list_scripts":      lambda a: _list_scripts(),
    "execute_script":    _exec_script,
    "read_logs":         _read_logs,
    "python_eval":       _python_eval,
    "list_skills":       lambda a: _list_skills(),
    "use_skill":         _use_skill,
    "open_app":          _open_app,
    "remember":          _remember,
    "recall":            _recall,
    "forget":            _forget,
    "list_memories":     _list_memories,
    "list_tools":        lambda a: _list_tools(),
    "reload_tools":      lambda a: _reload_tools(),
    "submit_plan":       _submit_plan,
    "revise_plan":       _revise_plan,
    "mark_step_complete": _mark_step_complete,
    "get_plan_status":   _get_plan_status,
    "todo_write":        _todo_write,
    "ask_choice":        _ask_choice,
    "edit_file":         _edit_file,
    "multi_edit":        _multi_edit,
    "search_content":    _search_content,
    "search_files":      _search_files,
    "glob":              _glob,
    "directory_tree":    _directory_tree,
    "list_directory":    _list_directory,
    "mcp_list_servers":  lambda a: _mcp_list_servers(),
    "mcp_connect":       _mcp_connect,
    "mcp_disconnect":    _mcp_disconnect,
    "mcp_add_server":    _mcp_add_server,
    "review":            _review,
    "security_review":   _security_review,
    "get_file_info":     _get_file_info,
    "find_definition":   _find_definition,
    "smart_remember":    _smart_remember,
    "smart_recall":      _smart_recall,
    "create_skill":      _create_skill,
}
