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
 * 文件工具：列目录、读文件、写文件（均受 PathPolicy 约束）。
 *
 * 从 AgentTools 拆出。本族不触碰 JOBS / TERMS / EXEC 等运行状态，
 * 依赖的都是无状态辅助方法（经 import static 引入，调用处无需改写）。
 */
final class AgentTasksFiles {

    private AgentTasksFiles() {
    }

    static JSONObject filesList(Context context, String path, int limit) throws Exception {
        File dir = checkedFile(path, context);
        if (!dir.isDirectory()) throw new ParamException("不是目录: " + path);
        File[] children = dir.listFiles();
        JSONArray arr = new JSONArray();
        if (children != null) {
            java.util.Arrays.sort(children, (x, y) -> {
                if (x.isDirectory() != y.isDirectory()) return x.isDirectory() ? -1 : 1;
                return x.getName().compareToIgnoreCase(y.getName());
            });
            int max = Math.max(1, Math.min(5000, limit));
            int shown = 0;
            for (File f : children) {
                if (shown++ >= max) break;
                JSONObject o = new JSONObject();
                o.put("name", f.getName());
                o.put("dir", f.isDirectory());
                o.put("size", f.length());
                o.put("modified", f.lastModified());
                arr.put(o);
            }
        }
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("path", dir.getAbsolutePath());
        o.put("count", arr.length());
        o.put("total", children == null ? 0 : children.length);
        o.put("entries", arr);
        return o;
    }

    static JSONObject fileRead(Context context, String path, int maxBytes) throws Exception {
        File f = checkedFile(path, context);
        if (!f.isFile()) throw new ParamException("不是文件: " + path);
        byte[] data = new byte[(int) Math.min(Math.max(1, maxBytes), f.length())];
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            int read = 0;
            while (read < data.length) {
                int n = in.read(data, read, data.length - read);
                if (n <= 0) break;
                read += n;
            }
            if (read < data.length) {
                byte[] trimmed = new byte[read];
                System.arraycopy(data, 0, trimmed, 0, read);
                data = trimmed;
            }
        }
        boolean binary = false;
        for (int i = 0; i < Math.min(2048, data.length); i++) {
            if (data[i] == 0) {
                binary = true;
                break;
            }
        }
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("path", f.getAbsolutePath());
        o.put("bytes", data.length);
        o.put("truncated", f.length() > data.length);
        if (binary) {
            o.put("binary", true);
            o.put("base64", android.util.Base64.encodeToString(data, android.util.Base64.NO_WRAP));
        } else {
            o.put("content", new String(data, StandardCharsets.UTF_8));
        }
        return o;
    }

    static JSONObject fileWrite(Context context, String path, String content, boolean append)
            throws Exception {
        File f = checkedFile(path, context);
        File parent = f.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IllegalStateException("无法创建目录: " + parent);
        }
        try (FileOutputStream out = new FileOutputStream(f, append)) {
            out.write(content.getBytes(StandardCharsets.UTF_8));
        }
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("path", f.getAbsolutePath());
        o.put("bytes", f.length());
        return o;
    }
}
