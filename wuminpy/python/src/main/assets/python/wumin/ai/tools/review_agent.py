"""审核子代理

提供代码审查 (review) 和安全审查 (security_review) 能力。

review: 通用代码审查 — 检查正确性、安全性、缺失测试、隐藏行为变更
security_review: 安全专项审查 — 注入/认证/密钥/反序列化/路径穿越/加密问题

两者都基于 git diff + LLM 分析。
"""

import json
import subprocess
import traceback
from typing import Dict, List

from ..core.config import get_ai_config
from ..llm import get_llm

# ── 审查提示词 ────────────────────────────────────────────────

_REVIEW_PROMPT = """你是一个资深代码审查员，运行在 Android 设备上。

## 任务
审查下面的代码变更 (git diff)，标记问题并按严重程度排序。

## 审查维度
- **正确性**: 逻辑错误、边界条件、空指针、类型错误
- **安全性**: 注入漏洞、权限泄露、敏感数据暴露
- **性能**: 不必要的分配、阻塞操作、内存泄漏
- **可维护性**: 命名规范、代码重复、缺少注释
- **测试覆盖**: 是否有对应的测试

## 输出格式
对每个问题使用以下格式:
```
[严重程度] 文件:行号 — 问题描述
建议: 修复建议
```

严重程度: 🔴严重 🟡中等 🟢建议

如果没有发现问题，回复 "✅ 未发现明显问题"。

只审查 diff 中的变更，不要评论未修改的代码。
使用中文回复。"""


_SECURITY_REVIEW_PROMPT = """你是一个应用安全专家，运行在 Android 设备上。

## 任务
对下面的代码变更进行安全专项审查。

## 重点检查
- **注入漏洞**: SQL注入、命令注入、路径注入、模板注入
- **认证/授权**: 权限绕过、Token泄露、会话固定
- **密钥/敏感数据**: 硬编码密钥、日志泄露、明文存储
- **反序列化**: 不安全的反序列化、对象注入
- **路径穿越**: 目录遍历、符号链接攻击
- **加密问题**: 弱加密算法、硬编码IV、不安全的随机数
- **WebView 安全**: JavaScript接口暴露、混合内容、文件访问
- **Intent 安全**: 隐式Intent劫持、权限绕过
- **数据存储**: 不安全的文件权限、SharedPreferences敏感数据

## 输出格式
对每个问题:
```
[严重程度] 文件:行号 — 漏洞类型
描述: 详细说明
影响: 潜在危害
修复: 具体修复方案
```

严重程度: 🔴严重(立即修复) 🟡中等(尽快修复) 🟢低(建议修复)

如果没有发现安全问题，回复 "✅ 未发现安全问题"。
使用中文回复。"""


# ── 核心逻辑 ──────────────────────────────────────────────────

def _get_git_diff(repo_path: str = None, file_path: str = None) -> str:
    """获取 git diff"""
    try:
        cmd = ["git", "-C", repo_path or "/sdcard", "diff"]
        if file_path:
            cmd.append("--")
            cmd.append(file_path)
        # 也获取暂存区变更
        cmd_staged = ["git", "-C", repo_path or "/sdcard", "diff", "--cached"]

        result1 = subprocess.run(cmd, capture_output=True, text=True, timeout=30)
        result2 = subprocess.run(cmd_staged, capture_output=True, text=True, timeout=30)

        diff = ""
        if result1.stdout.strip():
            diff += "## 工作区变更\n```diff\n" + result1.stdout + "\n```\n"
        if result2.stdout.strip():
            diff += "## 暂存区变更\n```diff\n" + result2.stdout + "\n```\n"

        return diff if diff.strip() else "(无变更)"

    except FileNotFoundError:
        return "❌ 未找到 git 命令"
    except Exception as e:
        return f"❌ 获取 diff 失败: {e}"


