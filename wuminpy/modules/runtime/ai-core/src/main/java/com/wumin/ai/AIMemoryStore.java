package com.wumin.ai;

import android.content.Context;
import android.util.Log;

import com.wumin.core.AppContext;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.BufferedReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * AI 持久记忆存储
 * <p>
 * 将 AI 记忆持久化到 JSON 文件，支持跨会话保存和检索。
 * 记忆文件存储在 ai_memories/ 目录下，每条记忆一个 JSON 文件。
 * <p>
 * 记忆结构: { key, content, category, created_at, updated_at }
 */
public class AIMemoryStore {
    private static final String TAG = "AIMemoryStore";
    private static final String MEMORY_DIR = "ai_memories";
    private static final Object FILE_LOCK = new Object();

    // ── 目录管理 ──────────────────────────────────────────────

    private static File getMemoryDir() {
        Context ctx = AppContext.get();
        if (ctx == null) return new File("/data/local/tmp/ai_memories");
        File dir = new File(ctx.getFilesDir(), MEMORY_DIR);
        if (!dir.exists()) {
            dir.mkdirs();
        }
        return dir;
    }

    // ── 记忆 CRUD ─────────────────────────────────────────────

    /**
     * 保存或更新一条记忆
     *
     * @param key      记忆标识（唯一）
     * @param content  记忆内容
     * @param category 分类标签（如 "user_pref", "project", "knowledge"）
     * @return 操作结果
     */
    public static String remember(String key, String content, String category) {
        if (key == null || key.trim().isEmpty()) {
            return "ERROR: key 不能为空";
        }
        if (content == null || content.trim().isEmpty()) {
            return "ERROR: content 不能为空";
        }

        synchronized (FILE_LOCK) {
            try {
                File dir = getMemoryDir();
                // 清理 key 中的非法文件名字符
                String safeKey = key.replaceAll("[^a-zA-Z0-9_\\-.]", "_");
                File file = new File(dir, safeKey + ".json");

                JSONObject memory = new JSONObject();
                if (file.exists()) {
                    // 读取已存在的记忆，保留 created_at
                    String existing = readFile(file);
                    if (!existing.isEmpty()) {
                        JSONObject old = new JSONObject(existing);
                        memory.put("created_at", old.optString("created_at",
                                String.valueOf(System.currentTimeMillis())));
                    }
                }

                memory.put("key", key);
                memory.put("content", content);
                memory.put("category", category != null ? category : "general");
                if (!memory.has("created_at")) {
                    memory.put("created_at", String.valueOf(System.currentTimeMillis()));
                }
                memory.put("updated_at", String.valueOf(System.currentTimeMillis()));

                writeFile(file, memory.toString(2));
                Log.d(TAG, "Memory saved: " + key);
                return "✅ 记忆已保存: " + key;

            } catch (Exception e) {
                Log.e(TAG, "remember error: " + key, e);
                return "ERROR: 保存记忆失败 - " + e.getMessage();
            }
        }
    }

    /**
     * 读取一条记忆
     *
     * @param key 记忆标识
     * @return 记忆内容 JSON，或错误信息
     */
    public static String recall(String key) {
        if (key == null || key.trim().isEmpty()) {
            return "ERROR: key 不能为空";
        }

        synchronized (FILE_LOCK) {
            try {
                File dir = getMemoryDir();
                String safeKey = key.replaceAll("[^a-zA-Z0-9_\\-.]", "_");
                File file = new File(dir, safeKey + ".json");

                if (!file.exists()) {
                    return "❌ 记忆不存在: " + key;
                }

                String content = readFile(file);
                if (content.isEmpty()) {
                    return "❌ 记忆为空: " + key;
                }

                JSONObject memory = new JSONObject(content);
                return "📌 " + memory.optString("key", key) +
                        "\n分类: " + memory.optString("category", "general") +
                        "\n内容: " + memory.optString("content", "") +
                        "\n更新时间: " + formatTimestamp(memory.optString("updated_at", ""));

            } catch (Exception e) {
                Log.e(TAG, "recall error: " + key, e);
                return "ERROR: 读取记忆失败 - " + e.getMessage();
            }
        }
    }

