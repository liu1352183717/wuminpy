"""AI Agent 主入口 v3

运行在独立进程 (PythonAIAgentService) 中，轮询任务队列，
通过统一的 LLM 层 (llm/__init__.py) 调用不同 Provider。

v3 新增:
  - Plan 审批系统（submit_plan → 暂停 → 用户决策 → 继续）
  - 分支选择（ask_choice → 暂停 → 用户选择 → 继续）
  - Todo 跟踪
  - 工具并行执行
  - SEARCH/REPLACE 精确编辑
"""

import sys
import json
import os as _os
import time
import traceback
from concurrent.futures import ThreadPoolExecutor, as_completed

from .core.bridge import (
    send_status, send_result, send_chunk, pop_next_task, get_scripts_dir,
    JavaClass, send_tool_history, send_extra, is_task_cancelled,
    clear_task_cancelled,
)
from .core.config import get_ai_config, get_max_tool_rounds, SYSTEM_PROMPT
from .llm import get_llm
from .tools import get_all_tools, execute_tool

# ── 暂停/恢复状态 ──────────────────────────────────────────────
# 当 Plan 审批或 Choice 暂停时，保存当前任务状态

_paused_state: dict = None  # {task_id, messages, tool_names_used, pause_type, pause_data}
_session_authorized_tools = set()

# ── 步进控制 ──────────────────────────────────────────────────
CIRCUIT_BREAKER_STEPS = 10    # 超过此步数暂停询问用户（低于 MAX_TOOL_ROUNDS=15）
MAX_TOOL_OUTPUT = 8000        # 单次工具输出最大字符数

# ── WakeLock 管理 ──────────────────────────────────────────────

def _acquire_wakelock():
    """获取 CPU WakeLock 防止息屏中断 Agent 处理"""
    try:
        JavaClass("com.wumin.ai.AIAgentBridge").acquireWakeLock()
    except Exception:
        pass

# ── 状态持久化（崩溃恢复） ────────────────────────────────────

def _get_state_file():
    """获取 Agent 状态持久化文件路径（应用私有目录，非世界可读）"""
    import os as _os
    try:
        bridge = JavaClass("com.wumin.ai.AIAgentBridge")
        # Use getToolsDir() which points to app-private storage
        base = bridge.getToolsDir()
        if base and _os.path.isdir(base):
            return _os.path.join(base, "..", ".agent_state.json")
    except Exception:
        pass
    # Fallback to app-private
    try:
        ActivityThread = JavaClass("android.app.ActivityThread")
        ctx = ActivityThread.currentApplication()
        if ctx:
            return _os.path.join(str(ctx.getFilesDir()), ".agent_state.json")
    except Exception:
        pass
    return "/data/data/com.wumin.wuminpy/files/.agent_state.json"

def _save_agent_state(task_id: str, messages: list, tool_names: list):
    """保存当前 Agent 状态到文件（崩溃恢复用）"""
    try:
        state = {
            "task_id": task_id,
            "messages": messages,
            "tool_names": tool_names,
            "timestamp": time.time(),
        }
        with open(_get_state_file(), "w") as f:
            json.dump(state, f)
    except Exception:
        pass  # 保存失败不影响主流程

def _load_agent_state() -> dict:
    """尝试加载上次崩溃前的 Agent 状态"""
    try:
        path = _get_state_file()
        if _os and _os.path.exists(path):
            with open(path, "r") as f:
                state = json.load(f)
            # 状态超过 30 分钟则丢弃
            if time.time() - state.get("timestamp", 0) < 1800:
                return state
    except Exception:
        pass
    return None

def _clear_agent_state():
    """清理持久化状态文件"""
    try:
        path = _get_state_file()
        if _os and _os.path.exists(path):
            _os.remove(path)
    except Exception:
        pass


def _send_tool_history(task_id: str, messages: list):
    """从 messages 列表中提取工具交互消息，发送给 Java 侧存入历史记录。

    提取规则：收集所有：
    - 带 tool_calls 的 assistant 消息
    - role="tool" 的消息（工具执行结果）
    """
    tool_msgs = []
    for m in messages:
        role = m.get("role", "")
        if role == "assistant" and m.get("tool_calls"):
            # 保留 tool_calls，content 截断到 200 字符防膨胀
            tc = m["tool_calls"]
            content = (m.get("content") or "")[:200]
            tool_msgs.append({
                "role": "assistant",
                "content": content,
                "tool_calls": tc,
            })
        elif role == "tool":
            tool_msgs.append({
                "role": "tool",
                "tool_call_id": m.get("tool_call_id", ""),
                "content": (m.get("content") or "")[:2000],  # 限制单条 tool 结果
            })
    if tool_msgs:
        send_tool_history(task_id, json.dumps(tool_msgs, ensure_ascii=False))


