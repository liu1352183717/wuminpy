"""Java ↔ Python 桥接模块

通过 PythonRunner 注入的 JNI 桥，调用 AIAgentBridge (Java) 的静态方法。
所有与 Java 端的通信都经过此模块。

支持扩展事件: IMAGE / CODE / ERROR / TOOL_CONFIRM / PLAN / TODO / CHOICE

⚠️ 关键：所有 JavaClass 实例必须在主线程创建并缓存。
   Worker 线程 (ThreadPoolExecutor) attach JVM 时没有 app classloader，
   直接 new JavaClass() 会报 "Java class not found"。
   通过 _get_cached() 复用主线程创建的实例即可规避此问题。
"""

from wumin.bridge import JavaClass as _RawJavaClass
import json


# ── JavaClass 实例缓存（模块加载时在主线程预创建） ──────────────

_JAVA_CLASS_CACHE = {}

def _get_cached(class_name: str):
    """获取缓存的 JavaClass 实例。首次访问在主线程创建并缓存。"""
    if class_name not in _JAVA_CLASS_CACHE:
        jc = _RawJavaClass(class_name)
        # 强制触发懒加载的 class 解析（在主线程完成）
        try:
            jc.hashCode()
        except Exception:
            pass
        _JAVA_CLASS_CACHE[class_name] = jc
    return _JAVA_CLASS_CACHE[class_name]


def JavaClass(class_name: str):
    """wumin.bridge.JavaClass 的线程安全替代品。

    所有文件只需把 import 从 `from wumin.bridge import JavaClass`
    改为 `from ..core.bridge import JavaClass` 即可自动获得缓存保护。
    """
    return _get_cached(class_name)


# 预加载所有已知的 Java bridge 类（在主线程完成 class 解析）
_PRELOAD_CLASSES = [
    'com.wumin.ai.AIAgentBridge',
    'com.wumin.ai.AITerminalBridge',
    'com.wumin.ai.AIMemoryStore',
    'com.wumin.ai.WebSearchBridge',
]
for _cls_name in _PRELOAD_CLASSES:
    try:
        _get_cached(_cls_name)
    except Exception:
        pass

AIAgentBridge = _get_cached('com.wumin.ai.AIAgentBridge')


# ── Bridge API（内部使用 _get_cached 而非直接 new JavaClass） ──


def send_status(task_id: str, status: str, extra: dict = None):
    """发送状态更新（打字指示器、工具名称等）

    Args:
        task_id: 任务 ID
        status: 状态文本（UI 显示）
        extra: 附加数据字典，可选键：
            - tool_call_id: str  — 工具调用唯一 ID
            - tool_name: str     — 工具名称
            - params: str        — 工具参数 JSON
            - duration: str/int  — 执行耗时
            - result: str        — 执行结果预览
    """
    try:
        bridge = _get_cached('com.wumin.ai.AIAgentBridge')
        if extra:
            extra_json = json.dumps(extra, ensure_ascii=False)
            bridge.sendStatus(task_id, status, extra_json)
        else:
            bridge.sendStatus(task_id, status)
    except Exception as e:
        print(f"[bridge] sendStatus failed: {e}", flush=True)


def send_result(task_id: str, text: str, tools_used: str = "[]"):
    """发送最终结果

    Args:
        task_id: 任务 ID
        text: 最终回复文本
        tools_used: 使用的工具名称列表 JSON
    """
    try:
        _get_cached('com.wumin.ai.AIAgentBridge').sendResult(task_id, text, tools_used)
    except Exception as e:
        print(f"[bridge] sendResult failed: {e}", flush=True)


def send_chunk(task_id: str, chunk: str):
    """发送流式文本块"""
    try:
        _get_cached('com.wumin.ai.AIAgentBridge').sendChunk(task_id, chunk)
    except Exception as e:
        print(f"[bridge] sendChunk failed: {e}", flush=True)


def is_task_cancelled(task_id: str) -> bool:
    """查询 Java 侧是否请求取消当前任务。"""
    if not task_id:
        return False
    try:
        return bool(_get_cached('com.wumin.ai.AIAgentBridge').isTaskCancelled(task_id))
    except Exception:
        return False


def clear_task_cancelled(task_id: str):
    """清理已消费的取消标记。"""
    if not task_id:
        return
    try:
        _get_cached('com.wumin.ai.AIAgentBridge').clearTaskCancelled(task_id)
    except Exception:
        pass


def pop_next_task() -> str:
    """从任务队列弹出一个任务（JSON 字符串）"""
    try:
        return _get_cached('com.wumin.ai.AIAgentBridge').takeNextTask()
    except Exception:
        return ""


def get_ai_config() -> dict:
    """实时获取 AI 配置（从 SharedPreferences）"""
    try:
        raw = _get_cached('com.wumin.ai.AIAgentBridge').getConfig()
        return json.loads(raw) if raw else {}
    except Exception:
        return {}


