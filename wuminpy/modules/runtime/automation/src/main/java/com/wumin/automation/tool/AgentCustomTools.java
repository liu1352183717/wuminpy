package com.wumin.automation.tool;

import com.wumin.host.core.util.NativeExec;
import com.wumin.host.core.util.ProcessCompat;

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

import static com.wumin.automation.tool.AgentShellRuntime.*;
import static com.wumin.automation.tool.AgentTools.*;

/**
 * 自定义工具：用户在设备上放置的 JSON 描述 + 脚本，动态注册为 MCP 工具。
 *
 * 从 AgentTools 拆出。与内置工具（AgentTool 实现）的区别是：
 * 内置工具编译期已知，自定义工具运行期从磁盘读取。
 */
final class AgentCustomTools {

    /** 自定义工具放在 App 内部目录：files/home/tools（注册表 wumin_tools.json）。 */
    private static final String TOOLS_SUBDIR = "home/tools";
    private static final String LEGACY_TOOLS_DIR = "/sdcard/PYLibs";
    /** 自定义工具缓存（按注册表修改时间）。 */
    private static JSONArray customCache;
    private static long customCacheTime;

    private AgentCustomTools() {
    }

    static File toolsDir(Context context) {
        return new File(context.getFilesDir(), TOOLS_SUBDIR);
    }

    /** 读取自定义工具注册表（按修改时间缓存）；内部目录优先，兼容旧的 /sdcard/PYLibs。 */
    static JSONArray customTools(Context context) {
        File dir = toolsDir(context);
        File f = dir == null ? null : new File(dir, "wumin_tools.json");
        if (f == null || !f.isFile()) {
            File legacy = new File(LEGACY_TOOLS_DIR, "wumin_tools.json");
            if (legacy.isFile()) f = legacy;
            else return new JSONArray();
        }
        if (dir != null && !dir.isDirectory()) dir.mkdirs();
        long modified = f.lastModified();
        if (customCache != null && modified == customCacheTime) return customCache;
        try {
            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
            try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
                byte[] chunk = new byte[8192];
                int n;
                while ((n = in.read(chunk)) > 0) buffer.write(chunk, 0, n);
            }
            JSONObject registry = new JSONObject(new String(buffer.toByteArray(), StandardCharsets.UTF_8));
            JSONArray tools = registry.optJSONArray("tools");
            customCache = tools == null ? new JSONArray() : tools;
            customCacheTime = modified;
            return customCache;
        } catch (Exception e) {
            AppLog.w("AgentTools", "读取自定义工具注册表失败: " + e.getMessage());
            return new JSONArray();
        }
    }

    static JSONObject findCustomTool(Context context, String name) {
        JSONArray tools = customTools(context);
        for (int i = 0; i < tools.length(); i++) {
            JSONObject item = tools.optJSONObject(i);
            if (item != null && name.equals(item.optString("name"))) return item;
        }
        return null;
    }

    /** 执行自定义 Python 工具：python3 runner.py <module> <function>，参数走 stdin。 */
    static JSONObject runCustomTool(Context context, JSONObject tool, JSONObject args)
            throws Exception {
        String module = tool.optString("module");
        String function = tool.optString("function", "run");
        if (module.isEmpty()) throw new ParamException("自定义工具缺少 module");
        File usr = new File(context.getFilesDir(), "usr");
        File python = new File(usr, "bin/python3");
        File runner = new File(usr, "lib/python3.14/wumin/agent/runner.py");
        if (!python.isFile()) throw new IllegalStateException("Python 运行时不可用");
        if (!runner.isFile()) throw new IllegalStateException("缺少 wumin/agent/runner.py（请更新 App）");

        ProcessBuilder pb = new ProcessBuilder(NativeExec.wrap(python.getAbsolutePath(),
                runner.getAbsolutePath(), module, function));
        Map<String, String> env = pb.environment();
        env.clear();
        env.putAll(baseEnv(context));
        File tools = toolsDir(context);
        env.put("PYTHONPATH", (tools == null ? LEGACY_TOOLS_DIR : tools.getAbsolutePath())
                + ":" + env.get("PYTHONPATH"));
        long timeout = Math.max(1000, Math.min(300_000, tool.optLong("timeout_ms", 60_000)));
        pb.redirectErrorStream(false);
        Process process = pb.start();
        try (java.io.OutputStream stdin = process.getOutputStream()) {
            stdin.write(args.toString().getBytes(StandardCharsets.UTF_8));
        }
        StringBuilder out = new StringBuilder();
        StringBuilder err = new StringBuilder();
        Thread outReader = new Thread(() -> drain(process.getInputStream(), out));
        Thread errReader = new Thread(() -> drain(process.getErrorStream(), err));
        outReader.start();
        errReader.start();
        boolean finished = ProcessCompat.waitFor(process, timeout);
        if (!finished) ProcessCompat.destroyForcibly(process);
        outReader.join(1000);
        errReader.join(1000);
        String text = out.toString().trim();
        if (!finished && text.isEmpty()) {
            JSONObject o = new JSONObject();
            o.put("ok", false);
            o.put("error", "自定义工具超时");
            return o;
        }
        // runner 输出的是 JSON 行，取最后一行解析
        String lastJson = "";
        for (String line : text.split("\n")) {
            if (line.trim().startsWith("{")) lastJson = line.trim();
        }
        JSONObject result;
        try {
            result = new JSONObject(lastJson.isEmpty() ? text : lastJson);
        } catch (Exception e) {
            result = new JSONObject();
            result.put("ok", false);
            result.put("error", "输出无法解析: " + text);
        }
        String stderrText = err.toString().trim();
        if (!stderrText.isEmpty()) {
            result.put("stderr", stderrText.length() > 4000
                    ? stderrText.substring(stderrText.length() - 4000) : stderrText);
        }
        if (!finished) {
            result.put("ok", false);
            result.put("timeout", true);
        }
        return result;
    }

    static JSONObject readJsonFile(File file) {
        try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
            byte[] data = new byte[(int) Math.min(file.length(), 100_000)];
            int read = in.read(data);
            return new JSONObject(new String(data, 0, read, StandardCharsets.UTF_8));
        } catch (Exception e) {
            return new JSONObject();
        }
    }
}
