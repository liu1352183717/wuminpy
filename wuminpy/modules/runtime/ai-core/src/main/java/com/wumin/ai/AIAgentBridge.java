package com.wumin.ai;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.PowerManager;
import android.util.Log;

import com.wumin.core.AppContext;
import com.wumin.core.AppConfig;
import com.wumin.logger.LogEntry;
import com.wumin.logger.LogManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.BufferedReader;
import java.util.List;
import java.util.concurrent.LinkedBlockingQueue;

/**
 * 优化后的 AIAgentBridge
 * 重点解决：原子化操作、路径规范化、多进程通信稳定性
 * <p>
 * 新增：IMAGE / CODE / ERROR / TOOL_CONFIRM 等扩展事件的支持。
 */
public class AIAgentBridge {
    private static final String TAG = "AIAgentBridge";
    private static final String TASK_FILE = "ai_tasks.json";
    private static final String CANCEL_FILE = "ai_cancel_tasks.json";
    private static final String CONFIG_PREFS = "ai_config";
    public static final String ACTION_AI_TASK_AVAILABLE = "com.wumin.AI_TASK_AVAILABLE";
    private static final String TASK_SIGNAL = "task_available";
    private static final LinkedBlockingQueue<String> TASK_SIGNALS = new LinkedBlockingQueue<>();
    private static volatile Context sRuntimeContext;
    private static volatile boolean stopping;

    public static void stopWaitingForTasks() {
        stopping = true;
        notifyTaskAvailable();
    }
    private static final Object FILE_LOCK = new Object(); // 进程内同步锁

    // ── 广播 Action 常量 ──────────────────────────────────────

    public static final String ACTION_AI_RESULT    = "com.wumin.AI_RESULT";
    public static final String ACTION_AI_STATUS    = "com.wumin.AI_STATUS";
    public static final String ACTION_AI_RUN_SCRIPT = "com.wumin.AI_RUN_SCRIPT";
    public static final String ACTION_AI_CHUNK     = "com.wumin.AI_CHUNK";
    public static final String ACTION_AI_EXTRA     = "com.wumin.AI_EXTRA";
    public static final String ACTION_AI_PLAN      = "com.wumin.AI_PLAN";
    public static final String ACTION_AI_TODO      = "com.wumin.AI_TODO";
    public static final String ACTION_AI_CHOICE    = "com.wumin.AI_CHOICE";

    public static void setRuntimeContext(Context context) {
        if (context == null) return;
        stopping = false;
        sRuntimeContext = context;
        try {
            AppContext.init(context);
        } catch (Exception e) {
            Log.w(TAG, "Failed to init AppContext from runtime context", e);
        }
    }

    public static void clearRuntimeContext(Context context) {
        if (context != null && sRuntimeContext == context) {
            sRuntimeContext = null;
        }
    }

    public static void notifyTaskAvailable() {
        TASK_SIGNALS.offer(TASK_SIGNAL);
    }

    private static Context getContext() {
        Context ctx = sRuntimeContext;
        if (ctx != null) return ctx;
        try {
            return AppContext.get();
        } catch (IllegalStateException e) {
            Log.w(TAG, "Context not initialized");
            return null;
        }
    }

    // ── 路径管理 ──────────────────────────────────────────────────────────

    private static File getTaskFile(Context context) {
        // 1. 获取应用私有文件目录 (通常是 /data/user/0/包名/files/)
        File baseDir = context.getFilesDir();

        // 2. 创建 logs 子目录
        File logsDir = new File(baseDir, "logs");
        if (!logsDir.exists()) {
            boolean created = logsDir.mkdirs();
            if (!created) {
                Log.e(TAG, "无法创建 logs 目录: " + logsDir.getAbsolutePath());
            }
        }

        // 3. 返回 logs/ai_tasks.json 文件对象
        return new File(logsDir, TASK_FILE);
    }

