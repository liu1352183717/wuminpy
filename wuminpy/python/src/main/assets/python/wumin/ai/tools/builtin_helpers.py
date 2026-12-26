"""预置工具的 Python 执行器实现

device_info, clipboard, save_tool 等工具的后端逻辑。
"""

import json
import os
from ..core.bridge import JavaClass, get_scripts_dir


def _script_root(path: str = "") -> str:
    return str(path).strip() if path else get_scripts_dir()


def get_device_time(format: str = "%Y-%m-%d %H:%M:%S", **kwargs) -> str:
    """获取当前设备时间，支持自定义格式"""
    import datetime
    try:
        now = datetime.datetime.now()
        return now.strftime(format)
    except Exception as e:
        return f"获取时间失败: {e}"


def get_device_info(**kwargs) -> str:
    """获取设备基本信息"""
    try:
        Build = JavaClass("android.os.Build")
        BuildVersion = JavaClass("android.os.Build$VERSION")
        info = {
            "型号": Build.MODEL or "unknown",
            "制造商": Build.MANUFACTURER or "unknown",
            "Android 版本": BuildVersion.RELEASE or "unknown",
            "SDK 版本": str(BuildVersion.SDK_INT) if BuildVersion.SDK_INT else "unknown",
            "设备代号": Build.DEVICE or "unknown",
            "产品名": Build.PRODUCT or "unknown",
        }
        lines = [f"{k}: {v}" for k, v in info.items()]
        return "\n".join(lines)
    except Exception as e:
        return f"获取设备信息失败: {e}"


def list_memories(category: str = "", tag: str = "", **kwargs) -> str:
    """列出键值记忆和向量记忆的合并视图。"""
    from .executor import _list_memories
    return _list_memories({"category": category, "tag": tag})


def forget_memory(key: str = "", **kwargs) -> str:
    """删除同名键值记忆和向量记忆。"""
    from .executor import _forget
    return _forget({"key": key})


def clipboard(**kwargs) -> str:
    """读取或写入剪贴板"""
    action = kwargs.get("action", "read")
    try:
        if action == "write":
            text = kwargs.get("text", "")
            if not text:
                return "❌ 写入剪贴板需要提供 text 参数"
            _clipboard_set(text)
            return f"✅ 已写入剪贴板: {text[:100]}"
        else:
            content = _clipboard_get()
            return content if content else "(剪贴板为空)"
    except Exception as e:
        return f"剪贴板操作失败: {e}"


def _clipboard_get() -> str:
    ctx = _get_app_context()
    svc = ctx.getSystemService("clipboard")
    clip = svc.getPrimaryClip()
    if clip and clip.getItemCount() > 0:
        return str(clip.getItemAt(0).getText() or "")
    return ""


def _clipboard_set(text: str) -> None:
    ctx = _get_app_context()
    svc = ctx.getSystemService("clipboard")
    ClipData = JavaClass("android.content.ClipData")
    clip = ClipData.newPlainText("ai_agent", text)
    svc.setPrimaryClip(clip)


def save_tool(**kwargs) -> str:
    """保存一个动态工具定义到 ai_tools 目录"""
    name = kwargs.get("name", "").strip()
    description = kwargs.get("description", "").strip()
    parameters = kwargs.get("parameters", {"type": "object", "properties": {}})
    exec_type = kwargs.get("executor_type", "python")
    exec_method = kwargs.get("executor_method", "")
    exec_args = kwargs.get("executor_args", [])
    code = kwargs.get("code", "").strip()

    if not name or not description:
        return "❌ 工具名称和描述不能为空"

    executor = {"type": exec_type}
    if exec_type == "java_bridge":
        executor["method"] = exec_method
        executor["args"] = exec_args
    elif exec_type == "java_static":
        parts = exec_method.rsplit(".", 1)
        executor["class"] = parts[0]
        executor["method"] = parts[1] if len(parts) > 1 else exec_method
        executor["args"] = exec_args
    elif exec_type == "python":
        if code:
            # 🆕 新格式：有代码 → module=工具名, function="run"（自动，无需手动指定）
            executor["module"] = name
            executor["function"] = "run"
        elif exec_method:
            parts = exec_method.rsplit(".", 1)
            executor["module"] = parts[0]
            executor["function"] = parts[1] if len(parts) > 1 else "run"
        else:
            executor["module"] = name
            executor["function"] = "run"

    tool_def = {
        "name": name,
        "description": description,
        "parameters": parameters,
        "executor": executor,
    }

    from ..core.bridge import AIAgentBridge
    tools_dir = AIAgentBridge.getToolsDir()
    if not tools_dir:
        return "❌ 无法获取工具目录"
    os.makedirs(tools_dir, exist_ok=True)

    # 保存 JSON 定义
    json_path = os.path.join(tools_dir, f"{name}.json")
    with open(json_path, "w", encoding="utf-8") as f:
        json.dump(tool_def, f, indent=2, ensure_ascii=False)

    msg = f"✅ 工具已保存: {name}\n📄 {json_path}"

    # 🆕 如果有 Python 代码，保存到 py/{name}.py
    if code and exec_type == "python":
        py_dir = os.path.join(tools_dir, "py")
        os.makedirs(py_dir, exist_ok=True)
        py_path = os.path.join(py_dir, f"{name}.py")
        with open(py_path, "w", encoding="utf-8") as f:
            f.write(code)
        msg += f"\n🐍 {py_path}"

    msg += "\n调用 reload_tools 使其立即生效"
    return msg


