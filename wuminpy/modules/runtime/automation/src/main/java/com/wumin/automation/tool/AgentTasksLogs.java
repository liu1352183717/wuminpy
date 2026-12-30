package com.wumin.automation.tool;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.List;
import java.util.Map;
import java.util.Locale;

import org.json.JSONArray;
import org.json.JSONObject;

import com.wumin.automation.AutoRuntime;
import com.wumin.automation.AccessibilityBridge;
import com.wumin.automation.AccessibilityBridges;
import com.wumin.automation.ScreenCapture;
import com.wumin.core.plugin.IPluginManager;
import com.wumin.core.plugin.PluginDescriptor;
import com.wumin.core.ServiceRegistry;
import com.wumin.logger.LogEntry;
import com.wumin.logger.LogManager;
import com.wumin.wuminpy.components.ComponentManager;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ClipboardManager;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Bundle;
import com.wumin.logger.AppLog;
import android.view.accessibility.AccessibilityNodeInfo;

/**
 * App 工具集（MCP）。
 *
 * 设计要点：
 * - 所有工具返回 JSON；长任务走 job_* 异步接口，避免请求线程被卡住；
 * - 同步工具有硬超时上限；参数校验失败返回 -32602，内部错误 -32603；
 * - 统一通过 {@link #call} 分发，旧 REST 端点也复用同一实现，避免两套逻辑。
 */

import static com.wumin.automation.tool.AgentTools.*;

/**
 * 日志工具：读取与清空 App 日志。
 *
 * 从 AgentTools 拆出。本族不触碰 JOBS / TERMS / EXEC 等运行状态，
 * 依赖的都是无状态辅助方法（经 import static 引入，调用处无需改写）。
 */
final class AgentTasksLogs {

    private AgentTasksLogs() {
    }

    static JSONObject logs(JSONObject a) throws Exception {
        String kind = a.optString("kind", "app");
        int n = Math.max(1, Math.min(5000, a.optInt("n", 100)));
        long since = a.optLong("since_ms", 0);
        String tagFilter = a.optString("tag", "").toLowerCase(Locale.ROOT);
        boolean errorOnly = a.optBoolean("error_only", false);

        List<LogEntry> all = sourceLogs(kind);
        List<LogEntry> filtered = new ArrayList<>();
        for (LogEntry e : all) {
            if (since > 0 && e.getTimestamp() < since) continue;
            if (errorOnly && !e.isError()) continue;
            if (!tagFilter.isEmpty() && (e.getTag() == null || !e.getTag().toLowerCase(Locale.ROOT).contains(tagFilter))) {
                continue;
            }
            filtered.add(e);
        }
        int from = Math.max(0, filtered.size() - n);
        JSONArray arr = new JSONArray();
        for (int i = from; i < filtered.size(); i++) {
            LogEntry e = filtered.get(i);
            JSONObject o = new JSONObject();
            o.put("time", e.getTimestamp());
            o.put("tag", e.getTag());
            o.put("text", e.getText());
            o.put("error", e.isError());
            String stack = e.getCrashStack();
            if (stack != null && !stack.isEmpty()) o.put("stack", stack);
            arr.put(o);
        }
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("kind", kind);
        o.put("count", arr.length());
        o.put("entries", arr);
        return o;
    }

    private static List<LogEntry> sourceLogs(String kind) {
        switch (kind) {
            case "plugin":
                return LogManager.getInstance().getPluginLogsSnapshot();
            case "script":
                return LogManager.getInstance().getScriptLogsSnapshot();
            case "crash":
                return LogManager.getInstance().getCrashLogsSnapshot();
            case "app":
            default:
                return LogManager.getInstance().getLogsSnapshot();
        }
    }

