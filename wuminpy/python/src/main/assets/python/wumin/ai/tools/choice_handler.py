"""分支选择处理器

实现 ask_choice 工具：暂停当前任务，弹出 A/B/C 选择器，
等待用户选择后通过 pushTask 注入决策继续执行。
"""

import json
from ..core.bridge import send_status, send_choice

# ── 全局状态 ────────────────────────────────────────────────────

_pending_choice: dict = None
_choice_received: bool = False


def ask_choice(question: str, options: str = "[]", allow_custom: bool = False) -> str:
    """弹出分支选择器

    Args:
        question: 问题文本
        options: JSON 数组 [{id, title, summary?}, ...]
        allow_custom: 是否允许用户自定义输入

    Returns:
        含 CHOICE_PENDING 标记的结果，调用者据此暂停执行
    """
    global _pending_choice, _choice_received

    if not question or not question.strip():
        return "❌ question 不能为空"

    try:
        opts = json.loads(options) if isinstance(options, str) else options
    except json.JSONDecodeError:
        return "❌ options 格式错误，应为 JSON 数组"

    if not isinstance(opts, list) or len(opts) == 0:
        return "❌ options 不能为空，至少需要 2 个选项"

    if len(opts) < 2:
        return "❌ 至少需要 2 个选项才有选择意义"

    if len(opts) > 6:
        return "❌ 最多支持 6 个选项"

    _pending_choice = {
        "question": question,
        "options": opts,
        "allow_custom": allow_custom,
    }
    _choice_received = False

    # 构建展示文本
    display_lines = [f"### {question}", ""]
    for opt in opts:
        title = opt.get("title", opt.get("id", "?"))
        summary = opt.get("summary", "")
        display_lines.append(f"- **{opt.get('id', '?')}**: {title}")
        if summary:
            display_lines.append(f"  _{summary}_")
    if allow_custom:
        display_lines.append("- 📝 自定义输入...")

    display_text = "\n".join(display_lines)

    extra = json.dumps({
        "confirm_type": "choice",
        "question": question,
        "options": opts,
        "allow_custom": allow_custom,
    }, ensure_ascii=False)

    send_status("choice", f"🤔 等待选择: {question[:50]}")
    send_choice("choice", "choice", display_text, extra)

    return (
        "⏸️ [CHOICE_PENDING]\n"
        f"问题: {question}\n"
        "请在浮窗中选择一个选项以继续。"
    )


def inject_choice(decision: dict) -> str:
    """注入用户的选择决策

    Args:
        decision: {"selected": "A", "custom_text": "..."}

    Returns:
        用户选择的文本描述
    """
    global _pending_choice, _choice_received

    selected = decision.get("selected", "")
    custom_text = decision.get("custom_text", "")

    if _pending_choice is None:
        return "❌ 没有待处理的选择"

    options = _pending_choice.get("options", [])
    question = _pending_choice.get("question", "")

    if custom_text:
        result = f"用户对「{question}」的选择: {custom_text}（自定义输入）"
    else:
        matched = None
        for opt in options:
            if opt.get("id") == selected:
                matched = opt
                break
        if matched:
            result = f"用户对「{question}」选择了: {matched.get('title', selected)} (id={selected})"
        else:
            result = f"用户对「{question}」选择了: {selected}"

    _choice_received = True
    _pending_choice = None
    send_status("choice", f"✅ 已选择: {selected}")
    return result


def has_pending_choice() -> bool:
    return _pending_choice is not None and not _choice_received
