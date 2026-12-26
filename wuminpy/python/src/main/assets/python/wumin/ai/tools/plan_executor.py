"""Plan 审批系统

实现类似 Reasonix 的 submit_plan / revise_plan / mark_step_complete 工作流。

核心设计:
  - Plan 是一个结构化的多步骤执行计划
  - AI 通过 submit_plan 提交计划 → 用户 approve/refine/cancel
  - approve 后 AI 逐步执行，每个步骤完成后调用 mark_step_complete
  - 执行中可通过 revise_plan 修改剩余步骤

状态机:
  IDLE → WAITING_APPROVAL → APPROVED → (逐步执行中) → COMPLETED
                ↓
            REFINED / CANCELLED → IDLE
"""

import json
import os
import time
import traceback
from typing import Dict, List, Optional

from ..core.bridge import send_status, send_plan

# ── 全局状态 ────────────────────────────────────────────────────

# 当前活跃的 Plan（进程内全局，同一时间只有一个 Plan）
_active_plan: Optional[Dict] = None

# Plan 审批结果等待（user_decision 通过 pushTask 注入）
_pending_decision: Optional[Dict] = None
_decision_received: bool = False

# 计划文件持久化目录
PLAN_DIR = "/data/local/tmp/wumin_plans"


def _get_plan_dir():
    os.makedirs(PLAN_DIR, exist_ok=True)
    return PLAN_DIR


# ── Plan 数据结构 ───────────────────────────────────────────────

def _create_plan(plan_markdown: str, steps: List[Dict], summary: str = "") -> Dict:
    """创建 Plan 数据结构"""
    plan_id = f"plan-{int(time.time() * 1000)}"
    now = int(time.time() * 1000)
    return {
        "id": plan_id,
        "summary": summary or "AI 执行计划",
        "plan": plan_markdown,
        "steps": [
            {
                "id": s.get("id", f"step-{i+1}"),
                "title": s.get("title", ""),
                "action": s.get("action", ""),
                "risk": s.get("risk", "med"),
                "targets": s.get("targets", []),
                "acceptance": s.get("acceptance", ""),
                "verification": s.get("verification", []),
                "status": "pending",  # pending | in_progress | completed | skipped
                "started_at": None,
                "completed_at": None,
                "result": None,
                "notes": None,
            }
            for i, s in enumerate(steps)
        ],
        "status": "draft",  # draft | waiting_approval | approved | executing | completed | cancelled
        "current_step_index": -1,
        "created_at": now,
        "approved_at": None,
        "completed_at": None,
    }


def _save_plan(plan: Dict):
    """持久化 Plan 到文件"""
    d = _get_plan_dir()
    filepath = os.path.join(d, f"{plan['id']}.json")
    with open(filepath, "w", encoding="utf-8") as f:
        json.dump(plan, f, indent=2, ensure_ascii=False)


def _load_plan(plan_id: str) -> Optional[Dict]:
    """从文件加载 Plan"""
    d = _get_plan_dir()
    filepath = os.path.join(d, f"{plan_id}.json")
    if not os.path.exists(filepath):
        return None
    with open(filepath, "r", encoding="utf-8") as f:
        return json.load(f)


def _plan_to_display(plan: Dict) -> str:
    """将 Plan 转为用户可读的展示文本"""
    lines = []
    if plan.get("summary"):
        lines.append(f"## {plan['summary']}")
    lines.append("")
    lines.append(plan.get("plan", ""))
    lines.append("")
    lines.append("### 执行步骤:")
    for i, s in enumerate(plan.get("steps", [])):
        status_icon = {"pending": "⬜", "in_progress": "🔄", "completed": "✅", "skipped": "⏭️"}.get(
            s.get("status", "pending"), "⬜")
        lines.append(f"{status_icon} **{i+1}. {s.get('title', '')}**")
        if s.get("action"):
            lines.append(f"   {s['action']}")
        if s.get("targets"):
            lines.append(f"   📁 涉及文件: {', '.join(s['targets'])}")
        risk_label = {"low": "🟢 低", "med": "🟡 中", "high": "🔴 高"}.get(s.get("risk"), "")
        if risk_label:
            lines.append(f"   风险: {risk_label}")
    return "\n".join(lines)