# ── 文件探索工具 ──────────────────────────────────────────────────

# 需要跳过的目录名
_SKIP_DIRS = {
    ".git", ".hg", ".svn", "node_modules", "__pycache__",
    ".cache", ".mypy_cache", ".pytest_cache", ".next", ".nuxt",
    ".turbo", ".vercel", ".venv", "venv", "build", "dist",
    "out", "target", ".gradle", ".idea", ".vscode",
}

# 二进制文件扩展名（跳过内容搜索）
_BINARY_EXT = {
    ".apk", ".aab", ".jar", ".so", ".o", ".a", ".dex", ".class",
    ".png", ".jpg", ".jpeg", ".gif", ".bmp", ".webp", ".ico",
    ".mp3", ".mp4", ".avi", ".mov", ".mkv", ".wav", ".flac",
    ".zip", ".tar", ".gz", ".bz2", ".7z", ".rar",
    ".ttf", ".otf", ".woff", ".woff2",
    ".db", ".sqlite", ".bin", ".dat", ".keystore",
}


def search_content(pattern: str, path: str = "",
                   glob_filter: str = "", context: int = 0,
                   case_sensitive: bool = False, **kwargs) -> str:
    """递归搜索文件内容，类似 grep -rn"""
    import re
    import fnmatch

    if not pattern:
        return "❌ pattern 不能为空"
    search_root = _script_root(path)
    if not os.path.isdir(search_root):
        return f"❌ 目录不存在: {search_root}"

    try:
        flags = 0 if case_sensitive else re.IGNORECASE
        regex = re.compile(pattern, flags)
    except re.error as e:
        return f"❌ 正则表达式错误: {e}"

    matches = []
    file_count = 0
    hit_count = 0
    MAX_FILES = 200
    MAX_HITS = 500
    MAX_MATCH_LEN = 300

    for root, dirs, files in os.walk(search_root):
        # 跳过目录
        dirs[:] = [d for d in dirs if d not in _SKIP_DIRS and not d.startswith(".")]

        for filename in files:
            if file_count >= MAX_FILES:
                matches.append(f"... (已扫描 {MAX_FILES} 个文件，达到上限)")
                break

            if glob_filter and not fnmatch.fnmatch(filename, glob_filter):
                continue

            ext = os.path.splitext(filename)[1].lower()
            if ext in _BINARY_EXT:
                continue

            filepath = os.path.join(root, filename)
            file_count += 1

            try:
                with open(filepath, "r", encoding="utf-8", errors="ignore") as f:
                    lines = f.readlines()
            except Exception:
                continue

            for i, line in enumerate(lines):
                if hit_count >= MAX_HITS:
                    break
                if regex.search(line):
                    hit_count += 1
                    rel_path = os.path.relpath(filepath, search_root)
                    stripped = line.rstrip("\n\r")
                    if len(stripped) > MAX_MATCH_LEN:
                        stripped = stripped[:MAX_MATCH_LEN] + "..."
                    entry = f"{rel_path}:{i + 1}: {stripped}"

                    if context > 0:
                        ctx_lines = []
                        start = max(0, i - context)
                        end = min(len(lines), i + context + 1)
                        for ci in range(start, end):
                            prefix = ">" if ci == i else " "
                            cl = lines[ci].rstrip("\n\r")
                            if len(cl) > 200:
                                cl = cl[:200] + "..."
                            ctx_lines.append(f"  {prefix} L{ci+1}: {cl}")
                        entry += "\n" + "\n".join(ctx_lines)
                    matches.append(entry)

        if file_count >= MAX_FILES or hit_count >= MAX_HITS:
            break

    if not matches:
        return f"未找到匹配 '{pattern}' 的内容 (扫描 {file_count} 个文件)"
    result = "\n".join(matches)
    if hit_count >= MAX_HITS:
        result += f"\n...(达到 {MAX_HITS} 条匹配上限)"
    return result


