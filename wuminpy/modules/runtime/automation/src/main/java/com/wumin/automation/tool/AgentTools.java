package com.wumin.automation.tool;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.concurrent.TimeUnit;
import java.util.List;
import java.util.Locale;

import org.json.JSONArray;
import org.json.JSONObject;

import com.wumin.automation.AutoRuntime;
import com.wumin.core.AppServices;
import com.wumin.logger.AppLog;
import com.wumin.python.api.PythonExec;
import com.wumin.wuminpy.components.ComponentManager;

import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;

import static com.wumin.automation.tool.AgentShellRuntime.*;
import static com.wumin.automation.tool.AgentUiTree.*;

/**
 * App 工具集（MCP）。
 *
 * 设计要点：
 * - 所有工具返回 JSON；长任务走 job_* 异步接口，避免请求线程被卡住；
 * - 同步工具有硬超时上限；参数校验失败返回 -32602，内部错误 -32603；
 * - 统一通过 {@link #call} 分发，旧 REST 端点也复用同一实现，避免两套逻辑。
 */
public final class AgentTools {

    static final String SHOT_DIR = "/sdcard/Download/DSH-Go/shots";
    static final int MAX_SYNC_SHELL_MS = 30_000;
    static final int MAX_FIND_WAIT_MS = 60_000;
    static final long MAX_OUTPUT_CHARS = 200_000;

    private AgentTools() {
    }

    /** 参数错误：映射为 JSON-RPC -32602。 */
    public static final class ParamException extends Exception {
        public ParamException(String message) {
            super(message);
        }
    }

    /** 工具不存在：映射为 -32601。 */
    public static final class ToolNotFoundException extends Exception {
        public ToolNotFoundException(String message) {
            super(message);
        }
    }

    // ================= JSON Schema 构造 =================

    static final class P {
        private final JSONObject properties = new JSONObject();

        P add(String name, String type, String description) throws Exception {
            JSONObject inner = new JSONObject();
            inner.put("type", type);
            inner.put("description", description);
            properties.put(name, inner);
            return this;
        }

        JSONObject json() {
            return properties;
        }
    }

    static JSONObject schema(String[] required, JSONObject properties) throws Exception {
        JSONObject s = new JSONObject();
        s.put("type", "object");
        s.put("properties", properties);
        JSONArray req = new JSONArray();
        for (String r : required) req.put(r);
        s.put("required", req);
        return s;
    }

    static JSONObject tool(String name, String description, String[] required,
                            JSONObject properties) throws Exception {
        JSONObject o = new JSONObject();
        o.put("name", name);
        o.put("description", description);
        o.put("inputSchema", schema(required, properties));
        return o;
    }

    // ================= 工具清单 =================

    // ================= MCP 分发 =================

    // ================= 调用实现 =================

    static String requireString(JSONObject a, String key) throws ParamException {
        String v = a.optString(key, "");
        if (v.isEmpty()) throw new ParamException("缺少参数: " + key);
        return v;
    }

    static JSONObject waitArgs(String text, long timeout) throws Exception {
        JSONObject a = new JSONObject();
        a.put("text", text);
        a.put("timeout_ms", timeout);
        return a;
    }

    // ---------- 状态 ----------

    static JSONObject appStatus(Context context) throws Exception {
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("package", context.getPackageName());
        o.put("versionName", versionName(context));
        o.put("foreground", safeForeground());
        o.put("accessibility", AutoRuntime.isServiceConnected());
        o.put("sdk", Build.VERSION.SDK_INT);
        o.put("release", Build.VERSION.RELEASE);
        o.put("model", Build.MODEL);
        android.util.DisplayMetrics dm = context.getResources().getDisplayMetrics();
        o.put("width", dm.widthPixels);
        o.put("height", dm.heightPixels);
        return o;
    }

    static JSONObject debugInfo(Context context) throws Exception {
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("versionName", versionName(context));
        o.put("pid", android.os.Process.myPid());
        o.put("uptimeMs", android.os.SystemClock.elapsedRealtime());
        Runtime rt = Runtime.getRuntime();
        o.put("heapUsedKb", (rt.totalMemory() - rt.freeMemory()) / 1024);
        o.put("heapMaxKb", rt.maxMemory() / 1024);
        o.put("filesDir", context.getFilesDir().getAbsolutePath());
        o.put("nativeLibDir", context.getApplicationInfo().nativeLibraryDir);
        o.put("pythonHome", new File(context.getFilesDir(), "usr").getAbsolutePath());
        o.put("shotDir", SHOT_DIR);
        o.put("jobs", JOBS.size());
        int installed = 0;
        for (ComponentManager.Component c : ComponentManager.load(context)) {
            if (ComponentManager.isInstalled(context, c)) installed++;
        }
        o.put("componentsInstalled", installed);
        return o;
    }