# ── 工具处理函数 ─────────────────────────────────────────────────

def submit_plan(plan: str, steps: str = "[]", summary: str = "", **kwargs) -> str:
    """提交一个执行计划，等待用户审批

    这个函数会设置全局状态 _pending_decision = True，
    并通过 TOOL_CONFIRM 事件通知 Java 端弹窗。
    调用者 (ai_agent.py process_task) 需要检查返回状态并暂停执行。

    Args:
        plan: Markdown 计划正文
        steps: JSON 数组格式的结构化步骤列表
        summary: 可选 ~80 字符计划标题

    Returns:
        含 PLAN_SUBMITTED 标记的结果，调用者据此判断是否需要暂停
    """
    global _active_plan, _pending_decision, _decision_received

    if not plan or not plan.strip():
        return "❌ 计划内容不能为空"

    try:
        steps_list = json.loads(steps) if isinstance(steps, str) else steps
    except json.JSONDecodeError:
        steps_list = []

    if not steps_list:
        # 无结构化步骤时，自动从 plan markdown 生成一个默认步骤
        steps_list = [{
            "id": "step-1",
            "title": "执行计划",
            "action": "按照计划正文执行所有操作",
            "risk": "med",
        }]

    new_plan = _create_plan(plan.strip(), steps_list, summary.strip() if summary else "")
    new_plan["status"] = "waiting_approval"
    _active_plan = new_plan
    _pending_decision = {
        "type": "plan_approval",
        "plan_id": new_plan["id"],
        "summary": new_plan["summary"],
        "plan_text": plan.strip(),
        "steps": steps_list,
    }
    _decision_received = False
    _save_plan(new_plan)

    # 发送 TOOL_CONFIRM 事件到 Java 端，触发计划展示 UI
    display_text = _plan_to_display(new_plan)
    extra = json.dumps({
        "confirm_type": "plan_approval",
        "plan_id": new_plan["id"],
        "summary": new_plan["summary"],
        "steps": steps_list,
        "plan_text": plan.strip(),
    }, ensure_ascii=False)

    send_status("plan", f"📋 等待审批: {new_plan.get('summary', '执行计划')}")
    send_plan("plan", "plan_approval", display_text, extra)

    return (
        "⏸️ [PLAN_SUBMITTED]\n"
        f"计划已提交等待审批 (ID: {new_plan['id']})\n"
        "请用户在浮窗中查看并选择: 批准 / 修改 / 取消"
    )


def revise_plan(reason: str, remaining_steps: str = "[]", summary: str = "", **kwargs) -> str:
    """修改当前 Plan 的剩余步骤

    只能在 Plan 处于 approved 或 executing 状态时调用。
    已完成的步骤保持不变，只替换剩余步骤。

    Args:
        reason: 修改原因
        remaining_steps: JSON 数组，新的剩余步骤
        summary: 可选，更新计划标题

    Returns:
        操作结果
    """
    global _active_plan

    if _active_plan is None:
        return "❌ 没有活跃的执行计划"

    if _active_plan["status"] not in ("approved", "executing"):
        return f"❌ 当前计划状态为 {_active_plan['status']}，无法修改"

    try:
        new_steps = json.loads(remaining_steps) if isinstance(remaining_steps, str) else remaining_steps
    except json.JSONDecodeError:
        return "❌ remaining_steps 格式错误，应为 JSON 数组"

    if not new_steps:
        return "❌ remaining_steps 不能为空"

    # 保留已完成的步骤
    completed_steps = [s for s in _active_plan["steps"] if s.get("status") == "completed"]
    skipped_steps = [s for s in _active_plan["steps"] if s.get("status") == "skipped"]

    # 构建新的步骤列表（已完成 + 新剩余）
    new_step_objects = []
    for i, s in enumerate(new_steps):
        new_step_objects.append({
            "id": s.get("id", f"step-{len(completed_steps) + len(skipped_steps) + i + 1}"),
            "title": s.get("title", ""),
            "action": s.get("action", ""),
            "risk": s.get("risk", "med"),
            "targets": s.get("targets", []),
            "acceptance": s.get("acceptance", ""),
            "verification": s.get("verification", []),
            "status": "pending",
            "started_at": None,
            "completed_at": None,
            "result": None,
            "notes": None,
        })

    _active_plan["steps"] = completed_steps + skipped_steps + new_step_objects
    _active_plan["current_step_index"] = len(completed_steps) + len(skipped_steps) - 1
    if summary:
        _active_plan["summary"] = summary
    _active_plan["plan"] += f"\n\n*(修订于 {time.strftime('%H:%M:%S')}，原因: {reason})*"

    _save_plan(_active_plan)

    return f"✅ 计划已修订: {reason}\n剩余 {len(new_step_objects)} 个步骤"