    /**
     * 长轮询等待匹配的 App 日志。默认从调用时刻开始等新日志；也可用 since_ms 回看。
     * 超时返回 ok:false, timeout:true；等待期间不阻塞主线程（MCP 请求线程执行）。
     */
    static JSONObject logsWait(JSONObject a) throws Exception {
        String kind = a.optString("kind", "app");
        String text = a.optString("text", "").trim().toLowerCase(Locale.ROOT);
        String tagFilter = a.optString("tag", "").trim().toLowerCase(Locale.ROOT);
        boolean errorOnly = a.optBoolean("error_only", false);
        long timeout = Math.max(0L, Math.min(60_000L, a.optLong("timeout_ms", 5000L)));
        long interval = Math.max(50L, Math.min(2000L, a.optLong("interval_ms", 150L)));
        int limit = Math.max(1, Math.min(200, a.optInt("limit", 20)));
        long started = System.currentTimeMillis();
        long since = a.has("since_ms") && !a.isNull("since_ms")
                ? a.optLong("since_ms", started) : started;
        String label = kind
                + (text.isEmpty() ? "" : " text=" + text)
                + (tagFilter.isEmpty() ? "" : " tag=" + tagFilter);
        McpTaskManager.Task task = McpTaskManager.start("logs_wait", label,
                timeout > 0 ? timeout + 1000L : 0L, null);
        try {
        while (true) {
            if (task.isCancelRequested()) {
                JSONObject out = new JSONObject();
                out.put("ok", false);
                out.put("cancelled", true);
                out.put("matched", false);
                out.put("error", "logs_wait 已取消");
                out.put("kind", kind);
                out.put("count", 0);
                out.put("elapsed_ms", System.currentTimeMillis() - started);
                out.put("task_id", task.id);
                task.stopped("logs_wait 已取消");
                return out;
            }
            List<LogEntry> all = sourceLogs(kind);
            JSONArray arr = new JSONArray();
            for (LogEntry e : all) {
                if (e.getTimestamp() < since) continue;
                if (errorOnly && !e.isError()) continue;
                if (!tagFilter.isEmpty()
                        && (e.getTag() == null
                        || !e.getTag().toLowerCase(Locale.ROOT).contains(tagFilter))) {
                    continue;
                }
                if (!text.isEmpty()
                        && (e.getText() == null
                        || !e.getText().toLowerCase(Locale.ROOT).contains(text))) {
                    continue;
                }
                JSONObject o = new JSONObject();
                o.put("time", e.getTimestamp());
                o.put("tag", e.getTag());
                o.put("text", e.getText());
                o.put("error", e.isError());
                String stack = e.getCrashStack();
                if (stack != null && !stack.isEmpty()) o.put("stack", stack);
                arr.put(o);
                if (arr.length() >= limit) break;
            }
            long elapsed = System.currentTimeMillis() - started;
            if (arr.length() > 0) {
                JSONObject out = new JSONObject();
                out.put("ok", true);
                out.put("matched", true);
                out.put("kind", kind);
                out.put("count", arr.length());
                out.put("entries", arr);
                out.put("since_ms", since);
                out.put("elapsed_ms", elapsed);
                if (task.isCancelRequested()) continue;
                task.complete("matched");
                out.put("task_id", task.id);
                return out;
            }
            if (elapsed >= timeout) {
                JSONObject out = new JSONObject();
                out.put("ok", false);
                out.put("matched", false);
                out.put("timeout", true);
                out.put("error", "logs_wait 超时");
                out.put("kind", kind);
                out.put("count", 0);
                out.put("since_ms", since);
                out.put("elapsed_ms", elapsed);
                if (task.isCancelling()) continue;
                task.timeout("logs_wait 超时");
                out.put("task_id", task.id);
                return out;
            }
            Thread.sleep(Math.min(interval, Math.max(1L, timeout - elapsed)));
        }
        } catch (Throwable t) {
            task.fail(String.valueOf(t));
            throw t;
        }
    }

    static JSONObject logsClear(String kind) throws Exception {
        LogManager manager = LogManager.getInstance();
        switch (kind) {
            case "script":
                manager.clearScript();
                break;
            case "plugin":
                manager.clearPlugin();
                break;
            case "system":
                manager.clearSystem();
                break;
            case "all":
            default:
                manager.clearAll();
        }
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("kind", kind);
        return o;
    }
}