def search_files(pattern: str, path: str = "", **kwargs) -> str:
    """按文件名搜索"""
    import fnmatch

    if not pattern:
        return "❌ pattern 不能为空"
    search_root = _script_root(path)
    if not os.path.isdir(search_root):
        return f"❌ 目录不存在: {search_root}"

    results = []
    MAX_RESULTS = 100
    count = 0

    for root, dirs, files in os.walk(search_root):
        dirs[:] = [d for d in dirs if d not in _SKIP_DIRS and not d.startswith(".")]

        for filename in files:
            if count >= MAX_RESULTS:
                break
            # 不区分大小写的子字符串匹配或 glob 匹配
            if pattern.lower() in filename.lower() or fnmatch.fnmatch(filename, pattern):
                rel = os.path.relpath(os.path.join(root, filename), search_root)
                results.append(rel)
                count += 1
        if count >= MAX_RESULTS:
            break

    if not results:
        return f"未找到匹配 '{pattern}' 的文件"
    return "\n".join(results[:MAX_RESULTS])


def glob_search(pattern: str, path: str = "", **kwargs) -> str:
    """使用 glob 模式匹配文件"""
    import glob as glob_mod

    if not pattern:
        return "❌ pattern 不能为空"
    search_root = _script_root(path)
    if not os.path.isdir(search_root):
        return f"❌ 目录不存在: {search_root}"

    # 递归 glob
    full_pattern = os.path.join(search_root, pattern)
    results = []
    MAX_RESULTS = 200

    try:
        matches = glob_mod.glob(full_pattern, recursive=True)
        for m in matches:
            if len(results) >= MAX_RESULTS:
                break
            if os.path.isfile(m):
                rel = os.path.relpath(m, search_root)
                # 跳过不需要的目录
                skip = False
                for part in rel.split(os.sep):
                    if part in _SKIP_DIRS:
                        skip = True
                        break
                if not skip:
                    results.append(rel)
    except Exception as e:
        return f"glob 搜索出错: {e}"

    if not results:
        return f"未找到匹配 '{pattern}' 的文件"
    return "\n".join(results)


def directory_tree(path: str = "", max_depth: int = 2, **kwargs) -> str:
    """递归列出目录结构"""
    search_root = _script_root(path)
    if not os.path.isdir(search_root):
        return f"❌ 目录不存在: {search_root}"

    depth = max(0, min(int(max_depth), 5))  # 最大 5 层

    def _walk(dirpath, prefix, current_depth):
        if current_depth > depth:
            return []
        lines = []
        try:
            entries = sorted(os.listdir(dirpath))
        except PermissionError:
            return [f"{prefix}[权限不足]"]
        except Exception:
            return []

        dirs = [e for e in entries if os.path.isdir(os.path.join(dirpath, e))
                and e not in _SKIP_DIRS and not e.startswith(".")]
        files = [e for e in entries if os.path.isfile(os.path.join(dirpath, e))]

        # 限制显示数量
        max_show = 50
        total = len(dirs) + len(files)
        shown = 0

        for d in dirs:
            if shown >= max_show:
                lines.append(f"{prefix}├── ... ({total - shown} more entries)")
                break
            lines.append(f"{prefix}├── {d}/")
            sub_lines = _walk(os.path.join(dirpath, d), prefix + "│   ", current_depth + 1)
            lines.extend(sub_lines)
            shown += 1

        for f in files:
            if shown >= max_show:
                lines.append(f"{prefix}├── ... ({total - shown} more entries)")
                break
            lines.append(f"{prefix}├── {f}")
            shown += 1

        return lines

    lines = [os.path.basename(search_root) + "/"]
    lines.extend(_walk(search_root, "", 0))
    return "\n".join(lines)


def list_directory(path: str = "", **kwargs) -> str:
    """列出单层目录"""
    search_root = _script_root(path)
    if not os.path.isdir(search_root):
        return f"❌ 目录不存在: {search_root}"

    try:
        entries = sorted(os.listdir(search_root))
    except PermissionError:
        return "❌ 权限不足"
    except Exception as e:
        return f"❌ 读取目录失败: {e}"

    if not entries:
        return "(空目录)"

    lines = []
    for e in entries:
        full = os.path.join(search_root, e)
        if os.path.isdir(full):
            lines.append(f"{e}/")
        else:
            lines.append(e)
    return "\n".join(lines)


def _get_app_context():
    ActivityThread = JavaClass("android.app.ActivityThread")
    return ActivityThread.currentApplication()
