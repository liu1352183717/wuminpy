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
 * IO/系统交互工具：下载、剪贴板、通知。
 *
 * 从 AgentTools 拆出。本族不触碰 JOBS / TERMS / EXEC 等运行状态，
 * 依赖的都是无状态辅助方法（经 import static 引入，调用处无需改写）。
 */
final class AgentTasksIo {

    private AgentTasksIo() {
    }

    static JSONObject download(Context context, JSONObject a) throws Exception {
        String url = requireString(a, "url");
        long maxBytes = Math.min(200L * 1024 * 1024,
                Math.max(1024, a.optLong("max_bytes", 50L * 1024 * 1024)));
        long timeout = Math.min(120_000, Math.max(1000, a.optLong("timeout_ms", 30000)));
        String dest = a.optString("path", "");
        if (dest.isEmpty()) {
            String name = "download.bin";
            try {
                String clean = url.split("\\?")[0];
                String last = clean.substring(clean.lastIndexOf('/') + 1);
                if (!last.isEmpty()) name = java.net.URLDecoder.decode(last, "UTF-8");
            } catch (Exception ignored) {
            }
            dest = new File("/sdcard/Download/DSH-Go/downloads", name).getAbsolutePath();
        }
        File f = checkedFile(dest, context);
        File parent = f.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IllegalStateException("无法创建目录: " + parent);
        }
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout((int) timeout);
        conn.setReadTimeout((int) timeout);
        conn.setRequestProperty("User-Agent", "wuminpy-agent");
        conn.setInstanceFollowRedirects(true);
        int code = conn.getResponseCode();
        if (code >= 400) {
            throw new IllegalStateException("HTTP " + code + ": " + url);
        }
        long total = 0;
        try (InputStream in = conn.getInputStream();
             FileOutputStream out = new FileOutputStream(f)) {
            byte[] buf = new byte[64 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > maxBytes) {
                    out.close();
                    f.delete();
                    throw new IllegalStateException("文件超过大小上限: " + maxBytes);
                }
                out.write(buf, 0, n);
            }
        }
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("path", f.getAbsolutePath());
        o.put("bytes", total);
        o.put("url", url);
        return o;
    }

    static JSONObject clipboard(Context context, JSONObject a) throws Exception {
        ClipboardManager cm =
                (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null) throw new IllegalStateException("剪贴板不可用");
        String action = a.optString("action", "get");
        if ("set".equals(action)) {
            cm.setPrimaryClip(ClipData.newPlainText("wumin", requireString(a, "text")));
            return ok("clipboard-set");
        }
        String text = "";
        ClipData clip = cm.getPrimaryClip();
        if (clip != null && clip.getItemCount() > 0) {
            CharSequence cs = clip.getItemAt(0).coerceToText(context);
            if (cs != null) text = cs.toString();
        }
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("text", text);
        o.put("length", text.length());
        return o;
    }

    static JSONObject notifyUser(Context context, JSONObject a) throws Exception {
        NotificationManager nm =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) throw new IllegalStateException("通知服务不可用");
        String channelId = "wumin_mcp";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    channelId, "MCP 提醒", NotificationManager.IMPORTANCE_DEFAULT);
            nm.createNotificationChannel(channel);
        }
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) flags |= PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pending = null;
        try {
            Intent launch = context.getPackageManager()
                    .getLaunchIntentForPackage(context.getPackageName());
            if (launch != null) {
                launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                pending = PendingIntent.getActivity(context, 0, launch, flags);
            }
        } catch (Exception ignored) {
        }
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(context, channelId)
                : new Notification.Builder(context);
        builder.setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(requireString(a, "title"))
                .setContentText(requireString(a, "text"))
                .setAutoCancel(true);
        if (pending != null) builder.setContentIntent(pending);
        int id = (int) (System.currentTimeMillis() % 100000) + 3000;
        nm.notify(id, builder.build());
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("id", id);
        return o;
    }
}
