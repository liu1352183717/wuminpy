"""AI Agent 自学习模块

实现技能动态生成 + 自我修正循环 (Self-Correction Loop)。
"""

import os
import json
import sys
import traceback
from io import StringIO


def create_and_test_tool(name: str, description: str, code: str,
                          parameters: dict = None, max_retries: int = 3,
                          config: dict = None) -> str:
    """创建工具 → 测试 → 修正 → 注册 的完整闭环。

    Args:
        name: 工具名称
        description: 工具描述（给 LLM 看的）
        code: Python 函数实现代码（只包含函数体，不含 def）
        parameters: 工具参数 schema (JSON Schema 格式)
        max_retries: 最大重试次数
        config: AI 配置（用于 LLM 修正）

    Returns:
        执行结果报告
    """
    if parameters is None:
        parameters = {"type": "object", "properties": {}}

    func_name = name.replace("-", "_").replace(" ", "_")

    # 1. 写入技能文件 (skills/ 目录)
    skill_content = f'''"""Auto-generated tool: {name}

{description}
"""

def {func_name}(**kwargs):
    """执行 {name}"""
{_indent(code, 4)}
'''
    skills_dir = _get_skills_dir()
    skill_file = os.path.join(skills_dir, f"{name}.py")
    os.makedirs(skills_dir, exist_ok=True)

    with open(skill_file, "w", encoding="utf-8") as f:
        f.write(skill_content)

    # 2. 测试执行 + 错误修正循环
    errors = []
    for attempt in range(1, max_retries + 1):
        test_result = _run_test_import(func_name, skill_file)
        if test_result["ok"]:
            break
        errors.append(test_result["error"])

        if attempt < max_retries and config:
            # 让 LLM 修正代码
            fixed_code = _llm_fix_code(name, code, test_result["error"], config)
            if fixed_code:
                code = fixed_code
                with open(skill_file, "w", encoding="utf-8") as f:
                    f.write(f'''"""Auto-generated tool: {name}

{description}
"""

def {func_name}(**kwargs):
    """执行 {name}"""
{_indent(code, 4)}
''')

    if not test_result.get("ok"):
        return (
            f"❌ 工具 {name} 创建失败（尝试 {max_retries} 次）\n"
            f"错误历史:\n" + "\n".join(f"  [{i+1}] {e[:200]}" for i, e in enumerate(errors))
        )

    # 3. 保存工具 Schema 到 ai_tools/
    tool_def = {
        "name": name,
        "description": description,
        "parameters": parameters,
        "executor": {
            "type": "python",
            "module": f"skills.{name}",
            "function": func_name,
        },
    }
    _save_tool_schema(name, tool_def)

    # 4. 热重载
    _trigger_reload()

    return (
        f"✅ 工具 {name} 创建成功！\n"
        f"文件: {skill_file}\n"
        f"测试: 通过 ({attempt} 次尝试)\n"
        f"状态: 已注册，立即可用"
    )


def _indent(text: str, spaces: int) -> str:
    """缩进代码"""
    prefix = " " * spaces
    return "\n".join(prefix + line if line.strip() else line for line in text.split("\n"))


def _get_skills_dir() -> str:
    """获取 skills 目录"""
    try:
        from ..core.bridge import AIAgentBridge
        d = AIAgentBridge.getSkillsDir()
        if d:
            return d
    except Exception:
        pass
    return "/data/data/com.wumin.wuminpy/files/skills"


def _get_tools_dir() -> str:
    """获取 ai_tools 目录"""
    try:
        from ..core.bridge import AIAgentBridge
        d = AIAgentBridge.getToolsDir()
        if d:
            return d
    except Exception:
        pass
    return "/data/data/com.wumin.wuminpy/files/ai_tools"


def _run_test_import(func_name: str, file_path: str) -> dict:
    """沙箱中测试导入并执行工具函数"""
    old_stdout = sys.stdout
    old_stderr = sys.stderr
    captured = StringIO()
    sys.stdout = captured
    sys.stderr = captured

    try:
        # 动态加载模块
        import importlib.util
        spec = importlib.util.spec_from_file_location(
            f"skills.{func_name}", file_path)
        if spec is None or spec.loader is None:
            return {"ok": False, "error": "无法加载模块"}

        module = importlib.util.module_from_spec(spec)

        # 沙箱限制：禁止危险 import
        _install_sandbox_imports()

        spec.loader.exec_module(module)

        # 检查函数是否存在
        func = getattr(module, func_name, None)
        if func is None:
            return {"ok": False, "error": f"函数 {func_name} 未定义"}

        # 测试调用（空参数）
        result = func()
        output = captured.getvalue()

        _restore_imports()
        sys.stdout = old_stdout
        sys.stderr = old_stderr

        return {"ok": True, "output": output}
    except Exception as e:
        output = captured.getvalue()
        _restore_imports()
        sys.stdout = old_stdout
        sys.stderr = old_stderr

        return {"ok": False, "error": f"{type(e).__name__}: {e}\n{output}"}


def _llm_fix_code(name: str, original_code: str, error: str, config: dict) -> str:
    """让 LLM 修正工具代码"""
    try:
        from ..llm import get_llm

        prompt = (
            f"以下是一段 AI 生成的 Python 工具代码，执行时出现了错误。请修复代码并只返回修正后的完整函数体（不含 def 行）：\n\n"
            f"工具名: {name}\n"
            f"原始代码:\n```python\n{original_code}\n```\n"
            f"错误信息:\n{error[:1000]}\n\n"
            f"请返回修正后的代码（只返回代码，不要解释）："
        )

        messages = [
            {"role": "system", "content": "你是一个 Python 代码修复助手。只返回修正后的代码。"},
            {"role": "user", "content": prompt},
        ]

        client = get_llm(config)
        response = client.chat(messages)
        text = response.get("content", "")

        # 提取代码块
        if "```python" in text:
            text = text.split("```python", 1)[1].split("```", 1)[0]
        elif "```" in text:
            text = text.split("```", 1)[1].split("```", 1)[0]

        return text.strip()
    except Exception:
        return None


# 沙箱导入限制
_original_import = __builtins__.get("__import__")
_sandbox_active = False

_ALLOWED_MODULES = {
    "json", "math", "re", "datetime", "os.path", "pathlib",
    "collections", "itertools", "functools", "random",
    "base64", "hashlib", "urllib.parse", "html",
}

def _install_sandbox_imports():
    global _sandbox_active
    if _sandbox_active:
        return
    _sandbox_active = True

    def _safe_import(name, *args, **kwargs):
        if name in _ALLOWED_MODULES or name.startswith("wumin."):
            return _original_import(name, *args, **kwargs)
        if name == "wumin.auto":
            return _original_import(name, *args, **kwargs)
        raise ImportError(f"自学习工具不允许导入 {name}（仅限 {_ALLOWED_MODULES} 和 wumin API）")
    __builtins__["__import__"] = _safe_import


def _restore_imports():
    global _sandbox_active
    if not _sandbox_active:
        return
    _sandbox_active = False
    if _original_import:
        __builtins__["__import__"] = _original_import


def _save_tool_schema(name: str, tool_def: dict):
    """将工具 Schema 保存到 ai_tools/ 目录"""
    tools_dir = _get_tools_dir()
    os.makedirs(tools_dir, exist_ok=True)
    filepath = os.path.join(tools_dir, f"{name}.json")
    with open(filepath, "w", encoding="utf-8") as f:
        json.dump(tool_def, f, indent=2, ensure_ascii=False)


def _trigger_reload():
    """触发动态工具重新加载"""
    try:
        from . import _loader
        _loader.reload()
    except Exception:
        pass
