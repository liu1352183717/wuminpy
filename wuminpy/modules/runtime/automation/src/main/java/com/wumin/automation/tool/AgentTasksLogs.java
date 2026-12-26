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

        List<LogEntry> all;
        switch (kind) {
            case "plugin":
                all = LogManager.getInstance().getPluginLogsSnapshot();
                break;
            case "script":
                all = LogManager.getInstance().getScriptLogsSnapshot();
                break;
            case "crash":
                all = LogManager.getInstance().getCrashLogsSnapshot();
                break;
            case "app":
            default:
                all = LogManager.getInstance().getLogsSnapshot();
        }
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