def mark_step_complete(step_id: str, result: str = "", notes: str = "", **kwargs) -> str:
    """标记一个步骤为完成

    Args:
        step_id: 步骤 ID
        result: 步骤结果描述
        notes: 可选，意外发现/备注

    Returns:
        操作结果
    """
    global _active_plan

    if _active_plan is None:
        return "❌ 没有活跃的执行计划"

    if _active_plan["status"] not in ("approved", "executing"):
        return f"❌ 当前计划状态为 {_active_plan['status']}"

    # 查找步骤
    target_step = None
    for s in _active_plan["steps"]:
        if s["id"] == step_id:
            target_step = s
            break

    if target_step is None:
        # 尝试模糊匹配
        available = [s["id"] for s in _active_plan["steps"] if s["status"] != "completed"]
        return f"❌ 未找到步骤 {step_id}，可用步骤: {', '.join(available)}"

    if target_step["status"] == "completed":
        return f"⚠️ 步骤 {step_id} 已经是完成状态"

    # 先将所有 in_progress 的步骤重置为 pending（除了当前这个）
    for s in _active_plan["steps"]:
        if s["status"] == "in_progress" and s["id"] != step_id:
            s["status"] = "pending"

    target_step["status"] = "completed"
    target_step["completed_at"] = int(time.time() * 1000)
    target_step["result"] = result
    target_step["notes"] = notes

    _active_plan["status"] = "executing"

    # 检查是否全部完成
    all_done = all(
        s["status"] in ("completed", "skipped")
        for s in _active_plan["steps"]
    )
    if all_done:
        _active_plan["status"] = "completed"
        _active_plan["completed_at"] = int(time.time() * 1000)

    _save_plan(_active_plan)

    remaining = [s for s in _active_plan["steps"] if s["status"] not in ("completed", "skipped")]
    status_msg = f"✅ 步骤 {step_id} 已完成"
    if remaining:
        status_msg += f"，剩余 {len(remaining)} 个步骤"
    else:
        status_msg += "，🎉 计划全部完成！"
        _active_plan = None  # 释放全局状态

    send_status("plan", status_msg)
    return status_msg


def get_plan_status(**kwargs) -> str:
    """获取当前 Plan 的状态"""
    global _active_plan

    if _active_plan is None:
        return "📋 当前没有活跃的执行计划"

    lines = [_plan_to_display(_active_plan)]
    lines.append("")
    lines.append(f"状态: {_active_plan['status']}")
    lines.append(f"创建时间: {time.strftime('%m-%d %H:%M:%S', time.localtime(_active_plan['created_at'] / 1000))}")
    return "\n".join(lines)


# ── 决策注入（由 ai_agent.py 主循环调用） ──────────────────────