    /**
     * 删除一条记忆
     *
     * @param key 记忆标识
     * @return 操作结果
     */
    public static String forget(String key) {
        if (key == null || key.trim().isEmpty()) {
            return "ERROR: key 不能为空";
        }

        synchronized (FILE_LOCK) {
            try {
                File dir = getMemoryDir();
                String safeKey = key.replaceAll("[^a-zA-Z0-9_\\-.]", "_");
                File file = new File(dir, safeKey + ".json");

                if (!file.exists()) {
                    return "❌ 记忆不存在: " + key;
                }

                if (file.delete()) {
                    return "✅ 已删除记忆: " + key;
                } else {
                    return "ERROR: 删除失败";
                }

            } catch (Exception e) {
                Log.e(TAG, "forget error: " + key, e);
                return "ERROR: 删除记忆失败 - " + e.getMessage();
            }
        }
    }

    /**
     * 列出所有记忆（可选按分类过滤）
     *
     * @param category 分类过滤（空字符串或 null 表示全部）
     * @return 记忆列表
     */
    public static String listMemories(String category) {
        synchronized (FILE_LOCK) {
            try {
                File dir = getMemoryDir();
                File[] files = dir.listFiles((d, name) -> name.endsWith(".json"));

                if (files == null || files.length == 0) {
                    return "📋 暂无保存的记忆";
                }

                JSONArray result = new JSONArray();
                for (File file : files) {
                    try {
                        String content = readFile(file);
                        if (content.isEmpty()) continue;
                        JSONObject memory = new JSONObject(content);

                        String cat = memory.optString("category", "general");
                        if (category != null && !category.isEmpty() && !cat.equals(category)) {
                            continue;
                        }

                        JSONObject summary = new JSONObject();
                        summary.put("key", memory.optString("key", "?"));
                        summary.put("category", cat);
                        summary.put("preview", truncate(memory.optString("content", ""), 80));
                        summary.put("updated_at", formatTimestamp(
                                memory.optString("updated_at", "")));
                        result.put(summary);

                    } catch (Exception e) {
                        Log.w(TAG, "Skip corrupt memory file: " + file.getName());
                    }
                }

                if (result.length() == 0) {
                    String catInfo = (category != null && !category.isEmpty())
                            ? " (分类: " + category + ")" : "";
                    return "📋 暂无记忆" + catInfo;
                }

                StringBuilder sb = new StringBuilder("📋 记忆列表 (共 " + result.length() + " 条):\n");
                for (int i = 0; i < result.length(); i++) {
                    JSONObject item = result.getJSONObject(i);
                    sb.append("- ").append(item.optString("key", "?"))
                            .append(" [" + item.optString("category", "general") + "]")
                            .append(": ").append(item.optString("preview", ""))
                            .append("\n");
                }
                return sb.toString().trim();

            } catch (Exception e) {
                Log.e(TAG, "listMemories error", e);
                return "ERROR: 列出记忆失败 - " + e.getMessage();
            }
        }
    }

    /**
     * 按关键词搜索记忆
     *
     * @param query 搜索关键词
     * @return 匹配的记忆列表
     */
    public static String searchMemories(String query) {
        if (query == null || query.trim().isEmpty()) {
            return listMemories(null);
        }

        synchronized (FILE_LOCK) {
            try {
                File dir = getMemoryDir();
                File[] files = dir.listFiles((d, name) -> name.endsWith(".json"));

                if (files == null || files.length == 0) {
                    return "📋 暂无记忆";
                }

                List<String> matches = new ArrayList<>();
                String lowerQuery = query.toLowerCase(Locale.ROOT);

                for (File file : files) {
                    try {
                        String content = readFile(file);
                        if (content.isEmpty()) continue;
                        JSONObject memory = new JSONObject(content);

                        String key = memory.optString("key", "").toLowerCase(Locale.ROOT);
                        String text = memory.optString("content", "").toLowerCase(Locale.ROOT);
                        String cat = memory.optString("category", "").toLowerCase(Locale.ROOT);

                        if (key.contains(lowerQuery) || text.contains(lowerQuery) ||
                                cat.contains(lowerQuery)) {
                            matches.add("📌 " + memory.optString("key", "?") +
                                    " [" + memory.optString("category", "general") + "]" +
                                    ": " + truncate(memory.optString("content", ""), 100));
                        }
                    } catch (Exception ignored) {
                    }
                }

                if (matches.isEmpty()) {
                    return "未找到匹配 '" + query + "' 的记忆";
                }
                return "🔍 搜索 '" + query + "' (共 " + matches.size() + " 条):\n" +
                        String.join("\n", matches);

            } catch (Exception e) {
                Log.e(TAG, "searchMemories error", e);
                return "ERROR: 搜索记忆失败 - " + e.getMessage();
            }
        }
    }