    private static File getCancelFile(Context context) {
        File logsDir = new File(context.getFilesDir(), "logs");
        if (!logsDir.exists()) {
            boolean created = logsDir.mkdirs();
            if (!created) {
                Log.e(TAG, "无法创建 logs 目录: " + logsDir.getAbsolutePath());
            }
        }
        return new File(logsDir, CANCEL_FILE);
    }

    public static String getSkillsDir() {
        Context ctx = getContext();
        if (ctx == null) return "";
        File skillsDir = new File(ctx.getFilesDir(), "skills");
        if (!skillsDir.exists()) {
            skillsDir.mkdirs();
        }
        return skillsDir.getAbsolutePath();
    }

    public static String getScriptsDir() {
        Context ctx = getContext();
        if (ctx == null) return AppConfig.getDefaultScriptPath();
        return AppConfig.ensureScriptDir().getAbsolutePath();
    }

    // ── 配置读取 ──────────────────────────────────────────────────────────

    public static String getConfig() {
        Context ctx = getContext();
        if (ctx == null) return "{}";
        try {
            SharedPreferences sp = ctx.getSharedPreferences(CONFIG_PREFS, Context.MODE_PRIVATE);
            JSONObject obj = new JSONObject();
            obj.put("api_key", sp.getString("api_key", ""));
            obj.put("provider_index", sp.getInt("provider_index", 0));
            obj.put("api_type", sp.getString("api_type", "openai_compat"));
            obj.put("base_url", sp.getString("base_url", "https://api.openai.com/v1"));
            obj.put("model_name", sp.getString("model_name", "gpt-4o-mini"));
            obj.put("embedding_api_key", sp.getString("embedding_api_key", ""));
            obj.put("embedding_base_url", sp.getString("embedding_base_url", "https://api.openai.com/v1"));
            obj.put("embedding_model", sp.getString("embedding_model", "text-embedding-3-small"));
            obj.put("stream", sp.getBoolean("enable_stream", true));
            // 批量放入布尔配置
            String[] flags = {"enable_code_gen", "enable_ui_create", "enable_open_app",
                    "enable_execute_script", "enable_read_log"};
            for (String flag : flags) {
                obj.put(flag, sp.getBoolean(flag, true));
            }
            return obj.toString();
        } catch (Exception e) {
            Log.e(TAG, "getConfig error", e);
            return "{}";
        }
    }

    // ── 任务队列（核心优化：原子性操作） ───────────────────────────────────────

    public static String popNextTask() {
        synchronized (FILE_LOCK) {
            try {
                Context ctx = getContext();
                if (ctx == null) return "";

                File file = getTaskFile(ctx);
                if (!file.exists()) return "";

                String content = readFile(file);
                if (content.isEmpty() || content.equals("[]")) return "";

                JSONArray array = new JSONArray(content);
                if (array.length() == 0) return "";

                // 取出第一个任务
                JSONObject task = array.optJSONObject(0);
                if (task == null) return "";

                // 更新队列：移除已取的任务
                JSONArray newArray = new JSONArray();
                for (int i = 1; i < array.length(); i++) {
                    newArray.put(array.get(i));
                }

                // 原子化写回
                saveArrayToFile(file, newArray);

                return task.toString();
            } catch (Exception e) {
                Log.e(TAG, "popNextTask error: " + e.getMessage());
                return "";
            }
        }
    }

    public static String takeNextTask() {
        while (!stopping) {
            String task = popNextTask();
            if (task != null && !task.isEmpty()) {
                return task;
            }
            try {
                TASK_SIGNALS.take();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return "";
            }
        }
        return "";
    }

    public static void pushTask(String taskJson) {
        synchronized (FILE_LOCK) {
            try {
                Context ctx = getContext();
                if (ctx == null) return;

                File file = getTaskFile(ctx);
                JSONArray arr = new JSONArray();

                if (file.exists()) {
                    String content = readFile(file);
                    if (!content.isEmpty() && !content.equals("[]")) {
                        arr = new JSONArray(content);
                    }
                }

                arr.put(new JSONObject(taskJson));
                saveArrayToFile(file, arr);
                notifyTaskAvailable();

                Intent intent = new Intent(ACTION_AI_TASK_AVAILABLE);
                intent.setPackage(ctx.getPackageName());
                ctx.sendBroadcast(intent);

                Log.d(TAG, "Task pushed. Queue size: " + arr.length());
            } catch (Exception e) {
                Log.e(TAG, "pushTask error", e);
            }
        }
    }