def inject_decision(decision: Dict):
    """注入用户的审批决策

    由 ai_agent.py 检测到 PLAN_SUBMITTED 后，
    通过新任务消息注入用户决策。

    Args:
        decision: {"action": "approve"|"refine"|"cancel", "feedback": "...", "plan_id": "..."}
    """
    global _active_plan, _pending_decision, _decision_received

    action = decision.get("action", "cancel")
    feedback = decision.get("feedback", "")

    if _active_plan is None:
        return "❌ 没有待审批的计划"

    if action == "approve":
        _active_plan["status"] = "approved"
        _active_plan["approved_at"] = int(time.time() * 1000)
        _save_plan(_active_plan)
        _decision_received = True
        _pending_decision = None
        send_status("plan", "✅ 计划已批准，开始执行...")
        return f"✅ 计划已批准: {_active_plan.get('summary', '')}"

    elif action == "refine":
        _active_plan["status"] = "draft"
        _save_plan(_active_plan)
        _decision_received = True
        _pending_decision = None
        send_status("plan", f"🔄 用户要求修改计划: {feedback[:100] if feedback else '请重新制定'}")
        return f"🔄 用户要求修改计划: {feedback if feedback else '请根据反馈重新制定计划'}"

    elif action == "cancel":
        _active_plan["status"] = "cancelled"
        _save_plan(_active_plan)
        _decision_received = True
        _pending_decision = None
        send_status("plan", "❌ 计划已取消")
        return "❌ 计划已取消"

    return f"❌ 未知操作: {action}"


def has_pending_decision() -> bool:
    """检查是否有待处理的审批决策"""
    return _pending_decision is not None and not _decision_received


def is_plan_active() -> bool:
    """检查是否有活跃的计划"""
    return _active_plan is not None and _active_plan["status"] in ("approved", "executing")


def get_active_plan() -> Optional[Dict]:
    """获取当前活跃的计划"""
    return _active_plan


def _auto_start_next_step() -> Optional[str]:
    """自动启动下一个待执行的步骤

    Returns:
        下一步的 action 描述，如果全部完成则返回 None
    """
    global _active_plan

    if _active_plan is None:
        return None

    pending_steps = [s for s in _active_plan["steps"] if s["status"] == "pending"]
    if not pending_steps:
        return None

    next_step = pending_steps[0]
    next_step["status"] = "in_progress"
    next_step["started_at"] = int(time.time() * 1000)
    _active_plan["status"] = "executing"
    _active_plan["current_step_index"] = _active_plan["steps"].index(next_step)
    _save_plan(_active_plan)

    status_msg = f"🔄 执行步骤: {next_step['title']}"
    send_status("plan", status_msg)
    return next_step.get("action", next_step.get("title", ""))


def get_next_step_instruction() -> str:
    """获取当前应执行步骤的指导，注入到 AI 的上下文中"""
    if _active_plan is None or _active_plan["status"] not in ("approved", "executing"):
        return ""

    pending_steps = [s for s in _active_plan["steps"] if s["status"] == "pending"]
    in_progress_steps = [s for s in _active_plan["steps"] if s["status"] == "in_progress"]
    completed_steps = [s for s in _active_plan["steps"] if s["status"] == "completed"]

    lines = ["\n## 当前执行计划 ({})".format(_active_plan.get("summary", ""))]
    lines.append(f"状态: {_active_plan['status']}")
    lines.append(f"已完成: {len(completed_steps)}/{len(_active_plan['steps'])} 步骤")

    if in_progress_steps:
        s = in_progress_steps[0]
        lines.append(f"\n**🔄 当前步骤: {s['title']}**")
        lines.append(f"任务: {s['action']}")
        if s.get("targets"):
            lines.append(f"涉及文件: {', '.join(s['targets'])}")
        if s.get("acceptance"):
            lines.append(f"完成标准: {s['acceptance']}")
        lines.append("\n完成此步骤后请调用 mark_step_complete(step_id=\"{}\") 标记完成。".format(s["id"]))
    elif pending_steps:
        s = pending_steps[0]
        lines.append(f"\n**下一步: {s['title']}**")
        lines.append(f"任务: {s['action']}")
        lines.append("\n请开始执行此步骤，完成后调用 mark_step_complete 标记。")
    else:
        lines.append("\n🎉 所有步骤已完成！")

    return "\n".join(lines)
