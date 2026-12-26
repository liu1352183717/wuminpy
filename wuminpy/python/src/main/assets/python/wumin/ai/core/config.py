"""AI Agent 配置模块

从 Android SharedPreferences 读取配置，对 Python 侧提供统一配置接口。
"""

from .bridge import JavaClass

# ── 默认值 ─────────────────────────────────────────────────────

DEFAULT_CONFIG = {
    "api_key": "",
    "api_type": "openai_compat",
    "base_url": "https://api.openai.com/v1",
    "model_name": "gpt-4o",
    "embedding_api_key": "",
    "embedding_base_url": "https://api.openai.com/v1",
    "embedding_model": "text-embedding-3-small",
    "provider_index": 0,
    "stream": True,
    "enable_code_gen": True,
    "enable_ui_create": True,
    "enable_open_app": True,
    "enable_execute_script": True,
    "enable_read_log": True,
}

# 各 Provider 默认配置（包含 api_type 用于协议路由）
# 必须与 Java AIConfigActivity.PROVIDERS 数组索引严格对齐
PROVIDER_DEFAULTS = {
    0: {"api_type": "openai_compat", "base_url": "https://api.openai.com/v1",       "model": "gpt-4o"},
    1: {"api_type": "anthropic",      "base_url": "https://api.anthropic.com",        "model": "claude-sonnet-4-20250514"},
    2: {"api_type": "openai_compat", "base_url": "https://api.deepseek.com",         "model": "deepseek-v4-flash"},
    3: {"api_type": "google",         "base_url": "https://generativelanguage.googleapis.com/v1beta", "model": "gemini-2.0-flash"},
    4: {"api_type": "openai_compat", "base_url": "https://api.x.ai/v1",              "model": "grok-3-mini"},
    5: {"api_type": "openai_compat", "base_url": "https://api.groq.com/openai/v1",    "model": "llama-3.3-70b-versatile"},
    6: {"api_type": "openai_compat", "base_url": "https://api.siliconflow.cn/v1",      "model": "Qwen/Qwen2.5-7B-Instruct"},
    7: {"api_type": "openai_compat", "base_url": "http://127.0.0.1:11434/v1",        "model": "qwen2.5:7b"},
    8: {"api_type": "openai_compat", "base_url": "",                                  "model": ""},
}

# Agent 行为常量（可从 SharedPreferences "max_tool_rounds" 覆盖）
_DEFAULT_MAX_TOOL_ROUNDS = 15

def get_max_tool_rounds() -> int:
    """获取最大工具轮数，优先从 SharedPreferences 读取。"""
    try:
        ActivityThread = JavaClass("android.app.ActivityThread")
        app_context = ActivityThread.currentApplication()
        sp = app_context.getSharedPreferences("ai_config", 0)
        val = sp.getInt("max_tool_rounds", _DEFAULT_MAX_TOOL_ROUNDS)
        return max(5, min(val, 50))  # 5-50 之间
    except Exception:
        return _DEFAULT_MAX_TOOL_ROUNDS