def run_review(task: str = "", repo_path: str = "", file_path: str = "", **kwargs) -> str:
    """运行通用代码审查

    Args:
        task: 审查重点描述（可选）
        repo_path: Git 仓库路径
        file_path: 限定审查的文件路径（可选）

    Returns:
        审查报告
    """
    config = get_ai_config()
    if not config.get("api_key"):
        return "❌ 请先配置 API Key"

    diff = _get_git_diff(repo_path, file_path)
    if diff.startswith("❌") or diff == "(无变更)":
        return diff if diff.startswith("❌") else "✅ 没有待审查的变更"

    # 截断过长的 diff
    max_diff_len = 15000
    if len(diff) > max_diff_len:
        diff = diff[:max_diff_len] + "\n...(diff 过长，已截断)"

    focus = f"\n## 审查重点\n{task}" if task and task.strip() else ""

    messages = [
        {"role": "system", "content": _REVIEW_PROMPT},
        {"role": "user", "content": f"请审查以下代码变更:\n\n{diff}{focus}"},
    ]

    try:
        client = get_llm(config)
        response = client.chat(messages)
        content = response.get("content", "❌ LLM 未返回内容")
        return f"## 📋 代码审查报告\n\n{content}"
    except Exception as e:
        return f"❌ 审查失败: {traceback.format_exc()[:500]}"


def run_security_review(task: str = "", repo_path: str = "", file_path: str = "", **kwargs) -> str:
    """运行安全专项审查

    Args:
        task: 审查重点描述（可选）
        repo_path: Git 仓库路径
        file_path: 限定审查的文件路径（可选）

    Returns:
        安全审查报告
    """
    config = get_ai_config()
    if not config.get("api_key"):
        return "❌ 请先配置 API Key"

    diff = _get_git_diff(repo_path, file_path)
    if diff.startswith("❌") or diff == "(无变更)":
        return diff if diff.startswith("❌") else "✅ 没有待审查的变更"

    max_diff_len = 15000
    if len(diff) > max_diff_len:
        diff = diff[:max_diff_len] + "\n...(diff 过长，已截断)"

    focus = f"\n## 审查重点\n{task}" if task and task.strip() else ""

    messages = [
        {"role": "system", "content": _SECURITY_REVIEW_PROMPT},
        {"role": "user", "content": f"请对以下代码变更进行安全审查:\n\n{diff}{focus}"},
    ]

    try:
        client = get_llm(config)
        response = client.chat(messages)
        content = response.get("content", "❌ LLM 未返回内容")
        return f"## 🔒 安全审查报告\n\n{content}"
    except Exception as e:
        return f"❌ 安全审查失败: {traceback.format_exc()[:500]}"


def run_review_on_text(code_text: str, language: str = "", focus: str = "",
                       review_type: str = "general") -> str:
    """对纯文本代码片段进行审查（非 git diff）

    Args:
        code_text: 代码文本
        language: 编程语言
        focus: 审查重点
        review_type: "general" 或 "security"

    Returns:
        审查报告
    """
    config = get_ai_config()
    if not config.get("api_key"):
        return "❌ 请先配置 API Key"

    if not code_text or not code_text.strip():
        return "❌ 代码内容为空"

    max_len = 20000
    if len(code_text) > max_len:
        code_text = code_text[:max_len] + "\n...(内容过长，已截断)"

    prompt = _SECURITY_REVIEW_PROMPT if review_type == "security" else _REVIEW_PROMPT

    lang_hint = f" (语言: {language})" if language else ""
    focus_hint = f"\n## 审查重点\n{focus}" if focus and focus.strip() else ""

    messages = [
        {"role": "system", "content": prompt},
        {"role": "user", "content": f"请审查以下代码{lang_hint}:\n\n```\n{code_text}\n```{focus_hint}"},
    ]

    try:
        client = get_llm(config)
        response = client.chat(messages)
        content = response.get("content", "❌ LLM 未返回内容")
        title = "🔒 安全审查报告" if review_type == "security" else "📋 代码审查报告"
        return f"## {title}\n\n{content}"
    except Exception as e:
        return f"❌ 审查失败: {traceback.format_exc()[:500]}"