# ── 扩展事件 ─────────────────────────────────────────────────

def send_extra(task_id: str, extra_type: str, text: str, extra_json: str = "{}"):
    """发送扩展事件

    Args:
        task_id: 任务 ID
        extra_type: 事件类型 (image / code / error / tool_confirm)
        text: 主要文本内容
        extra_json: 附加 JSON 数据字符串
    """
    try:
        _get_cached('com.wumin.ai.AIAgentBridge').sendExtra(task_id, extra_type, text, extra_json)
    except Exception as e:
        print(f"[bridge] sendExtra({extra_type}) failed: {e}", flush=True)


def send_image(task_id: str, description: str,
               format: str = "png", base64_data: str = None, url: str = None):
    """发送图片

    Args:
        task_id: 任务 ID
        description: 图片描述
        format: 图片格式 (png/jpeg/webp)
        base64_data: base64 编码的图片数据
        url: 图片 URL（与 base64_data 二选一）
    """
    try:
        _get_cached('com.wumin.ai.AIAgentBridge').sendImage(
            task_id, description, format, base64_data or "", url or "")
    except Exception as e:
        print(f"[bridge] sendImage failed: {e}", flush=True)


def send_code(task_id: str, code: str, language: str = "",
              description: str = ""):
    """发送代码块

    Args:
        task_id: 任务 ID
        code: 代码内容
        language: 编程语言
        description: 代码描述
    """
    try:
        _get_cached('com.wumin.ai.AIAgentBridge').sendCode(task_id, code, language, description)
    except Exception as e:
        print(f"[bridge] sendCode failed: {e}", flush=True)


def send_error(task_id: str, message: str, traceback_str: str = ""):
    """发送错误信息

    Args:
        task_id: 任务 ID
        message: 错误消息
        traceback_str: 堆栈跟踪（可选）
    """
    try:
        _get_cached('com.wumin.ai.AIAgentBridge').sendError(task_id, message, traceback_str)
    except Exception as e:
        print(f"[bridge] sendError failed: {e}", flush=True)


# ── Plan / Todo / Choice 事件 ─────────────────────────────────

def send_plan(task_id: str, event_type: str, text: str, extra_json: str = "{}"):
    """发送 Plan 相关事件

    Args:
        task_id: 任务 ID
        event_type: 子类型 (plan_approval / plan_status / plan_step)
        text: 显示文本
        extra_json: 附加 JSON
    """
    try:
        _get_cached('com.wumin.ai.AIAgentBridge').sendPlan(task_id, event_type, text, extra_json)
    except Exception as e:
        print(f"[bridge] sendPlan failed: {e}", flush=True)


def send_todo(task_id: str, event_type: str, text: str, extra_json: str = "{}"):
    """发送 Todo 更新事件"""
    try:
        _get_cached('com.wumin.ai.AIAgentBridge').sendTodo(task_id, event_type, text, extra_json)
    except Exception as e:
        print(f"[bridge] sendTodo failed: {e}", flush=True)


def send_choice(task_id: str, event_type: str, text: str, extra_json: str = "{}"):
    """发送 Choice 选择事件"""
    try:
        _get_cached('com.wumin.ai.AIAgentBridge').sendChoice(task_id, event_type, text, extra_json)
    except Exception as e:
        print(f"[bridge] sendChoice failed: {e}", flush=True)


# ── 工具使用的便捷方法 ─────────────────────────────────────────

def get_scripts_dir() -> str:
    try:
        return _get_cached('com.wumin.ai.AIAgentBridge').getScriptsDir()
    except Exception:
        return "/storage/emulated/0/PYScripts"


def run_script(file_path: str) -> str:
    try:
        return _get_cached('com.wumin.ai.AIAgentBridge').runScript(file_path)
    except Exception as e:
        return f"ERROR: {e}"


def get_tools_dir() -> str:
    try:
        return _get_cached('com.wumin.ai.AIAgentBridge').getToolsDir()
    except Exception:
        return ""


def get_skills_dir() -> str:
    try:
        return _get_cached('com.wumin.ai.AIAgentBridge').getSkillsDir()
    except Exception:
        return ""


# ── 工具交互历史 ──────────────────────────────────────────────

def send_tool_history(task_id: str, tool_messages_json: str):
    """发送工具交互历史（tool_calls + tool 结果），供 Java 侧存入 mHistory。

    Args:
        task_id: 任务 ID
        tool_messages_json: JSON 数组，包含 assistant(带 tool_calls) 和 tool 角色消息
    """
    try:
        _get_cached('com.wumin.ai.AIAgentBridge').sendExtra(
            task_id, "tool_history", "", tool_messages_json)
    except Exception as e:
        print(f"[bridge] send_tool_history failed: {e}", flush=True)