# ── 反思循环（经验学习） ──────────────────────────────────────

def _reflect_on_task(task_id: str, messages: list, tool_names: list, config: dict):
    """任务完成后的反思：总结教训，存入知识库。

    仅在工具使用 ≥ 3 次时才触发（小任务不反思）。
    静默执行，不显示在 UI 上。
    """
    try:
        # 提取任务描述：取第一条用户消息
        user_text = ""
        for m in messages:
            if m.get("role") == "user":
                user_text = m.get("content", "")[:300]
                break

        if not user_text:
            return

        # 提取最后一条 AI 回复作为总结
        ai_summary = ""
        for m in reversed(messages):
            if m.get("role") == "assistant" and m.get("content"):
                ai_summary = m["content"][:500]
                break

        # 构建反思提示词
        prompt = (
            "你刚刚完成了以下任务，请用 2-3 句话总结你的经验，然后调用 smart_remember 存入经验库：\n\n"
            f"任务: {user_text}\n"
            f"使用的工具: {', '.join(tool_names[:10])}\n"
            f"结果: {ai_summary}\n\n"
            "请回答: 1) 遇到了什么错误/困难？ 2) 如何解决的？ 3) 提取一条通用规则。\n"
            "然后立即调用 smart_remember(content=你的总结, category='reflection', tags='auto-reflection') 保存。"
        )

        # 发送反思任务到队列（作为新任务）
        reflect_id = f"reflect_{task_id}"
        try:
            task_json = json.dumps({
                "id": reflect_id,
                "task": prompt,
                "history": "[]",
                "type": "reflection",
            })
            JavaClass("com.wumin.ai.AIAgentBridge").pushTask(task_json)
            print(f"[Agent] 反思任务已入队: {reflect_id}", flush=True)
        except Exception:
            pass  # 反思失败不影响主流程

    except Exception:
        pass  # 反思失败不影响主流程


def _release_wakelock():
    """释放 CPU WakeLock"""
    try:
        JavaClass("com.wumin.ai.AIAgentBridge").releaseWakeLock()
    except Exception:
        pass


