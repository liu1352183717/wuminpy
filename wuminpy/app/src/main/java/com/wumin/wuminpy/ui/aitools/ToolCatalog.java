package com.wumin.wuminpy.ui.aitools;

import com.wumin.wuminpy.R;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * AI 工具目录的扫描与过滤：内置工具、用户自建工具（ai_tools/*.json）、技能（skills/**\/SKILL.md）。
 *
 * 从 AIToolsFragment 抽出来的纯数据逻辑，不碰视图，方便单测。
 */
final class ToolCatalog {

    private ToolCatalog() {
    }

    public static List<Object> builtin() {
        List<AIToolItem> tools = new ArrayList<>();

        // ── 代码操作 ──
        tools.add(new AIToolItem("enable_code_gen", "创建文件", "create_file",
                "在设备上创建或覆盖文本文件", "代码", R.drawable.ic_file));
        tools.add(new AIToolItem("enable_code_gen", "读取文件", "read_file",
                "读取设备上的文本文件内容", "代码", R.drawable.code_open));
        tools.add(new AIToolItem("enable_code_gen", "列出脚本", "list_scripts",
                "列出脚本目录下的所有 .py 文件", "代码", R.drawable.ic_folder));
        tools.add(new AIToolItem("enable_code_gen", "Python 求值", "python_eval",
                "在 Agent 进程内执行 Python 表达式", "代码", R.drawable.code_action));
        tools.add(new AIToolItem("enable_code_gen", "加载技能", "use_skill",
                "加载指定技能的详细指导内容", "代码", R.drawable.ic_bullet));
        tools.add(new AIToolItem("enable_code_gen", "列出技能", "list_skills",
                "列出所有可用技能及其简要描述", "代码", R.drawable.ic_info_dark));
        tools.add(new AIToolItem("enable_code_gen", "创建技能", "create_skill",
                "创建新技能并保存为 SKILL.md 文件", "代码", R.drawable.ic_add));

        // ── 脚本执行 ──
        tools.add(new AIToolItem("enable_execute_script", "执行脚本", "execute_script",
                "让主进程执行一个 Python 脚本文件", "执行", R.drawable.ic_play));
        tools.add(new AIToolItem("enable_read_log", "读取日志", "read_logs",
                "读取应用最近的运行日志", "执行", R.drawable.ic_logger_bar));

        // ── 系统操作 ──
        tools.add(new AIToolItem("enable_open_app", "打开应用", "open_app",
                "通过包名打开设备上的应用", "系统", R.drawable.ic_aichat_dark));

        // ── 设备信息 ──
        tools.add(new AIToolItem("enable_phone_tools", "设备信息", "device_info",
                "获取设备型号、系统版本等信息", "设备", R.drawable.ic_settings));
        tools.add(new AIToolItem("enable_phone_tools", "剪贴板", "clipboard",
                "读取或设置系统剪贴板内容", "设备", R.drawable.ic_doc_bar));

        // ── 自动化（无障碍） ──
        tools.add(new AIToolItem("enable_phone_tools", "截图", "screenshot",
                "截取当前屏幕并保存", "自动化", R.drawable.ic_camera_black_24dp));
        tools.add(new AIToolItem("enable_phone_tools", "界面树", "dump_screen",
                "导出当前界面的 UI 节点树", "自动化", R.drawable.ic_accessibilit_node));
        tools.add(new AIToolItem("enable_phone_tools", "前台应用", "current_app_info",
                "获取当前前台应用信息", "自动化", R.drawable.ic_aichat_dark));
        tools.add(new AIToolItem("enable_phone_tools", "点击坐标", "click_at",
                "在屏幕指定坐标处点击", "自动化", R.drawable.ic_bullet));
        tools.add(new AIToolItem("enable_phone_tools", "滑动屏幕", "swipe_screen",
                "从起点坐标滑动到终点坐标", "自动化", R.drawable.ic_bullet));
        tools.add(new AIToolItem("enable_phone_tools", "输入文字", "type_text",
                "在当前焦点输入框中输入文字", "自动化", R.drawable.ic_file));
        tools.add(new AIToolItem("enable_phone_tools", "查找并点击", "find_and_click_text",
                "查找包含指定文字的控件并点击", "自动化", R.drawable.ic_bullet));
        tools.add(new AIToolItem("enable_phone_tools", "按键", "press_key",
                "模拟按下系统按键（返回/主页等）", "自动化", R.drawable.ic_arrow_back));
        tools.add(new AIToolItem("enable_phone_tools", "启动应用", "launch_app",
                "通过包名或应用名启动应用", "自动化", R.drawable.ic_play));

        // ── 版本控制 ──
        tools.add(new AIToolItem("enable_git_tools", "Git 状态", "git_status",
                "查看 Git 仓库文件变更状态", "版本控制", R.drawable.ic_git_dark));
        tools.add(new AIToolItem("enable_git_tools", "Git 差异", "git_diff",
                "查看文件具体变更内容", "版本控制", R.drawable.ic_git_dark));
        tools.add(new AIToolItem("enable_git_tools", "Git 提交", "git_commit",
                "提交变更并附上提交信息", "版本控制", R.drawable.ic_git_dark));
        tools.add(new AIToolItem("enable_git_tools", "Git 日志", "git_log",
                "查看最近提交记录", "版本控制", R.drawable.ic_git_dark));

        // ── 工具管理（始终启用） ──
        tools.add(new AIToolItem("__always__", "工具列表", "list_tools",
                "列出当前 AI 可用的所有工具", "系统", R.drawable.ic_settings));
        tools.add(new AIToolItem("__always__", "重载工具", "reload_tools",
                "重新加载动态工具目录", "系统", R.drawable.ic_sort));
        tools.add(new AIToolItem("__always__", "保存工具", "save_tool",
                "AI 可将新工具定义保存到本地", "系统", R.drawable.ic_add));

        // 分组
        Map<String, List<AIToolItem>> groups = new LinkedHashMap<>();
        for (AIToolItem t : tools) {
            groups.computeIfAbsent(t.category, k -> new ArrayList<>()).add(t);
        }

        List<Object> result = new ArrayList<>();
        for (Map.Entry<String, List<AIToolItem>> e : groups.entrySet()) {
            result.add(new AIToolsFragment.CategoryHeader(e.getKey(), "builtin"));
            result.addAll(e.getValue());
        }
        return result;
    }