    // ── 扩展记忆 (v2: 支持 priority/scope/expires/tags) ──────

    /**
     * 保存扩展记忆（支持优先级、作用域、过期时间、标签）
     *
     * @param key      记忆标识
     * @param content  记忆内容
     * @param category 分类
     * @param metaJson 元数据 JSON: {"priority":"high"|"medium"|"low",
     *                  "scope":"global"|"project", "expires":"project_end"|null,
     *                  "tags":["tag1","tag2"]}
     * @return 操作结果
     */
    public static String rememberExt(String key, String content, String category, String metaJson) {
        if (key == null || key.trim().isEmpty()) return "ERROR: key 不能为空";
        if (content == null || content.trim().isEmpty()) return "ERROR: content 不能为空";

        synchronized (FILE_LOCK) {
            try {
                File dir = getMemoryDir();
                String safeKey = key.replaceAll("[^a-zA-Z0-9_\\-.]", "_");
                File file = new File(dir, safeKey + ".json");

                JSONObject memory = new JSONObject();
                if (file.exists()) {
                    String existing = readFile(file);
                    if (!existing.isEmpty()) {
                        JSONObject old = new JSONObject(existing);
                        memory.put("created_at", old.optString("created_at",
                                String.valueOf(System.currentTimeMillis())));
                    }
                }

                memory.put("key", key);
                memory.put("content", content);
                memory.put("category", category != null ? category : "general");
                if (!memory.has("created_at")) {
                    memory.put("created_at", String.valueOf(System.currentTimeMillis()));
                }
                memory.put("updated_at", String.valueOf(System.currentTimeMillis()));

                // 解析扩展元数据
                if (metaJson != null && !metaJson.isEmpty()) {
                    try {
                        JSONObject meta = new JSONObject(metaJson);
                        if (meta.has("priority"))
                            memory.put("priority", meta.optString("priority", "medium"));
                        if (meta.has("scope"))
                            memory.put("scope", meta.optString("scope", "project"));
                        if (meta.has("expires"))
                            memory.put("expires", meta.optString("expires"));
                        if (meta.has("tags"))
                            memory.put("tags", meta.optJSONArray("tags"));
                    } catch (Exception ignored) {}
                }

                writeFile(file, memory.toString(2));
                Log.d(TAG, "Memory saved (ext): " + key);
                return "✅ 记忆已保存: " + key;
            } catch (Exception e) {
                Log.e(TAG, "rememberExt error: " + key, e);
                return "ERROR: 保存记忆失败 - " + e.getMessage();
            }
        }
    }

    /**
     * 获取高优先级记忆列表（用于注入 System Prompt）
     *
     * @return JSON 数组: [{"key":"...","content":"...",...}]
     */
    public static String getHighPriorityMemories() {
        synchronized (FILE_LOCK) {
            try {
                File dir = getMemoryDir();
                File[] files = dir.listFiles((d, name) -> name.endsWith(".json"));
                if (files == null || files.length == 0) return "[]";

                JSONArray result = new JSONArray();
                for (File file : files) {
                    try {
                        String content = readFile(file);
                        if (content.isEmpty()) continue;
                        JSONObject memory = new JSONObject(content);
                        String priority = memory.optString("priority", "medium");
                        if ("high".equals(priority)) {
                            JSONObject item = new JSONObject();
                            item.put("key", memory.optString("key", ""));
                            item.put("content", memory.optString("content", ""));
                            item.put("category", memory.optString("category", "general"));
                            result.put(item);
                        }
                    } catch (Exception ignored) {}
                }
                return result.toString();
            } catch (Exception e) {
                Log.e(TAG, "getHighPriorityMemories error", e);
                return "[]";
            }
        }
    }

