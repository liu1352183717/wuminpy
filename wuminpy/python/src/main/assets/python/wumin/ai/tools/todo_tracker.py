"""Todo 跟踪器

管理会话内的任务列表，支持 pending/in_progress/completed 三态。
通过 send_status 实时同步到 Java 端 UI。
"""

import json
from ..core.bridge import send_status, send_todo

# ── 全局状态 ────────────────────────────────────────────────────

_todos = []  # [{content, status, activeForm}]


def update_todos(todos: list) -> str:
    """更新任务列表（集合语义：完全替换）

    Args:
        todos: [{content, status, activeForm}, ...]

    Returns:
        操作结果描述 + 当前列表摘要
    """
    global _todos

    if not isinstance(todos, list):
        return "❌ todos 应为 JSON 数组"

    # 验证
    valid_statuses = {"pending", "in_progress", "completed"}
    in_progress_count = 0
    for i, t in enumerate(todos):
        if not isinstance(t, dict):
            return f"❌ todos[{i}] 不是对象"
        if "content" not in t:
            return f"❌ todos[{i}] 缺少 content 字段"
        if t.get("status") not in valid_statuses:
            return f"❌ todos[{i}] status 必须为 pending/in_progress/completed，当前: {t.get('status')}"
        if t.get("status") == "in_progress":
            in_progress_count += 1

    # 清空列表
    if len(todos) == 0:
        _todos = []
        send_status("todo", "📋 任务列表已清空")
        return "📋 任务列表已清空"

    # 检查 in_progress 唯一性
    if in_progress_count > 1:
        return f"❌ 只能有一个 in_progress 任务，当前有 {in_progress_count} 个"

    _todos = todos
    _notify_ui()

    return _format_todos()


def _notify_ui():
    """通知 Java 端更新 Todo UI"""
    extra = json.dumps({"todos": _todos}, ensure_ascii=False)
    send_todo("todo", "todo_update", _format_todos(), extra)


def _format_todos() -> str:
    """格式化当前 Todo 列表为可读文本"""
    if not _todos:
        return "📋 任务列表为空"

    total = len(_todos)
    completed = sum(1 for t in _todos if t.get("status") == "completed")
    in_progress = [t for t in _todos if t.get("status") == "in_progress"]
    pending = [t for t in _todos if t.get("status") == "pending"]

    icons = {"pending": "⬜", "in_progress": "🔄", "completed": "✅"}

    lines = [f"📋 任务列表 ({completed}/{total} 完成):"]
    for t in _todos:
        icon = icons.get(t.get("status", "pending"), "⬜")
        content = t.get("content", "?")
        if t.get("status") == "in_progress":
            active = t.get("activeForm", content)
            lines.append(f"{icon} **{active}**")
        else:
            lines.append(f"{icon} {content}")

    if in_progress:
        lines.append(f"\n当前进行中: {in_progress[0].get('activeForm', in_progress[0].get('content'))}")
    return "\n".join(lines)


def get_todos_status() -> str:
    """获取当前 Todo 列表摘要（供 AI 上下文注入）"""
    return _format_todos()