    public static void cancelTask(String taskId) {
        if (taskId == null || taskId.isEmpty()) return;
        synchronized (FILE_LOCK) {
            try {
                Context ctx = getContext();
                if (ctx == null) return;
                File file = getCancelFile(ctx);
                JSONArray arr = new JSONArray();
                if (file.exists()) {
                    String content = readFile(file);
                    if (!content.isEmpty() && !content.equals("[]")) {
                        arr = new JSONArray(content);
                    }
                }
                for (int i = 0; i < arr.length(); i++) {
                    if (taskId.equals(arr.optString(i))) return;
                }
                arr.put(taskId);
                saveArrayToFile(file, arr);
                notifyTaskAvailable();
                Log.i(TAG, "Task cancelled: " + taskId);
            } catch (Exception e) {
                Log.e(TAG, "cancelTask error", e);
            }
        }
    }

    public static boolean isTaskCancelled(String taskId) {
        if (taskId == null || taskId.isEmpty()) return false;
        synchronized (FILE_LOCK) {
            try {
                Context ctx = getContext();
                if (ctx == null) return false;
                File file = getCancelFile(ctx);
                if (!file.exists()) return false;
                String content = readFile(file);
                if (content.isEmpty() || content.equals("[]")) return false;
                JSONArray arr = new JSONArray(content);
                for (int i = 0; i < arr.length(); i++) {
                    if (taskId.equals(arr.optString(i))) return true;
                }
            } catch (Exception e) {
                Log.e(TAG, "isTaskCancelled error", e);
            }
        }
        return false;
    }

    public static void clearTaskCancelled(String taskId) {
        if (taskId == null || taskId.isEmpty()) return;
        synchronized (FILE_LOCK) {
            try {
                Context ctx = getContext();
                if (ctx == null) return;
                File file = getCancelFile(ctx);
                if (!file.exists()) return;
                String content = readFile(file);
                if (content.isEmpty() || content.equals("[]")) return;
                JSONArray oldArr = new JSONArray(content);
                JSONArray newArr = new JSONArray();
                for (int i = 0; i < oldArr.length(); i++) {
                    String id = oldArr.optString(i);
                    if (!taskId.equals(id)) newArr.put(id);
                }
                saveArrayToFile(file, newArr);
            } catch (Exception e) {
                Log.e(TAG, "clearTaskCancelled error", e);
            }
        }
    }

    // ── 工具方法 ──────────────────────────────────────────────────────────

    /**
     * 通过包名打开指定应用
     *
     * @param packageName 目标应用的包名，如 "com.tencent.mm"
     * @return 执行结果描述字符串
     */
    public static String openApp(String packageName) {
        Log.e("openApp", packageName);
        Context ctx = getContext();
        if (ctx == null) {
            return "ERROR: Context is null";
        }
        if (packageName == null || packageName.isEmpty()) {
            return "ERROR: 包名不能为空";
        }

        try {
            Intent launchIntent = ctx.getPackageManager().getLaunchIntentForPackage(packageName);
            if (launchIntent == null) {
                return "ERROR: 未找到应用 " + packageName + "，可能未安装";
            }
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(launchIntent);
            return "OK: 已打开应用 " + packageName;
        } catch (Exception e) {
            Log.e(TAG, "openApp error for " + packageName, e);
            return "ERROR: 打开应用失败 - " + e.getMessage();
        }
    }

    // ── 发送方法 ──────────────────────────────────────────────────────────