    /** 扫描用户自建工具（ai_tools/*.json） */
    public static List<Object> user() {
        List<Object> result = new ArrayList<>();
        File toolsDir = AIToolsFragment.getUserToolsDir();
        if (toolsDir == null || !toolsDir.isDirectory()) return result;

        File[] files = toolsDir.listFiles((d, n) -> n.endsWith(".json"));
        if (files == null || files.length == 0) return result;

        // 按修改时间倒序
        Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));

        // 过滤掉 mcp_servers.json（不是工具定义）
        List<AIToolItem> userTools = new ArrayList<>();
        for (File f : files) {
            if ("mcp_servers.json".equals(f.getName())) continue;
            AIToolItem item = parseToolJson(f);
            if (item != null) userTools.add(item);
        }

        if (!userTools.isEmpty()) {
            result.add(new AIToolsFragment.CategoryHeader("我的工具 (" + userTools.size() + ")", "user"));
            result.addAll(userTools);
        }
        return result;
    }

    /** 扫描技能目录（files/skills/），解析 SKILL.md 的 YAML front matter */
    public static List<Object> skills() {
        List<Object> result = new ArrayList<>();
        File skillsDir = getSkillsDir();
        if (skillsDir == null || !skillsDir.isDirectory()) return result;

        List<SkillItem> skills = new ArrayList<>();
        scanSkillsRecursive(skillsDir, skillsDir, skills);

        if (skills.isEmpty()) return result;

        result.add(new AIToolsFragment.CategoryHeader("技能 (" + skills.size() + ")", "skill"));
        result.addAll(skills);
        return result;
    }

    private static void scanSkillsRecursive(File currentDir, File rootDir, List<SkillItem> out) {
        File[] files = currentDir.listFiles();
        if (files == null) return;

        for (File f : files) {
            if (f.isDirectory()) {
                scanSkillsRecursive(f, rootDir, out);
            } else if ("SKILL.md".equals(f.getName())) {
                SkillItem skill = parseSkillMd(f, rootDir);
                if (skill != null) out.add(skill);
            }
        }
    }

    private static SkillItem parseSkillMd(File skillFile, File rootDir) {
        try {
            String content = AIToolsFragment.readFile(skillFile);
            // Parse YAML front matter
            Pattern fmPattern = Pattern.compile("^---\\s*\\n(.*?)\\n---", Pattern.DOTALL);
            Matcher m = fmPattern.matcher(content);
            String yaml = "";
            if (m.find()) yaml = m.group(1);

            String name = extractYamlField(yaml, "name", "");
            String desc = extractYamlField(yaml, "description", "");
            String version = extractYamlField(yaml, "version", "");

            // Compute skill id relative to root
            String parentPath = skillFile.getParentFile().getAbsolutePath();
            String rootPath = rootDir.getAbsolutePath();
            String relPath = parentPath;
            if (parentPath.startsWith(rootPath)) {
                relPath = parentPath.substring(rootPath.length());
                if (relPath.startsWith("/")) relPath = relPath.substring(1);
            }
            // On Windows, normalize backslashes
            relPath = relPath.replace("\\", "/");
            String id = relPath.isEmpty() ? name : relPath;

            boolean isBuiltin = AIToolsFragment.BUILTIN_SKILL_IDS.contains(id)
                    || AIToolsFragment.BUILTIN_SKILL_IDS.contains(relPath.replace("/", "_"));

            return new SkillItem(id,
                    name.isEmpty() ? skillFile.getParentFile().getName() : name,
                    desc, version, skillFile.getAbsolutePath(), isBuiltin);
        } catch (Exception e) {
            return null;
        }
    }

    private static String extractYamlField(String yaml, String key, String defaultValue) {
        Pattern p = Pattern.compile("^" + key + ":\\s*(.+)$", Pattern.MULTILINE);
        Matcher m = p.matcher(yaml);
        if (m.find()) return m.group(1).trim();
        return defaultValue;
    }

    private static File getSkillsDir() {
        try {
            File filesDir = new File(
                    android.os.Environment.getDataDirectory(),
                    "data/com.wumin.wuminpy/files/skills");
            if (filesDir.isDirectory()) return filesDir;
        } catch (Exception ignored) {}
        return null;
    }

    private static AIToolItem parseToolJson(File file) {
        try {
            String content = AIToolsFragment.readFile(file);
            JSONObject json = new JSONObject(content);
            String name = json.optString("name", file.getName().replace(".json", ""));
            String desc = json.optString("description", "");
            JSONObject params = json.optJSONObject("parameters");
            JSONObject exec = json.optJSONObject("executor");
            String execType = exec != null ? exec.optString("type", "") : "";
            String execMethod = "";
            if (exec != null) {
                if ("java_bridge".equals(execType) || "java_static".equals(execType)) {
                    execMethod = exec.optString("class", "") + "." + exec.optString("method", "");
                } else {
                    execMethod = exec.optString("module", "") + "." + exec.optString("function", "");
                }
            }
            return new AIToolItem(name, name, desc, execType, execMethod,
                    params, file.getAbsolutePath());
        } catch (Exception e) {
            return null;
        }
    }

    // ── 搜索过滤 ──────────────────────────────────────────────

    public static List<Object> filter(List<Object> items, String filter) {
        if (filter.isEmpty()) return new ArrayList<>(items);
        // 关键词统一转小写，否则输入 CREATE_FILE 搜不到 create_file
        String needle = filter.toLowerCase(java.util.Locale.ROOT);
        List<Object> result = new ArrayList<>();
        String lastCategory = null;
        String lastCatSource = "builtin";
        for (Object obj : items) {
            if (obj instanceof AIToolsFragment.CategoryHeader) {
                AIToolsFragment.CategoryHeader ch = (AIToolsFragment.CategoryHeader) obj;
                lastCategory = ch.title;
                lastCatSource = ch.source;
            } else if (obj instanceof AIToolItem) {
                AIToolItem t = (AIToolItem) obj;
                if (t.name.toLowerCase(java.util.Locale.ROOT).contains(needle)
                        || t.functionName.toLowerCase(java.util.Locale.ROOT).contains(needle)
                        || t.description.toLowerCase(java.util.Locale.ROOT).contains(needle)) {
                    ensureHeader(result, lastCategory, t.source);
                    result.add(t);
                }
            } else if (obj instanceof SkillItem) {
                SkillItem s = (SkillItem) obj;
                if (s.name.toLowerCase(java.util.Locale.ROOT).contains(needle)
                        || s.description.toLowerCase(java.util.Locale.ROOT).contains(needle)
                        || s.id.toLowerCase(java.util.Locale.ROOT).contains(needle)) {
                    ensureHeader(result, lastCategory, "skill");
                    result.add(s);
                }
            }
        }
        return result;
    }

    private static void ensureHeader(List<Object> result, String category, String source) {
        if (category == null) return;
        for (Object r : result) {
            if (r instanceof AIToolsFragment.CategoryHeader && ((AIToolsFragment.CategoryHeader) r).title.equals(category))
                return;
        }
        result.add(new AIToolsFragment.CategoryHeader(category, source));
    }

}