    private static String versionName(Context context) {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "";
        }
    }

    static JSONObject launch(Context context, String pkg) throws Exception {
        android.content.Intent intent = context.getPackageManager().getLaunchIntentForPackage(pkg);
        if (intent == null) throw new ParamException("没有启动入口: " + pkg);
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
        // Keep the original settle window: a matching foreground package may be
        // the old page (in-app launch) or a not-yet-drawn cold-start window.
        Thread.sleep(400);
        return ok("launched").put("package", pkg).put("foreground", safeForeground());
    }

    // ---------- 界面读取 ----------

    /** foreground→前台包名；all/空→不过滤；其它→原样。 */

    /** 匹配结果：node 是命中的文字节点，click 是用于点击的节点（优先可点击祖先）。 */

    // ---------- 操作 ----------

    static JSONObject key(String key) throws Exception {
        if ("notifications".equals(key)) {
            return globalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS,
                    "notifications");
        }
        if ("quick_settings".equals(key)) {
            return globalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS,
                    "quick_settings");
        }
        if ("home".equals(key)) {
            return globalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME, "home");
        }
        if ("recents".equals(key)) {
            return globalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS, "recents");
        }
        AutoRuntime.performBack();
        return ok("back");
    }

    // ---------- 截图与视觉 ----------

    /** MCP 服务状态与局域网开关。 */
    static JSONObject mcpServer(Context context, JSONObject a) throws Exception {
        String action = a.optString("action", "status");
        boolean reboot = false;
        if ("lan_on".equals(action) || "lan_off".equals(action)) {
            final boolean enable = "lan_on".equals(action);
            AgentServer.setLanPref(context, enable);
            final Context ctx = context.getApplicationContext();
            // 先返回响应，再异步重启（否则连接会被断开）
            new Thread(() -> {
                try {
                    Thread.sleep(400);
                } catch (InterruptedException ignored) {
                }
                AgentServer.restart(ctx);
            }, "mcp-lan-reboot").start();
            reboot = true;
        }
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("running", AgentServer.isRunning());
        o.put("lan", AgentServer.isLanEnabled(context));
        o.put("port", 8099);
        JSONArray urls = new JSONArray();
        urls.put("http://127.0.0.1:8099/mcp");
        if (AgentServer.isLanEnabled(context)) {
            java.util.LinkedHashSet<String> uniq = new java.util.LinkedHashSet<>(localIps());
            for (String ip : uniq) {
                urls.put("http://" + ip + ":8099/mcp");
            }
        }
        o.put("urls", urls);
        o.put("token_file", AgentServer.tokenFilePath(context));
        o.put("agent_debug", AgentServer.isAgentDebugEnabled(context));
        o.put("watchdog", AgentServer.watchdogStatus(context));
        if (reboot) o.put("rebooting", true);
        o.put("hint", "带 ?token= 或请求头 X-Agent-Token；支持 Accept: text/event-stream");
        return o;
    }

    private static java.util.List<String> localIps() {
        java.util.List<String> out = new java.util.ArrayList<>();
        try {
            for (java.util.Enumeration<java.net.NetworkInterface> en =
                 java.net.NetworkInterface.getNetworkInterfaces(); en.hasMoreElements(); ) {
                java.net.NetworkInterface nif = en.nextElement();
                if (!nif.isUp() || nif.isLoopback()) continue;
                for (java.util.Enumeration<java.net.InetAddress> ia = nif.getInetAddresses();
                     ia.hasMoreElements(); ) {
                    java.net.InetAddress addr = ia.nextElement();
                    if (addr instanceof java.net.Inet4Address) {
                        String ip = addr.getHostAddress();
                        if (ip != null && !ip.startsWith("127.")) out.add(ip);
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    // ---------- 常驻 CV 进程 ----------

    // ---------- 常驻 OCR 进程 ----------

    static JSONObject runPythonAndParse(Context context, String py, long timeoutMs)
            throws Exception {
        JSONObject res = pythonEval(context, py, timeoutMs);
        String out = res.optString("output", "");
        int start = out.indexOf('{');
        int end = out.lastIndexOf('}');
        if (start >= 0 && end > start) {
            try {
                JSONObject parsed = new JSONObject(out.substring(start, end + 1));
                parsed.put("ok", true);
                return parsed;
            } catch (Exception ignored) {
            }
        }
        res.put("ok", false);
        res.put("error", "执行失败，输出见 output");
        return res;
    }

    // ---------- 执行 ----------

    static JSONObject pythonRun(String path, boolean debug) throws Exception {
        if (!new File(path).isFile()) throw new ParamException("文件不存在: " + path);
        String scriptId = onMainThread(() ->
                AppServices.require(PythonExec.class).runScript(path, debug, PythonExec.TYPE_MCP));
        JSONObject o = new JSONObject();
        o.put("ok", scriptId != null);
        o.put("scriptId", scriptId);
        if (scriptId == null) o.put("error", "进程池已满（BUSY）或被拒绝");
        return o;
    }

    /** 脚本进程池管理。 */
    static JSONObject scriptPool(Context context, JSONObject a) throws Exception {
        String action = a.optString("action", "status");
        JSONObject o = new JSONObject();
        if ("reset".equals(action)) {
            com.wumin.python.ScriptProcessPool.forceReset(context);
            o.put("ok", true);
            o.put("reset", true);
            return o;
        }
        android.os.Bundle b = com.wumin.python.ScriptProcessPool.status();
        if ("diagnostics".equals(action)) {
            o.put("ok", true);
            o.put("diagnostics", com.wumin.python.runtime.PythonRuntimeManager
                    .getInstance().diagnosticsJson());
            return o;
        }
        o.put("ok", true);
        o.put("slots", b.getInt("slots"));
        o.put("general_slots", b.getInt("general_slots"));
        o.put("session_slots", b.getInt("session_slots"));
        o.put("busy", b.getInt("busy"));
        o.put("free", b.getInt("free"));
        o.put("running", b.getInt("running"));
        o.put("queued", b.getInt("queued"));
        String slotsDetail = b.getString("slots_detail");
        if (slotsDetail != null) o.put("slots_detail", new JSONArray(slotsDetail));
        String tasks = b.getString("tasks");
        if (tasks != null) o.put("tasks", new JSONArray(tasks));
        return o;
    }

    /** 内嵌 Python 常驻会话管理。 */
    static JSONObject pythonSession(Context context, JSONObject a) throws Exception {
        String action = a.optString("action", "status");
        JSONObject o = new JSONObject();
        if ("stop".equals(action)) {
            InlinePythonSession.stop(context);
            o.put("ok", true);
            o.put("stopped", true);
            return o;
        }
        if ("start".equals(action)) {
            InlinePythonSession.ensureStarted(context);
        }
        o.put("ok", true);
        o.put("status", InlinePythonSession.status());
        return o;
    }

    /** 直接调用 Java 类（内嵌解释器 + javabridge）。 */
    static JSONObject javaCall(Context context, JSONObject a) throws Exception {
        String cls = requireString(a, "class");
        String method = a.optString("method", "");
        String field = a.optString("field", "");
        String argsJson = a.optString("args", "[]").trim();
        if (argsJson.isEmpty()) argsJson = "[]";
        boolean isNew = a.optBoolean("new", false);
        if (method.isEmpty() && field.isEmpty() && !isNew) {
            throw new ParamException("需要 method / field / new 之一");
        }
        String py = "import json\n"
                + "from wumin.bridge import JavaClass\n"
                + "_c = JavaClass(" + js(cls) + ")\n"
                + "_args = json.loads(" + js(argsJson) + ")\n"
                + "def _dump(v):\n"
                + "    if isinstance(v, (str, int, float, bool)) or v is None:\n"
                + "        return v\n"
                + "    ref = getattr(v, 'ref', None)\n"
                // 引用可能是字符串句柄，也可能是 C 侧的原生持有者（不可 JSON 序列化），
                // 仅返回句柄诊断文本，该文本不能用于后续调用。
                + "    if ref is not None and not isinstance(ref, str):\n"
                + "        ref = repr(ref)\n"
                + "    return {'ref': ref, 'repr': repr(v)[:300]}\n"
                + "try:\n";
        if (!field.isEmpty()) {
            py += "    _v = getattr(_c, " + js(field) + ")\n";
        } else if (isNew) {
            py += "    _v = _c(*_args)\n";
        } else {
            py += "    _v = getattr(_c, " + js(method) + ")(*_args)\n";
        }
        py += "    print(json.dumps({'ok': True, 'result': _dump(_v)}, ensure_ascii=False))\n"
                + "except Exception as _e:\n"
                + "    import traceback\n"
                + "    print(json.dumps({'ok': False, 'error': '%s: %s' % (type(_e).__name__, _e),"
                + " 'trace': traceback.format_exc()[-800:]}, ensure_ascii=False))\n";

        JSONObject r = pythonEvalInApp(context, py, 30_000);
        String out = r.optString("output", "").trim();
        String lastLine = "";
        for (String line : out.split("\n")) {
            if (!line.trim().isEmpty()) lastLine = line.trim();
        }
        if (lastLine.startsWith("{")) {
            try {
                JSONObject parsed = new JSONObject(lastLine);
                parsed.put("class", cls);
                return parsed;
            } catch (Exception ignored) {
            }
        }
        JSONObject res = new JSONObject();
        res.put("ok", false);
        res.put("error", "结果解析失败");
        res.put("output", out.length() > 800 ? out.substring(out.length() - 800) : out);
        return res;
    }

    /**
     * 主进程里被降级成默认值的 Python 回调异常：附到结果上，让调用方知道
     * “这次返回里可能有假值”，而不是静默吞掉。
     *
     * automation 只依赖 :python（python-bridge 是 implementation，不导出），
     * 所以这里用反射取，避免为了一个状态查询去改模块依赖图。
     */
    @SuppressWarnings("unchecked")
    private static void attachDegradedCallbacks(JSONObject sr) {
        try {
            Class<?> cls = Class.forName("com.wumin.python.PythonSubclassFactory");
            Object v = cls.getMethod("drainCallbackErrors").invoke(null);
            if (!(v instanceof java.util.List)) {
                return;
            }
            java.util.List<String> degraded = (java.util.List<String>) v;
            if (degraded.isEmpty()) {
                return;
            }
            org.json.JSONArray arr = new org.json.JSONArray();
            for (String line : degraded) {
                arr.put(line);
            }
            sr.put("callback_errors", arr);
            sr.put("callback_degraded", degraded.size());
        } catch (Throwable ignored) {
            // 桥接层不在（例如独立运行时包），就没有降级可报
        }
    }

    /** 在主线程执行（脚本服务需要 Looper）。 */
    private static <T> T onMainThread(java.util.concurrent.Callable<T> task) throws Exception {
        final java.util.concurrent.atomic.AtomicReference<T> value =
                new java.util.concurrent.atomic.AtomicReference<>();
        final java.util.concurrent.atomic.AtomicReference<Throwable> error =
                new java.util.concurrent.atomic.AtomicReference<>();
        final java.util.concurrent.CountDownLatch latch =
                new java.util.concurrent.CountDownLatch(1);
        new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try {
                value.set(task.call());
            } catch (Throwable t) {
                error.set(t);
            } finally {
                latch.countDown();
            }
        });
        if (!latch.await(15, java.util.concurrent.TimeUnit.SECONDS)) {
            throw new IllegalStateException("主线程等待超时");
        }
        if (error.get() != null) {
            throw new IllegalStateException(String.valueOf(error.get().getMessage()));
        }
        return value.get();
    }

    /** 在内嵌解释器里执行代码（可用 javabridge 调 Java；通过结果文件回传）。 */
    static JSONObject pythonEvalInApp(Context context, String code, long timeoutMs)
            throws Exception {
        return CallbackErrorScope.executeWithStartupFallback(
                () -> {
                    InlinePythonSession.ensureStarted(context);
                    return null;
                },
                () -> {
                    JSONObject result;
                    try {
                        result = InlinePythonSession.exec(code, timeoutMs);
                    } catch (java.net.SocketTimeoutException timeout) {
                        result = new JSONObject();
                        result.put("ok", false);
                        result.put("timeout", true);
                        result.put("sessionReset", true);
                        result.put("output", "常驻 Python 会话执行超时（" + timeoutMs
                                + "ms），会话已作废重置");
                    }
                    result.put("session", true);
                    return result;
                },
                () -> pythonEvalInAppFallback(context, code, timeoutMs),
                result -> {
                    result.put("engine", "app");
                    attachDegradedCallbacks(result);
                },
                startupError -> AppLog.w("AgentTools",
                        "常驻会话启动失败，回退一次性脚本: " + startupError.getMessage()));
    }

    private static JSONObject pythonEvalInAppFallback(Context context, String code, long timeoutMs)
            throws Exception {
        File dir = new File(context.getCacheDir(), "eval_app");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IllegalStateException("无法创建临时目录");
        long stamp = System.currentTimeMillis();
        File result = new File(dir, "result_" + stamp + ".json");
        File script = new File(dir, "eval_" + stamp + ".py");
        String wrapper = "import json, io, traceback, contextlib\n"
                + "_code = " + js(code) + "\n"
                + "_path = " + js(result.getAbsolutePath()) + "\n"
                + "_ok, _out = True, ''\n"
                + "try:\n"
                + "    _buf = io.StringIO()\n"
                + "    with contextlib.redirect_stdout(_buf):\n"
                + "        exec(compile(_code, '<eval>', 'exec'), {'__name__': '__main__'})\n"
                + "    _out = _buf.getvalue()\n"
                + "except Exception:\n"
                + "    _ok = False\n"
                + "    _out = traceback.format_exc()\n"
                + "open(_path, 'w').write(json.dumps({'ok': _ok, 'output': _out}, ensure_ascii=False))\n";
        try (java.io.Writer w = new java.io.OutputStreamWriter(
                new java.io.FileOutputStream(script), StandardCharsets.UTF_8)) {
            w.write(wrapper);
        }
        String id;
        try {
            id = onMainThread(() -> AppServices.require(PythonExec.class)
                    .runScript(script.getAbsolutePath(), false, PythonExec.TYPE_MCP));
        } catch (Exception e) {
            script.delete();
            throw new IllegalStateException("内嵌解释器不可用: " + e.getMessage());
        }
        if (id == null) {
            script.delete();
            throw new IllegalStateException("进程池已满，无法执行内嵌代码");
        }
        long deadline = System.currentTimeMillis() + Math.max(1000, timeoutMs);
        JSONObject out = null;
        while (System.currentTimeMillis() < deadline) {
            if (result.isFile() && result.length() > 0) {
                try (java.io.InputStream in = new java.io.FileInputStream(result)) {
                    byte[] buf = new byte[(int) result.length()];
                    int n = in.read(buf);
                    out = new JSONObject(new String(buf, 0, n, StandardCharsets.UTF_8));
                }
                break;
            }
            Thread.sleep(10);
        }
        if (out == null) {
            try {
                final String stopId = id;
                onMainThread(() -> {
                    AppServices.require(PythonExec.class).stopScript(stopId);
                    return null;
                });
            } catch (Exception ignored) {
            }
            out = new JSONObject();
            out.put("ok", false);
            out.put("timeout", true);
            out.put("output", "内嵌执行超时（" + timeoutMs + "ms）");
        }
        script.delete();
        result.delete();
        return out;
    }

    static JSONObject pythonEval(Context context, String code, long timeoutMs) throws Exception {
        File dir = new File(context.getCacheDir(), "eval");
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IllegalStateException("无法创建临时目录");
        File script = new File(dir, "eval_" + System.currentTimeMillis() + ".py");
        try (FileOutputStream out = new FileOutputStream(script)) {
            out.write(code.getBytes(StandardCharsets.UTF_8));
        }
        try {
            JSONObject r = runProcess(context, new String[]{
                    new File(new File(context.getFilesDir(), "usr"), "bin/python3").getAbsolutePath(),
                    script.getAbsolutePath()}, Math.min(MAX_SYNC_SHELL_MS * 2, timeoutMs));
            r.put("ok", r.optInt("rc", -1) == 0);
            return r;
        } finally {
            //noinspection ResultOfMethodCallIgnored
            script.delete();
        }
    }

    /** 单引号包裹，防止路径中的空格/特殊字符破坏命令。 */
    static String shellQuote(String s) {
        return "'" + s.replace("'", "'\\''") + "'";
    }

    /** 去掉 .bashrc 的欢迎横幅，避免污染命令输出。 */
    static String cleanBanner(String output) {
        if (output == null || output.isEmpty()) return "";
        StringBuilder sb = new StringBuilder();
        for (String line : output.split("\n", -1)) {
            String t = line.trim();
            if (t.startsWith("Welcome to wuminpy!") || t.startsWith("Report issues at")
                    || t.startsWith("Type 'help' for available commands")
                    || t.startsWith("shell-init: error retrieving current directory")
                    || t.startsWith("chdir: error retrieving current directory")
                    || t.startsWith("job-working-directory: error retrieving current directory")
                    || t.equals("-login: cannot set terminal process group")
                    || t.equals("bash: cannot set terminal process group")
                    || t.startsWith("bash: no job control")) {
                continue;
            }
            sb.append(line).append('\n');
        }
        return sb.toString().replaceFirst("^\\n+", "");
    }

    /** 构造与 .bashrc 等价的执行环境；不依赖 .bashrc，避免 App 更新后路径过期。 */

    // ---------- 异步任务 ----------

    /** 杀进程组：SIGTERM → 等待 → SIGKILL，避免子进程残留。 */

    // ---------- 持久终端会话 ----------

    // ---------- 日志 / 插件 ----------

    // ---------- 组件 ----------

    // ---------- 文件 / 网络 ----------

    static File checkedFile(String path, Context context) throws ParamException {
        File f = new File(path);
        try {
            String canonical = f.getCanonicalPath();
            String appFiles = context.getFilesDir().getCanonicalPath();
            if (!PathPolicy.isAllowed(canonical, appFiles)) {
                throw new ParamException("只允许访问 /sdcard 或 App 私有目录");
            }
            return new File(canonical);
        } catch (java.io.IOException e) {
            throw new ParamException("非法路径: " + path);
        }
    }

    static JSONObject httpFetch(JSONObject a) throws Exception {
        String url = requireString(a, "url");
        String method = a.optString("method", "GET").toUpperCase(Locale.ROOT);
        long timeout = Math.min(60_000, Math.max(1000, a.optLong("timeout_ms", 15000)));
        int maxBytes = Math.min(2_000_000, Math.max(1024, a.optInt("max_bytes", 200000)));
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout((int) timeout);
        conn.setReadTimeout((int) timeout);
        conn.setRequestMethod(method);
        conn.setRequestProperty("User-Agent", "wuminpy-agent");
        JSONObject headers = a.optJSONObject("headers");
        if (headers != null) {
            java.util.Iterator<String> keys = headers.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                conn.setRequestProperty(k, headers.optString(k, ""));
            }
        }
        String body = a.optString("body", "");
        if (!body.isEmpty() && ("POST".equals(method) || "PUT".equals(method))) {
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            try (java.io.OutputStream out = conn.getOutputStream()) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
        }
        int code = conn.getResponseCode();
        ByteArrayInputStream buffer;
        try (InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream()) {
            byte[] data = new byte[maxBytes];
            int read = 0;
            if (in != null) {
                int n;
                while (read < maxBytes && (n = in.read(data, read, maxBytes - read)) > 0) read += n;
            }
            buffer = new ByteArrayInputStream(data, 0, read);
        } finally {
            conn.disconnect();
        }
        byte[] bytes = new byte[buffer.available()];
        //noinspection ResultOfMethodCallIgnored
        buffer.read(bytes);
        JSONObject o = new JSONObject();
        o.put("ok", code >= 200 && code < 300);
        o.put("status", code);
        o.put("body", new String(bytes, StandardCharsets.UTF_8));
        return o;
    }

    // ---------- 辅助 ----------

    static String safeForeground() {
        try {
            String pkg = AutoRuntime.getForegroundPackage();
            return pkg == null ? "" : pkg;
        } catch (Exception e) {
            return "";
        }
    }

    static JSONObject eventsRecent(JSONObject a) throws Exception {
        JSONArray events = com.wumin.automation.EventCenter.recent(
                a.optString("type", ""), Math.min(200, Math.max(1, a.optInt("limit", 30))));
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("count", events.length());
        o.put("events", events);
        return o;
    }

    static JSONObject eventsWait(JSONObject a) throws Exception {
        int timeout = Math.min(30_000, Math.max(0, a.optInt("timeout_ms", 5000)));
        JSONObject event = com.wumin.automation.EventCenter.waitFor(
                a.optString("type", ""), timeout, a.optLong("since_seq", 0));
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("event", event);
        o.put("timeout", event == null);
        return o;
    }

    static JSONObject eventsEmit(JSONObject a) throws Exception {
        JSONObject data = a.optJSONObject("data");
        com.wumin.automation.EventCenter.emit(requireString(a, "type"), data == null ? new JSONObject() : data);
        return ok("event-emitted");
    }

    static String js(String s) {
        StringBuilder b = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '\\': b.append("\\\\"); break;
                case '"': b.append("\\\""); break;
                case '\n': b.append("\\n"); break;
                case '\r': b.append("\\r"); break;
                case '\t': b.append("\\t"); break;
                default: b.append(c);
            }
        }
        return b.append('"').toString();
    }

    static JSONObject ok(String action) throws Exception {
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("action", action);
        return o;
    }

}