    /** 发送最终结果 */
    public static void sendResult(String taskId, String result, String toolsUsed) {
        Context ctx = getContext();
        if (ctx == null) return;

        Intent intent = new Intent(ACTION_AI_RESULT);
        intent.setPackage(ctx.getPackageName());
        intent.putExtra("task_id", taskId);
        intent.putExtra("result", result);
        intent.putExtra("tools_used", toolsUsed == null ? "[]" : toolsUsed);
        ctx.sendBroadcast(intent);
    }

    /** 发送状态更新 */
    public static void sendStatus(String taskId, String status) {
        sendStatus(taskId, status, null);
    }

    /** 发送状态更新（带附加数据，如 tool_call_id、参数等） */
    public static void sendStatus(String taskId, String status, String extraJson) {
        Context ctx = getContext();
        if (ctx == null) return;

        Intent intent = new Intent(ACTION_AI_STATUS);
        intent.setPackage(ctx.getPackageName());
        intent.putExtra("task_id", taskId);
        intent.putExtra("status", status);
        if (extraJson != null && !extraJson.isEmpty()) {
            intent.putExtra("extra", extraJson);
        }
        ctx.sendBroadcast(intent);
    }

    /** 发送流式文本块 */
    public static void sendChunk(String taskId, String chunk) {
        Context ctx = getContext();
        if (ctx == null) return;
        Intent intent = new Intent(ACTION_AI_CHUNK);
        intent.setPackage(ctx.getPackageName());
        intent.putExtra("task_id", taskId);
        intent.putExtra("chunk", chunk);
        ctx.sendBroadcast(intent);
    }

    /** 请求运行脚本 */
    public static String runScript(String filePath) {
        Context ctx = getContext();
        if (ctx == null) return "ERROR: no context";
        Log.e("AI runScript", filePath);
        Intent intent = new Intent(ACTION_AI_RUN_SCRIPT);
        intent.setPackage(ctx.getPackageName());
        intent.putExtra("file_path", filePath);
        ctx.sendBroadcast(intent);
        return "OK";
    }

    // ── 扩展事件发送方法 ──────────────────────────────────────

    /**
     * 发送扩展事件 (IMAGE / CODE / ERROR / TOOL_CONFIRM)
     *
     * @param taskId   任务 ID
     * @param type     事件类型 (image / code / error / tool_confirm)
     * @param text     主要文本内容
     * @param extraJson 附加 JSON 数据
     */
    public static void sendExtra(String taskId, String type, String text, String extraJson) {
        Context ctx = getContext();
        if (ctx == null) return;

        Intent intent = new Intent(ACTION_AI_EXTRA);
        intent.setPackage(ctx.getPackageName());
        intent.putExtra("task_id", taskId);
        intent.putExtra("extra_type", type);
        intent.putExtra("text", text);
        intent.putExtra("extra", extraJson != null ? extraJson : "{}");
        ctx.sendBroadcast(intent);
    }

    /**
     * 发送图片（便捷方法）
     * @param taskId      任务 ID
     * @param description 图片描述
     * @param format      图片格式 (png/jpeg/webp)
     * @param base64Data  base64 编码的图片数据
     * @param url         图片 URL（可选，与 base64Data 二选一）
     */
    public static void sendImage(String taskId, String description,
                                  String format, String base64Data, String url) {
        try {
            JSONObject extra = new JSONObject();
            if (format != null) extra.put("format", format);
            if (base64Data != null) extra.put("data", base64Data);
            if (url != null) extra.put("url", url);
            sendExtra(taskId, "image", description, extra.toString());
        } catch (Exception e) {
            Log.e(TAG, "sendImage error", e);
        }
    }

    /**
     * 发送代码块（便捷方法）
     * @param taskId   任务 ID
     * @param code     代码内容
     * @param language 编程语言 (python/java/kotlin 等)
     * @param description 代码描述
     */
    public static void sendCode(String taskId, String code, String language, String description) {
        try {
            JSONObject extra = new JSONObject();
            extra.put("language", language != null ? language : "");
            extra.put("code", code);
            sendExtra(taskId, "code", description != null ? description : "", extra.toString());
        } catch (Exception e) {
            Log.e(TAG, "sendCode error", e);
        }
    }