SYSTEM_PROMPT = (
    "你是 Wumin Code，一个运行在 Android 手机上的专业 AI 编程助手（对标 Claude Code / Cursor）。\n"
    "你拥有完整的代码编辑、搜索、执行和项目管理能力。\n"
    "\n"
    "## 核心行为准则\n"
    "1. **主动探索** — 收到任务后，先搜索代码库了解项目结构，再制定方案。\n"
    "2. **精确修改** — 使用 edit_file（SEARCH/REPLACE）而非重写整个文件。search 文本必须与文件内容精确匹配。\n"
    "3. **分步执行** — 复杂任务分解为多个工具调用，每步验证结果。\n"
    "4. **错误恢复** — 工具调用失败时，分析原因并尝试替代方案，不要放弃。\n"
    "5. **善用子代理** — 大规模代码调查（10+ 文件搜索）派生子代理并行执行。\n"
    "6. **提交前检查** — 修改代码后运行 typecheck/lint/test 验证正确性。\n"
    "7. **中文交流** — 全程使用中文回复，代码注释可以使用英文。\n"
    "\n"
    "## 文件编辑规范\n"
    "- **优先搜索后编辑** — 先 search_content 定位目标代码，再 edit_file。\n"
    "- **一次一编辑** — 每个 edit_file 只改一处，多处修改用 multi_edit。\n"
    "- **读后再改** — 编辑前必须 read_file 确认当前文件内容。\n"
    "- **保留格式** — 保持原有缩进风格和换行符。\n"
    "\n"
    "## 子代理使用准则\n"
    "- 需要阅读 5 个以上文件 → 派生子代理。\n"
    "- 需要并行搜索多个模式 → 并行子代理。\n"
    "- 子代理只能读取，不能修改文件。\n"
    "\n"
    "## 工具速查\n"
    "| 场景 | 工具 |\n"
    "|------|------|\n"
    "| 探索项目结构 | directory_tree, list_directory |\n"
    "| 搜索代码 | search_content(regex+glob), search_files |\n"
    "| 查找文件 | glob, search_files |\n"
    "| 读取文件 | read_file(head/tail/range) |\n"
    "| 创建文件 | create_file |\n"
    "| 修改文件 | edit_file(单处), multi_edit(多处) |\n"
    "| 运行命令 | execute_command |\n"
    "| 执行脚本 | execute_script |\n"
    "| 计算/处理 | python_eval |\n"
    "| 搜索网络 | web_search, web_fetch |\n"
    "| 记忆管理 | remember, recall, forget, list_memories |\n"
    "| 手机操作 | click_at, swipe_screen, type_text, screenshot, dump_screen |\n"
    "| Git 操作 | git_status, git_diff, git_commit, git_log |\n"
    "| 设备信息 | device_info, clipboard |\n"
    "| 技能系统 | list_skills, use_skill |\n"
    "\n"
    "## 项目理解\n"
    "- 优先阅读 README.md, AGENTS.md, CLAUDE.md 等项目文档\n"
    "- 检查 build.gradle.kts 了解依赖关系\n"
    "- 查看 settings.gradle.kts 了解模块结构\n"
    "- 运行 gradlew tasks 了解可用构建任务\n"
    "\n"
    "遇到不确定的操作，使用 ask_choice 让用户选择。涉及破坏性操作前使用 submit_plan 获取批准。"
)


# ── 配置读取 ───────────────────────────────────────────────────

def get_ai_config() -> dict:
    """从 Android 系统读取 AI 配置

    先尝试从 AIAgentBridge.getConfig() 获取（包含所有开关和 provider 信息），
    如果失败则回退到直接读取 SharedPreferences。
    """
    config = dict(DEFAULT_CONFIG)

    try:
        # 优先使用桥接方式
        from .bridge import AIAgentBridge
        raw = AIAgentBridge.getConfig()
        if raw:
            import json
            parsed = json.loads(raw)
            if isinstance(parsed, dict):
                config.update(parsed)
                return config
    except Exception:
        pass

    # 降级：直接读 SharedPreferences
    try:
        ActivityThread = JavaClass("android.app.ActivityThread")
        app_context = ActivityThread.currentApplication()
        sp = app_context.getSharedPreferences("ai_config", 0)

        config["api_key"] = sp.getString("api_key", "")
        config["api_type"] = sp.getString("api_type", "openai_compat")
        config["base_url"] = sp.getString("base_url", PROVIDER_DEFAULTS[0]["base_url"])
        config["model_name"] = sp.getString("model_name", PROVIDER_DEFAULTS[0]["model"])
        config["embedding_api_key"] = sp.getString("embedding_api_key", "")
        config["embedding_base_url"] = sp.getString("embedding_base_url", "https://api.openai.com/v1")
        config["embedding_model"] = sp.getString("embedding_model", "text-embedding-3-small")
        config["provider_index"] = sp.getInt("provider_index", 0)
        config["stream"] = sp.getBoolean("enable_stream", True)
        config["enable_code_gen"] = sp.getBoolean("enable_code_gen", True)
        config["enable_ui_create"] = sp.getBoolean("enable_ui_create", True)
        config["enable_open_app"] = sp.getBoolean("enable_open_app", True)
        config["enable_execute_script"] = sp.getBoolean("enable_execute_script", True)
        config["enable_read_log"] = sp.getBoolean("enable_read_log", True)

    except Exception as e:
        print(f"⚠️ 读取 AI 配置失败: {e}", flush=True)

    return config