    /**
     * 按标签搜索记忆
     *
     * @param tag 标签名
     * @return 匹配的记忆列表文本
     */
    public static String searchByTag(String tag) {
        if (tag == null || tag.trim().isEmpty()) return "ERROR: tag 不能为空";

        synchronized (FILE_LOCK) {
            try {
                File dir = getMemoryDir();
                File[] files = dir.listFiles((d, name) -> name.endsWith(".json"));
                if (files == null || files.length == 0) return "📋 暂无记忆";

                JSONArray matches = new JSONArray();
                for (File file : files) {
                    try {
                        String content = readFile(file);
                        if (content.isEmpty()) continue;
                        JSONObject memory = new JSONObject(content);
                        JSONArray tags = memory.optJSONArray("tags");
                        if (tags != null) {
                            for (int i = 0; i < tags.length(); i++) {
                                if (tag.equals(tags.optString(i))) {
                                    JSONObject item = new JSONObject();
                                    item.put("key", memory.optString("key", ""));
                                    item.put("preview", truncate(memory.optString("content", ""), 80));
                                    item.put("category", memory.optString("category", "general"));
                                    matches.put(item);
                                    break;
                                }
                            }
                        }
                    } catch (Exception ignored) {}
                }

                if (matches.length() == 0) return "📋 未找到标签为 '" + tag + "' 的记忆";
                return "🏷️ 标签 '" + tag + "' (共 " + matches.length() + " 条):\n" +
                        matches.toString(2);
            } catch (Exception e) {
                return "ERROR: " + e.getMessage();
            }
        }
    }

    /**
     * 列出所有记忆（返回 JSON 数组，与 VectorStore 格式兼容，供 UI 展示）
     *
     * @return JSON 数组: [{"id", "category", "summary", "text", "weight", ...}]
     */
    public static String listAll() {
        synchronized (FILE_LOCK) {
            try {
                File dir = getMemoryDir();
                File[] files = dir.listFiles((d, name) -> name.endsWith(".json"));

                if (files == null || files.length == 0) return "[]";

                JSONArray result = new JSONArray();
                for (File file : files) {
                    try {
                        String content = readFile(file);
                        if (content.isEmpty()) continue;
                        JSONObject memory = new JSONObject(content);

                        JSONObject item = new JSONObject();
                        item.put("id", memory.optString("key", file.getName().replace(".json", "")));
                        item.put("category", memory.optString("category", "general"));
                        item.put("summary", truncate(memory.optString("content", ""), 100));
                        String txt = memory.optString("content", "");
                        item.put("text", txt.length() > 500 ? txt.substring(0, 500) + "…" : txt);
                        item.put("weight", "high".equals(memory.optString("priority", "")) ? 2.0 : 1.0);
                        item.put("access_count", 0);
                        item.put("updated_at", memory.optString("updated_at", ""));
                        item.put("source", "file");  // 标识来源
                        result.put(item);
                    } catch (Exception e) {
                        Log.w(TAG, "Skip corrupt memory file: " + file.getName());
                    }
                }
                return result.toString();
            } catch (Exception e) {
                Log.e(TAG, "listAll error", e);
                return "[]";
            }
        }
    }

    // ── 辅助方法 ──────────────────────────────────────────────

    private static String readFile(File file) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line).append("\n");
            }
        }
        return sb.toString().trim();
    }

    private static void writeFile(File file, String content) throws Exception {
        File tempFile = new File(file.getParent(), file.getName() + ".tmp");
        try (FileWriter fw = new FileWriter(tempFile, false)) {
            fw.write(content);
            fw.flush();
        }
        if (!tempFile.renameTo(file)) {
            try (FileWriter fw = new FileWriter(file, false)) {
                fw.write(content);
                fw.flush();
            }
            tempFile.delete();
        }
    }

    static String truncate(String text, int maxLen) {
        if (text == null) return "";
        text = text.replace("\n", " ").replace("\r", "").trim();
        return text.length() > maxLen ? text.substring(0, maxLen) + "..." : text;
    }

    static String formatTimestamp(String ts) {
        try {
            long millis = Long.parseLong(ts);
            java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat(
                    "MM-dd HH:mm", java.util.Locale.CHINA);
            return sdf.format(new java.util.Date(millis));
        } catch (Exception e) {
            return ts;
        }
    }
}