    /**
     * 发送错误（便捷方法）
     * @param taskId    任务 ID
     * @param message   错误消息
     * @param traceback 堆栈跟踪（可选）
     */
    public static void sendError(String taskId, String message, String traceback) {
        try {
            JSONObject extra = new JSONObject();
            extra.put("trace", traceback != null ? traceback : "");
            sendExtra(taskId, "error", message, extra.toString());
        } catch (Exception e) {
            Log.e(TAG, "sendError error", e);
        }
    }

    // ── Plan / Todo / Choice 事件 ──────────────────────────────────────────

    /**
     * 发送 Plan 相关事件（审批、状态更新等）
     *
     * @param taskId    任务 ID
     * @param eventType 子类型: "plan_approval" | "plan_status" | "plan_step"
     * @param text      显示文本
     * @param extraJson 附加 JSON（计划数据、步骤信息等）
     */
    public static void sendPlan(String taskId, String eventType, String text, String extraJson) {
        Context ctx = getContext();
        if (ctx == null) return;

        Intent intent = new Intent(ACTION_AI_PLAN);
        intent.setPackage(ctx.getPackageName());
        intent.putExtra("task_id", taskId != null ? taskId : "");
        intent.putExtra("plan_type", eventType != null ? eventType : "");
        intent.putExtra("text", text != null ? text : "");
        intent.putExtra("extra", extraJson != null ? extraJson : "{}");
        ctx.sendBroadcast(intent);
    }

    /**
     * 发送 Todo 更新事件
     *
     * @param taskId    任务 ID
     * @param eventType 子类型: "todo_update"
     * @param text      显示文本
     * @param extraJson 附加 JSON（todos 数组）
     */
    public static void sendTodo(String taskId, String eventType, String text, String extraJson) {
        Context ctx = getContext();
        if (ctx == null) return;

        Intent intent = new Intent(ACTION_AI_TODO);
        intent.setPackage(ctx.getPackageName());
        intent.putExtra("task_id", taskId != null ? taskId : "");
        intent.putExtra("todo_type", eventType != null ? eventType : "");
        intent.putExtra("text", text != null ? text : "");
        intent.putExtra("extra", extraJson != null ? extraJson : "{}");
        ctx.sendBroadcast(intent);
    }

    /**
     * 发送 Choice 选择事件
     *
     * @param taskId    任务 ID
     * @param eventType 子类型: "choice"
     * @param text      显示文本
     * @param extraJson 附加 JSON（选项列表等）
     */
    public static void sendChoice(String taskId, String eventType, String text, String extraJson) {
        Context ctx = getContext();
        if (ctx == null) return;

        Intent intent = new Intent(ACTION_AI_CHOICE);
        intent.setPackage(ctx.getPackageName());
        intent.putExtra("task_id", taskId != null ? taskId : "");
        intent.putExtra("choice_type", eventType != null ? eventType : "");
        intent.putExtra("text", text != null ? text : "");
        intent.putExtra("extra", extraJson != null ? extraJson : "{}");
        ctx.sendBroadcast(intent);
    }

    // ── 日志与脚本 ─────────────────────────────────────────────────────────

    public static String getRecentLogs(int limit) {
        try {
            List<LogEntry> logs = LogManager.getInstance().getLogsSnapshot();
            if (logs == null || logs.isEmpty()) return "[]";

            JSONArray arr = new JSONArray();
            int start = Math.max(0, logs.size() - limit);
            for (int i = start; i < logs.size(); i++) {
                LogEntry entry = logs.get(i);
                JSONObject obj = new JSONObject();
                obj.put("text", entry.getText());
                obj.put("isError", entry.isError());
                arr.put(obj);
            }
            Log.e("getRecentLogs", arr.toString());
            return arr.toString();
        } catch (Exception e) {
            return "[]";
        }
    }

