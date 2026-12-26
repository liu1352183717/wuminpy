"""Git 操作封装

通过 wumin.bridge 调用 GitBridge（JGit），为 AI 提供 Git 操作工具。
每个函数对应 builtin/ 中的一个 JSON 工具定义。
"""

import json


def _call_bridge(method: str, *args) -> dict:
    """调用 GitBridge 静态方法，返回解析后的 dict"""
    from ..core.bridge import JavaClass
    GitBridge = JavaClass("com.wumin.git.GitBridge")
    raw = getattr(GitBridge, method)(*args)
    return json.loads(raw) if raw else {"status": "error", "msg": "无响应"}


def _get_repo_path(repo_path: str = None) -> str:
    """获取 Git 仓库路径。优先用参数，否则从 SharedPreferences 读取"""
    if repo_path:
        return repo_path
    try:
        from ..core.bridge import JavaClass
        ActivityThread = JavaClass("android.app.ActivityThread")
        ctx = ActivityThread.currentApplication()
        if ctx:
            sp = ctx.getSharedPreferences("ai_config", 0)
            repo_path = sp.getString("git_repo_path", "")
            if repo_path:
                return repo_path
    except Exception:
        pass
    return ""


# ── Git 工具 ──────────────────────────────────────────────────────

def git_status(repo_path: str = "", **kwargs) -> str:
    """查看 Git 工作区文件状态"""
    rp = _get_repo_path(repo_path)
    if not rp:
        return "❌ 未指定 Git 仓库路径，请先在编辑器中打开一个 Git 仓库内的文件"
    res = _call_bridge("status", rp)
    if res.get("status") != "ok":
        return f"❌ 获取状态失败: {res.get('msg', '未知错误')}"
    files = res.get("files", [])
    if not files:
        return "✅ 工作区干净，没有未提交的变更"
    lines = ["📋 Git 工作区状态:"]
    type_labels = {
        "MODIFIED":       " 修改",
        "UNTRACKED":      " 未跟踪",
        "STAGED_ADDED":   "+已暂存",
        "STAGED_MODIFIED": "+已暂存(改)",
        "STAGED_REMOVED":  "-已暂存(删)",
        "MISSING":        "!已删除",
    }
    for f in files:
        label = type_labels.get(f.get("type", ""), f.get("type", ""))
        lines.append(f"  [{label}] {f.get('path', '')}")
    return "\n".join(lines)


def git_diff(repo_path: str = "", file_path: str = "", **kwargs) -> str:
    """查看工作区文件的 diff"""
    rp = _get_repo_path(repo_path)
    if not rp:
        return "❌ 未指定 Git 仓库路径"
    fp = file_path if file_path else None
    res = _call_bridge("diff", rp, fp)
    if res.get("status") != "ok":
        return f"❌ 获取 diff 失败: {res.get('msg', '未知错误')}"
    diff_text = res.get("diff", "")
    if not diff_text.strip():
        return "✅ 没有未暂存的变更"
    # 截断过长的 diff
    if len(diff_text) > 8000:
        diff_text = diff_text[:8000] + "\n... (diff 内容过长，已截断)"
    return f"```diff\n{diff_text}\n```"


def git_commit(repo_path: str = "", message: str = "", **kwargs) -> str:
    """暂存所有变更并提交"""
    rp = _get_repo_path(repo_path)
    if not rp:
        return "❌ 未指定 Git 仓库路径"
    if not message:
        return "❌ 提交信息 (message) 不能为空"
    res = _call_bridge("commit", rp, message)
    if res.get("status") != "ok":
        return f"❌ 提交失败: {res.get('msg', '未知错误')}"
    return f"✅ 提交成功: {message}"


def git_log(repo_path: str = "", max_count: int = 20, **kwargs) -> str:
    """查看 Git 提交历史"""
    rp = _get_repo_path(repo_path)
    if not rp:
        return "❌ 未指定 Git 仓库路径"
    res = _call_bridge("log", rp, str(int(max_count)))
    if res.get("status") != "ok":
        return f"❌ 获取日志失败: {res.get('msg', '未知错误')}"
    commits = res.get("commits", [])
    if not commits:
        return "📋 暂无提交记录"
    lines = [f"📋 最近 {len(commits)} 条提交:"]
    for c in commits:
        lines.append(f"  {c['id']} {c['date']} {c['author']}")
        lines.append(f"      {c['message'][:80]}")
    return "\n".join(lines)


def git_branch(repo_path: str = "", **kwargs) -> str:
    """查看 Git 分支列表"""
    rp = _get_repo_path(repo_path)
    if not rp:
        return "❌ 未指定 Git 仓库路径"
    res = _call_bridge("branches", rp)
    if res.get("status") != "ok":
        return f"❌ 获取分支失败: {res.get('msg', '未知错误')}"
    branches = res.get("branches", [])
    if not branches:
        return "📋 暂无分支"
    lines = ["📋 Git 分支:"]
    for b in branches:
        prefix = "*" if b.get("current") else " "
        lines.append(f"  {prefix} {b['name']}")
    return "\n".join(lines)