def _truncate_output(result: str) -> str:
    """截断过长的工具输出，防止上下文溢出"""
    if len(result) <= MAX_TOOL_OUTPUT:
        return result
    head = result[:MAX_TOOL_OUTPUT // 2]
    tail = result[-(MAX_TOOL_OUTPUT // 2):]
    return (
        f"{head}\n\n... (输出过长，已截断。原始 {len(result)} 字符，"
        f"显示前 {len(head)} + 后 {len(tail)} 字符) ...\n\n{tail}"
    )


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


def process_task(task_id: str, user_text: str, history_json: str):
    """处理单次用户请求（可能涉及多轮工具调用）

    支持 Plan/Choice 暂停-恢复和工具并行执行。

    Args:
        task_id: 本次请求唯一 ID
        user_text: 用户输入文本
        history_json: 历史消息 JSON 字符串 (OpenAI 格式)
    """
    global _paused_state

    if _paused_state and is_task_cancelled(_paused_state.get("task_id", "")):
        cancelled_id = _paused_state.get("task_id", task_id)
        _paused_state = None
        _release_wakelock()
        clear_task_cancelled(cancelled_id)
        send_result(cancelled_id, "已停止当前 AI 对话", tools_used="[]")
        return

    # ── 检查是否为决策恢复任务 ────────────────────────────────
    decision = _parse_decision(user_text)
    if decision:
        if decision.get("type") == "tool_decision":
            _handle_tool_decision_task(task_id, decision)
            return

        result = _handle_decision(decision)
        if result:
            # 决策处理成功，需要继续执行
            if _paused_state:
                state = _paused_state
                _paused_state = None
                original_task_id = state.get("task_id", task_id)
                # 恢复执行：将决策结果注入 messages
                resumed_messages = state.get("messages", [])
                resumed_tool_names = state.get("tool_names_used", [])
                # 添加决策结果作为 tool 消息
                resume_msg = {
                    "role": "tool",
                    "tool_call_id": state.get("pause_tool_call_id", "decision"),
                    "content": result,
                }
                resumed_messages.append(resume_msg)
                # 继续循环，但跳过 LLM 调用的第一轮思考
                _continue_processing(
                    original_task_id, resumed_messages,
                    state.get("tools_definitions", []),
                    state.get("config", {}),
                    resumed_tool_names,
                )
                return
        else:
            # 决策导致取消
            original_task_id = _paused_state.get("task_id", task_id) if _paused_state else task_id
            _release_wakelock()
            send_result(original_task_id, result or "操作已取消", tools_used="[]")
            _paused_state = None
            return

    # ── 正常处理 ──────────────────────────────────────────────
    config = get_ai_config()
    if not config.get("api_key"):
        send_result(task_id, "❌ 请先在 AI 配置中填写 API Key", tools_used="[]")
        return

    if _is_new_session_history(history_json):
        _clear_session_tool_authorizations()

    # Acquire WakeLock to prevent sleep during processing
    _acquire_wakelock()

    tools_definitions = build_tools(config)
    messages = build_messages(history_json, user_text)

    # 如果有活跃计划，注入下步指令
    plan_context = _get_plan_context()
    if plan_context:
        messages[0]["content"] += "\n" + plan_context

    # 注入 Todo 状态
    todo_context = _get_todo_context()
    if todo_context:
        messages[0]["content"] += "\n" + todo_context

    _continue_processing(task_id, messages, tools_definitions, config, [])


def _continue_processing(task_id: str, messages: list,
                         tools_definitions: list, config: dict,
                         tool_names_used: list):
    """执行 LLM 调用循环（可恢复）"""
    global _paused_state

    client = get_llm(config)
    use_stream = config.get("stream", True) and client.supports_streaming

    max_rounds = get_max_tool_rounds()
    for round_i in range(max_rounds):
        if _check_cancelled(task_id, tool_names_used):
            return

        # ── 调用 LLM ──────────────────────────────────────────
        status_text = f"正在思考… (第{round_i + 1}轮)" if round_i > 0 else "正在思考…"
        send_status(task_id, status_text)

        try:
            if use_stream:
                full_content_parts = []
                final_tool_calls = []

                for chunk in client.chat_stream(messages, tools_definitions):
                    if _check_cancelled(task_id, tool_names_used):
                        return

                    if chunk.error:
                        err_msg = f"❌ {chunk.error}"
                        send_result(task_id, err_msg, tools_used=json.dumps(
                            tool_names_used, ensure_ascii=False))
                        return

                    if chunk.content:
                        full_content_parts.append(chunk.content)
                        send_chunk(task_id, chunk.content)

                    if chunk.tool_calls:
                        final_tool_calls = chunk.tool_calls

                    if chunk.is_done():
                        break

                full_content = "".join(full_content_parts) if full_content_parts else None
                response_tool_calls = final_tool_calls

            else:
                if _check_cancelled(task_id, tool_names_used):
                    return
                response = client.chat(messages, tools=tools_definitions)
                full_content = response.get("content")
                response_tool_calls = response.get("tool_calls", [])

                if full_content:
                    send_chunk(task_id, full_content)

        except Exception as e:
            err = traceback.format_exc()
            print(f"[Agent] LLM 调用失败:\n{err}", flush=True)
            _send_tool_history(task_id, messages)
            send_result(task_id, f"❌ AI 调用失败:\n{str(e)[:300]}",
                        tools_used=json.dumps(tool_names_used, ensure_ascii=False))
            return

        # ── 判断是否有工具调用 ───────────────────────────────
        if _check_cancelled(task_id, tool_names_used):
            return

        if not response_tool_calls:
            _release_wakelock()
            _clear_agent_state()
            _send_tool_history(task_id, messages)
            send_result(task_id, "", tools_used=json.dumps(
                tool_names_used, ensure_ascii=False))
            # ── 反思循环：任务完成后总结经验 ─────────────
            if len(tool_names_used) >= 3:
                _reflect_on_task(task_id, messages, tool_names_used, config)
            return

        # ── 添加 assistant 消息 ──────────────────────────────
        assistant_msg = {"role": "assistant", "content": full_content}
        if response_tool_calls:
            assistant_msg["tool_calls"] = response_tool_calls
        messages.append(assistant_msg)

        # ── 分析工具依赖并决定串行/并行 ────────────────────────
        tool_results = _execute_tools(response_tool_calls, config, task_id, tool_names_used)

        for pending_tc, pending_result in tool_results:
            if pending_result == "[TOOL_AUTH_PENDING]":
                _paused_state = {
                    "task_id": task_id,
                    "messages": messages,
                    "tools_definitions": tools_definitions,
                    "config": config,
                    "tool_names_used": tool_names_used,
                    "pause_type": "tool_auth",
                    "pause_tool_call_id": pending_tc.get("id", ""),
                    "pending_tool_call": pending_tc,
                }
                send_status(task_id, "等待用户授权工具执行...")
                return
            if pending_result == "[TASK_CANCELLED]":
                return

        if _check_cancelled(task_id, tool_names_used):
            return

        # Persist state after tool execution (crash recovery)
        _save_agent_state(task_id, messages, tool_names_used)

        # ── Circuit breaker: pause after N steps ──────────────
        if len(tool_names_used) >= CIRCUIT_BREAKER_STEPS:
            _release_wakelock()
            _send_tool_history(task_id, messages)
            send_result(task_id,
                f"⚠️ 已执行 {len(tool_names_used)} 步工具调用，达到自动暂停阈值。"
                "请检查进展，如需继续请重新发送消息。",
                tools_used=json.dumps(tool_names_used, ensure_ascii=False))
            return

        # ── 工具结果汇总 ──────────────────────────────────
        for tc, result in tool_results:
            tc_name = tc.get("function", {}).get("name", "?")
            rlen = len(result)
            preview = result[:120].replace("\n", "\\n")
            print(f"[Agent] 工具返回 {tc_name}: {rlen} 字符 → {preview}", flush=True)

        # ── 工具结果回填 ──────────────────────────────────
        if _check_cancelled(task_id, tool_names_used):
            return

        for tc, result in tool_results:
            truncated = _truncate_output(result)
            messages.append({
                "role": "tool",
                "tool_call_id": tc.get("id", ""),
                "content": truncated,
            })

            # 检查是否需要暂停
            if "[PLAN_SUBMITTED]" in result or "[CHOICE_PENDING]" in result:
                tc_id = tc.get("id", "")
                pause_type = "plan" if "[PLAN_SUBMITTED]" in result else "choice"
                _paused_state = {
                    "task_id": task_id,
                    "messages": messages,
                    "tools_definitions": tools_definitions,
                    "config": config,
                    "tool_names_used": tool_names_used,
                    "pause_type": pause_type,
                    "pause_tool_call_id": tc_id,
                }
                # 不发送 send_result，因为还没结束
                send_status(task_id, "⏸️ 等待用户决策...")
                print(f"[Agent] 任务 {task_id} 已暂停 ({pause_type})，等待用户决策", flush=True)
                return

        time.sleep(0.05)

    # 超过最大轮数
    _release_wakelock()
    _clear_agent_state()
    _send_tool_history(task_id, messages)
    send_result(
        task_id,
        "⚠️ 已达到工具调用上限，请重新发送消息。",
        tools_used=json.dumps(tool_names_used, ensure_ascii=False),
    )


def _execute_tools(tool_calls: list, config: dict, task_id: str,
                   tool_names_used: list) -> list:
    """执行工具调用，自动分析依赖并决定串行/并行

    规则:
    - submit_plan / ask_choice 始终最后执行（其他工具先跑）
    - 无依赖的工具并行执行
    - 有依赖的串行执行
    - 写操作（edit_file, create_file, multi_edit）之间串行
    """
    results = []

    # 分离暂停类工具（PLAN/CHOICE）和非暂停类
    pause_tools = []
    normal_tools = []
    for tc in tool_calls:
        name = tc.get("function", {}).get("name", "")
        if name in ("submit_plan", "ask_choice"):
            pause_tools.append(tc)
        else:
            normal_tools.append(tc)

    # 先执行普通工具
    if normal_tools:
        if _can_parallelize(normal_tools):
            names = [tc.get("function", {}).get("name", "") for tc in normal_tools]
            send_status(task_id, f"🔧 并行执行: {', '.join(names)}")
            results.extend(_execute_parallel(normal_tools, config, task_id, tool_names_used))
        else:
            for tc in normal_tools:
                results.append((tc, _execute_single_tool(tc, config, task_id, tool_names_used)))

    # 最后执行暂停类工具（确保前面的操作已完成）
    for tc in pause_tools:
        results.append((tc, _execute_single_tool(tc, config, task_id, tool_names_used)))

    return results


def _can_parallelize(tool_calls: list) -> bool:
    """判断工具调用是否可以并行执行。

    不能并行的条件：
    1. 只有一个工具
    2. 包含写操作（避免数据竞争）
    3. 包含需要 Java bridge 的工具（worker 线程 classloader 有问题）
    """
    if len(tool_calls) <= 1:
        return False

    # 只包含真正有副作用的写操作；recall/forget/list_memories 是只读记忆操作
    WRITE_TOOLS = {"edit_file", "create_file", "multi_edit", "execute_script",
                   "execute_command", "git_commit", "remember", "open_app"}

    for tc in tool_calls:
        name = tc.get("function", {}).get("name", "")
        if name in WRITE_TOOLS or _is_sensitive_tool_name(name) or _is_java_bridge_tool(name):
            return False

    return True


def _is_java_bridge_tool(name: str) -> bool:
    """检查工具是否依赖 Java bridge（不能在 worker 线程执行）"""
    try:
        from .tools import _loader
        cfg = None
        for c in _loader.tools_config:
            if c.get("name") == name:
                cfg = c
                break
        if cfg:
            exec_type = cfg.get("executor", {}).get("type", "")
            return exec_type in ("java_static", "java_bridge")
    except Exception:
        pass
    # 找不到配置 → 视为纯 Python 工具，允许并行
    return False


def _execute_parallel(tool_calls: list, config: dict, task_id: str,
                      tool_names_used: list) -> list:
    """并行执行工具调用（仅限纯 Python 工具）"""
    results = [None] * len(tool_calls)

    def _run(idx, tc):
        tool_name = tc.get("function", {}).get("name", "")
        tool_call_id = tc.get("id", "")
        tool_names_used.append(tool_name)
        tool_args = _parse_tool_arguments(
            tc.get("function", {}).get("arguments", "{}"))

        # 发送启动消息，让 Java 侧创建工具面板（参数只序列化一次）
        params_json = json.dumps(tool_args, ensure_ascii=False)
        args_preview = params_json if len(params_json) <= 80 else params_json[:77] + "..."
        send_status(task_id,
                    f"[Tool] ▶ {tool_name}({args_preview})",
                    {"tool_call_id": tool_call_id, "tool_name": tool_name,
                     "params": params_json})

        import time as _time
        t0 = _time.time()
        result = execute_tool(tool_name, tool_args, config)
        elapsed = int((_time.time() - t0) * 1000)
        preview = str(result)[:200].replace("\n", "\\n")
        send_status(task_id,
                    f"[Tool] ✓ {tool_name} ({elapsed}ms) → {preview}",
                    {"tool_call_id": tool_call_id, "tool_name": tool_name,
                     "duration": f"{elapsed}ms", "result": str(result)[:500]})
        return idx, result

    with ThreadPoolExecutor(max_workers=min(len(tool_calls), 4)) as executor:
        futures = {executor.submit(_run, i, tc): i for i, tc in enumerate(tool_calls)}
        for future in as_completed(futures):
            idx, result = future.result()
            results[idx] = (tool_calls[idx], result)

    return results


def _execute_single_tool(tc: dict, config: dict, task_id: str,
                         tool_names_used: list, skip_auth: bool = False) -> str:
    """执行单个工具调用（在主线程运行）"""
    tool_name = tc.get("function", {}).get("name", "")
    tool_call_id = tc.get("id", "")
    tool_args = _parse_tool_arguments(
        tc.get("function", {}).get("arguments", "{}"))

    # 发送工具启动通知，附带 tool_call_id 和参数（供 Java 侧创建面板；参数只序列化一次）
    params_json = json.dumps(tool_args, ensure_ascii=False)
    args_preview = params_json if len(params_json) <= 80 else params_json[:77] + "..."
    send_status(task_id,
                f"[Tool] ▶ {tool_name}({args_preview})",
                {"tool_call_id": tool_call_id, "tool_name": tool_name,
                 "params": params_json})

    if (not skip_auth
            and not _is_session_tool_authorized(tool_name)
            and _requires_tool_authorization(tool_name, tool_args)):
        send_extra(task_id, "tool_confirm", f"AI 请求执行高风险工具: {tool_name}",
                   json.dumps({
                       "tool_call_id": tool_call_id,
                       "tool_name": tool_name,
                       "params": params_json,
                       "risk": _tool_risk_reason(tool_name, tool_args),
                   }, ensure_ascii=False))
        send_status(task_id,
                    f"[Tool] ⏸ {tool_name} 等待授权",
                    {"tool_call_id": tool_call_id, "tool_name": tool_name,
                     "params": params_json})
        return "[TOOL_AUTH_PENDING]"

    tool_names_used.append(tool_name)

    if _check_cancelled(task_id, tool_names_used):
        return "[TASK_CANCELLED]"

    import time as _time
    t0 = _time.time()
    result = execute_tool(tool_name, tool_args, config)
    elapsed = int((_time.time() - t0) * 1000)
    preview = str(result)[:200].replace("\n", "\\n")
    send_status(task_id,
                f"[Tool] ✓ {tool_name} ({elapsed}ms) → {preview}",
                {"tool_call_id": tool_call_id, "tool_name": tool_name,
                 "duration": f"{elapsed}ms", "result": str(result)[:500]})
    return result


# ── 决策处理 ──────────────────────────────────────────────────

def _check_cancelled(task_id: str, tool_names_used: list = None) -> bool:
    if not is_task_cancelled(task_id):
        return False
    _release_wakelock()
    _clear_agent_state()
    clear_task_cancelled(task_id)
    send_result(task_id, "已停止当前 AI 对话",
                tools_used=json.dumps(tool_names_used or [], ensure_ascii=False))
    return True


def _is_sensitive_tool_name(tool_name: str) -> bool:
    if not tool_name:
        return False
    lower = tool_name.lower()
    exact = {
        "execute_command", "execute_script", "open_app", "launch_app_v2",
        "click_at", "long_click_at", "swipe_screen", "scroll_screen",
        "type_text", "press_key", "find_and_click_text",
        "create_file", "edit_file", "multi_edit", "create_tool",
        "git_commit", "forget", "remember",
    }
    if lower in exact:
        return True
    risky_parts = ("write", "delete", "remove", "install", "shell", "command", "click", "swipe")
    return any(part in lower for part in risky_parts)


def _requires_tool_authorization(tool_name: str, tool_args: dict) -> bool:
    return _is_sensitive_tool_name(tool_name)


def _tool_auth_key(tool_name: str) -> str:
    return (tool_name or "").strip().lower()


def _is_session_tool_authorized(tool_name: str) -> bool:
    key = _tool_auth_key(tool_name)
    return bool(key and key in _session_authorized_tools)


def _clear_session_tool_authorizations():
    if _session_authorized_tools:
        _session_authorized_tools.clear()


def _is_new_session_history(history_json) -> bool:
    if not history_json or history_json == "[]":
        return True
    if isinstance(history_json, list):
        return len(history_json) == 0
    if isinstance(history_json, str):
        try:
            parsed = json.loads(history_json)
            return isinstance(parsed, list) and len(parsed) == 0
        except Exception:
            return False
    return False


def _tool_risk_reason(tool_name: str, tool_args: dict) -> str:
    lower = (tool_name or "").lower()
    if "command" in lower or "shell" in lower:
        return "该工具会执行系统命令，可能修改文件、启动进程或访问设备信息。"
    if "script" in lower:
        return "该工具会运行 Python 脚本，脚本可能执行文件、网络或系统操作。"
    if any(k in lower for k in ("click", "swipe", "type", "press", "scroll")):
        return "该工具会操作当前屏幕，可能点击按钮、输入文本或切换应用状态。"
    if any(k in lower for k in ("file", "edit", "write", "delete", "remove")):
        return "该工具会修改或删除文件内容。"
    if "open_app" in lower or "launch" in lower:
        return "该工具会打开或切换到其他应用。"
    if "remember" in lower or "forget" in lower:
        return "该工具会修改 AI 记忆数据。"
    return "该工具具有副作用，需要你确认后才能执行。"


def _handle_tool_decision_task(decision_task_id: str, decision: dict):
    global _paused_state

    if not _paused_state or _paused_state.get("pause_type") != "tool_auth":
        send_result(decision_task_id, "没有等待授权的工具调用", tools_used="[]")
        return

    state = _paused_state
    _paused_state = None
    original_task_id = state.get("task_id", decision_task_id)
    messages = state.get("messages", [])
    tool_names = state.get("tool_names_used", [])
    pending_tc = state.get("pending_tool_call", {})
    expected_id = state.get("pause_tool_call_id", "")
    actual_id = decision.get("tool_call_id", "")

    if expected_id and actual_id and expected_id != actual_id:
        messages.append({
            "role": "tool",
            "tool_call_id": expected_id,
            "content": "用户授权响应与当前工具调用不匹配，工具未执行。",
        })
    elif decision.get("approved", False):
        scope = decision.get("scope", "")
        if scope == "session":
            tool_name = pending_tc.get("function", {}).get("name", "")
            key = _tool_auth_key(tool_name)
            if key:
                _session_authorized_tools.add(key)
        result = _execute_single_tool(
            pending_tc,
            state.get("config", {}),
            original_task_id,
            tool_names,
            skip_auth=True,
        )
        messages.append({
            "role": "tool",
            "tool_call_id": pending_tc.get("id", ""),
            "content": _truncate_output(str(result)),
        })
    else:
        tool_name = pending_tc.get("function", {}).get("name", "?")
        messages.append({
            "role": "tool",
            "tool_call_id": pending_tc.get("id", ""),
            "content": f"用户拒绝授权执行工具: {tool_name}",
        })

    _continue_processing(
        original_task_id,
        messages,
        state.get("tools_definitions", []),
        state.get("config", {}),
        tool_names,
    )

def _parse_decision(user_text: str) -> dict:
    """检测用户输入是否为决策恢复消息

    格式: {"type": "plan_decision", "action": "approve", ...}
          {"type": "choice_decision", "selected": "A", ...}
    """
    try:
        data = json.loads(user_text)
        if isinstance(data, dict) and data.get("type") in (
                "plan_decision", "choice_decision", "tool_decision"):
            return data
    except (json.JSONDecodeError, TypeError):
        pass
    return None


def _handle_decision(decision: dict) -> str:
    """处理决策消息，返回结果文本

    Returns:
        决策处理结果，空字符串表示取消，非空表示继续
    """
    dec_type = decision.get("type", "")

    if dec_type == "plan_decision":
        from .tools.plan_executor import inject_decision
        action = decision.get("action", "cancel")
        feedback = decision.get("feedback", "")
        plan_id = decision.get("plan_id", "")
        return inject_decision({
            "action": action,
            "feedback": feedback,
            "plan_id": plan_id,
        })

    elif dec_type == "choice_decision":
        from .tools.choice_handler import inject_choice
        selected = decision.get("selected", "")
        custom_text = decision.get("custom_text", "")
        return inject_choice({
            "selected": selected,
            "custom_text": custom_text,
        })

    return ""


# ── 上下文注入 ──────────────────────────────────────────────────

def _get_plan_context() -> str:
    """获取当前活跃计划的指令注入"""
    try:
        from .tools.plan_executor import is_plan_active, get_next_step_instruction
        if is_plan_active():
            return get_next_step_instruction()
    except Exception:
        pass
    return ""


def _get_todo_context() -> str:
    """获取 Todo 状态注入"""
    try:
        from .tools.todo_tracker import get_todos_status
        status = get_todos_status()
        if status and "为空" not in status:
            return "\n## 当前任务列表\n" + status + "\n完成任务后请调用 todo_write 更新状态。"
    except Exception:
        pass
    return ""


def _get_high_priority_memories() -> str:
    """获取高优先级记忆，注入 System Prompt"""
    try:
        bridge = JavaClass("com.wumin.ai.AIMemoryStore")
        raw = bridge.getHighPriorityMemories()
        if raw and raw != "[]":
            memories = json.loads(raw)
            lines = []
            for m in memories:
                key = m.get("key", "")
                content = m.get("content", "")
                lines.append(f"- [{key}]: {content}")
            return "\n".join(lines)
    except Exception:
        pass
    return ""


# ── 消息构造 ──────────────────────────────────────────────────

def build_messages(history_data, user_text: str) -> list:
    """构造 OpenAI 格式的消息列表"""
    system_content = SYSTEM_PROMPT

    # 注入高优先级记忆
    high_priority = _get_high_priority_memories()
    if high_priority:
        system_content += "\n\n## 用户重要记忆\n" + high_priority

    # 首次对话（无历史）时注入项目上下文
    is_new_session = not history_data or history_data == "[]" or (
            isinstance(history_data, list) and len(history_data) == 0)
    if is_new_session:
        project_ctx = _get_project_context()
        if project_ctx:
            system_content += "\n\n" + project_ctx

    messages = [{"role": "system", "content": system_content}]
    if history_data:
        if isinstance(history_data, list):
            messages.extend(history_data)
        elif isinstance(history_data, str):
            try:
                messages.extend(json.loads(history_data))
            except json.JSONDecodeError:
                pass
    messages.append({"role": "user", "content": user_text})
    return messages


def _get_project_context() -> str:
    """获取当前项目的结构和关键文件内容，注入系统提示。

    仅在首次对话时调用，帮助 Agent 快速理解项目。
    """
    import os as _os
    scripts_dir = get_scripts_dir() or "/sdcard"

    # 向上查找项目根目录（含 settings.gradle.kts 的目录）
    project_root = scripts_dir
    max_up = 5
    for _ in range(max_up):
        if _os.path.isfile(_os.path.join(project_root, "settings.gradle.kts")):
            break
        parent = _os.path.dirname(project_root)
        if parent == project_root:
            break
        project_root = parent

    parts = []

    # 1. 项目根目录结构（限制深度）
    if _os.path.isdir(project_root):
        try:
            entries = sorted(_os.listdir(project_root))
            dirs = [e + "/" for e in entries if _os.path.isdir(
                _os.path.join(project_root, e)) and not e.startswith(".")]
            modules = []
            for d in dirs:
                name = d.rstrip("/")
                build = _os.path.join(project_root, name, "build.gradle.kts")
                if _os.path.isfile(build):
                    modules.append(f"  📦 {name}")
            if modules:
                parts.append("## 项目结构 (模块)\n" + "\n".join(modules))
        except Exception:
            pass

    # 2. Git 信息
    git_dir = _os.path.join(project_root, ".git")
    if _os.path.isdir(git_dir):
        import subprocess
        try:
            r = subprocess.run(
                ["git", "-C", project_root, "branch", "--show-current"],
                capture_output=True, text=True, timeout=3)
            branch = r.stdout.strip()
            if branch:
                parts.append(f"Git 分支: {branch}")
        except Exception:
            pass

    # 3. 工作目录
    if scripts_dir != project_root:
        parts.append(f"工作目录: {scripts_dir}")

    if parts:
        return "\n\n".join(parts)
    return ""


def build_tools(config: dict) -> list:
    """构建 LLM 可用的工具列表（按配置过滤）"""
    _PHONE_AUTO_TOOLS = {
        "screenshot", "dump_screen", "current_app_info",
        "click_at", "long_click_at", "swipe_screen", "scroll_screen",
        "type_text", "find_and_click_text", "press_key", "launch_app_v2",
    }
    _CODE_GEN_TOOLS = {
        "create_file", "read_file", "list_scripts",
        "use_skill", "list_skills", "python_eval",
        "git_commit", "edit_file", "multi_edit",
    }

    tools = get_all_tools(config)
    result = []
    for t in tools:
        name = t.get("function", {}).get("name")
        if name in _CODE_GEN_TOOLS and not config.get("enable_code_gen", True):
            continue
        if name == "execute_script" and not config.get("enable_execute_script", True):
            continue
        if name == "open_app" and not config.get("enable_open_app", True):
            continue
        if name == "read_logs" and not config.get("enable_read_log", True):
            continue
        if name in _PHONE_AUTO_TOOLS and not config.get("enable_ui_create", True):
            continue
        result.append(t)
    return result


# ── 主循环 ─────────────────────────────────────────────────────

if __name__ == "__main__":
    print("🤖 AI Agent v3 启动，支持 Plan/Todo/Choice/并行工具", flush=True)
    last_config_refresh = time.time()

    while True:
        task_json = pop_next_task()
        if not task_json:
            continue

        try:
            task = json.loads(task_json)
            task_id = task.get("id", "unknown")
            text = task.get("task", "")
            history = task.get("history", "[]")
            task_type = task.get("type", "")

            if task_type:
                print(f"[Agent] 收到决策任务 {task_id}: type={task_type}", flush=True)
            else:
                print(f"[Agent] 开始处理任务 {task_id}: {text[:80]}", flush=True)

            process_task(task_id, text, history)

        except Exception as e:
            err = traceback.format_exc()
            print(f"[Agent] 致命错误: {err}", flush=True)
            send_result("unknown", f"❌ Agent 错误: {err}", tools_used="[]")