    public static String getToolsDir() {
        Context ctx = getContext();
        if (ctx == null) return "";
        File toolsDir = new File(ctx.getFilesDir(), "ai_tools");
        if (!toolsDir.exists()) {
            boolean created = toolsDir.mkdirs();
            if (!created) {
                Log.e(TAG, "无法创建 ai_tools 目录: " + toolsDir.getAbsolutePath());
            }
        }
        return toolsDir.getAbsolutePath();
    }

    // ── 文件工具 ──────────────────────────────────────────────────────────

    private static void saveArrayToFile(File file, JSONArray array) throws Exception {
        File tempFile = new File(file.getParent(), file.getName() + ".tmp");
        writeFile(tempFile, array.toString());
        if (!tempFile.renameTo(file)) {
            // 如果 rename 失败（某些文件系统跨分区），尝试强制覆盖
            writeFile(file, array.toString());
            tempFile.delete();
        }
    }

    private static String readFile(File file) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader br = new BufferedReader(new FileReader(file))) {
            String line;
            while ((line = br.readLine()) != null) {
                sb.append(line.trim());
            }
        }
        return sb.toString().trim();
    }

    private static void writeFile(File file, String content) throws Exception {
        try (FileWriter fw = new FileWriter(file, false)) {
            fw.write(content);
            fw.flush();
        }
    }

    // ── WakeLock 管理 ──────────────────────────────────────────────────────

    /** Acquire a partial CPU WakeLock to prevent sleep during Agent execution. */
    public static void acquireWakeLock() {
        try {
        Context ctx = getContext();
            if (ctx == null) return;
            // Always create a fresh WakeLock to avoid stale locks from crashed processes
            releaseWakeLock(); // Safety: release any leftover
            PowerManager pm = (PowerManager) ctx.getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                sCpuWakeLock = pm.newWakeLock(
                        PowerManager.PARTIAL_WAKE_LOCK,
                        "WuminAI:AgentProcessing");
                sCpuWakeLock.setReferenceCounted(false);
                sCpuWakeLock.acquire(10 * 60 * 1000); // 10 minute max
                Log.d(TAG, "WakeLock acquired for Agent processing");
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to acquire WakeLock", e);
        }
    }

    /** Release the WakeLock after Agent finishes. */
    public static void releaseWakeLock() {
        try {
            if (sCpuWakeLock != null) {
                if (sCpuWakeLock.isHeld()) sCpuWakeLock.release();
                sCpuWakeLock = null; // Allow GC
                Log.d(TAG, "WakeLock released");
            }
        } catch (Exception e) {
            Log.w(TAG, "Failed to release WakeLock", e);
        }
    }

    private static PowerManager.WakeLock sCpuWakeLock;

    // ── 向量数据库 ──────────────────────────────────────────────────────────

    /** Store an embedding vector with metadata. */
    public static void storeEmbedding(String id, String category, String text,
                                       String summary, String embeddingJson) {
        VectorStore.getInstance().store(id, category, text, summary, embeddingJson);
    }

    /** Search similar embeddings by cosine similarity. Returns JSON array. */
    public static String searchSimilar(String queryEmbeddingJson, String category, int topK) {
        return VectorStore.getInstance().search(queryEmbeddingJson, category, topK);
    }

    /** Delete an embedding. */
    public static void deleteEmbedding(String id) {
        VectorStore.getInstance().delete(id);
    }

    /** Count stored embeddings in a category. */
    public static int countEmbeddings(String category) {
        return VectorStore.getInstance().count(category);
    }

    /** List all memories from VectorStore (SQLite, for UI management). Returns JSON array. */
    public static String listAllMemories() {
        return VectorStore.getInstance().listAll();
    }

    /** List all memories from AIMemoryStore (file-based, for UI management). Returns JSON array. */
    public static String listAllFileMemories() {
        return AIMemoryStore.listAll();
    }

    /** Touch a memory (update access time). */
    public static void touchMemory(String id) {
        VectorStore.getInstance().touch(id);
    }

    /** Set memory weight. */
    public static void setMemoryWeight(String id, float weight) {
        VectorStore.getInstance().setWeight(id, weight);
    }
}
