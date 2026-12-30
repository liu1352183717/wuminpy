package com.wumin.automation.tool;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Map;

import org.json.JSONArray;
import org.json.JSONObject;

import com.wumin.logger.AppLog;

import android.content.Context;
import android.os.Build;
import fi.iki.elonen.NanoHTTPD;

/**
 * 本机 Agent 服务（debug 包，只听 127.0.0.1）。
 *
 * 对外提供两套入口，逻辑共用 {@link AgentTools}：
 * - MCP（JSON-RPC 2.0）：POST /mcp，支持 initialize / tools/list / tools/call / ping，批量请求
 * - 兼容 REST：/tap、/ui、/shot 等（旧脚本与 agentctl 仍可用）
 */
public final class AgentServer extends NanoHTTPD {

    private static final String TAG = "AgentServer";
    private static final int PORT = 8099;
    /** 旧版公共 Download 下的 token 文件；启动时删除并迁移到应用专属外部目录。 */
    private static final String LEGACY_TOKEN_FILE = "/sdcard/Download/DSH-Go/.agent-token";
    /** MCP 请求体上限 1MB，防止本机恶意进程打爆内存。 */
    private static final long MAX_BODY_BYTES = 1024 * 1024;

    private static AgentServer instance;
    private static Context appContextInstance;

    private final Context appContext;
    private final String token;
    private final boolean lan;

    private static final String PREFS = "wumin";
    private static final String KEY_LAN = "mcp_lan";
    private static final String KEY_AGENT_DEBUG = "mcp_agent_debug";

    private AgentServer(Context context, String token, boolean lan) {
        super(lan ? "0.0.0.0" : "127.0.0.1", PORT);
        this.appContext = context.getApplicationContext();
        this.token = token;
        this.lan = lan;
        appContextInstance = this.appContext;
    }

    /** debug 包启动时调用；重复调用无副作用。 */
    public static synchronized void start(Context context) {
        if (instance != null) {
            if (instance.isAlive()) return;
            // 旧实例线程已退出（端口释放/意外停止）：清理后重建，避免 isRunning 假阳性。
            try {
                instance.stop();
            } catch (Throwable ignored) {
            }
            instance = null;
        }
        android.content.SharedPreferences prefs =
                context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String token = prefs.getString("mcp_token", "");
        if (token == null || token.isEmpty()) {
            token = newToken();
            prefs.edit().putString("mcp_token", token).apply();
        }
        boolean lan = prefs.getBoolean(KEY_LAN, false);
        AgentServer server = new AgentServer(context, token, lan);
        try {
            server.start(NanoHTTPD.SOCKET_READ_TIMEOUT, false);
            instance = server;
            writeTokenFile(token, PORT);
            AppLog.i(TAG, "Agent 桥已启动: " + (lan ? "0.0.0.0" : "127.0.0.1") + ":" + PORT);
        } catch (Exception e) {
            AppLog.e(TAG, "Agent 桥启动失败（端口可能被占用）", e);
        }
    }

    public static boolean isRunning() {
        return instance != null && instance.isAlive();
    }

    /** 读取独立守护进程写入的状态文件（files/mcp_watchdog.json）。 */
    public static JSONObject watchdogStatus(Context context) {
        JSONObject out = new JSONObject();
        try {
            out.put("available", false);
            File file = new File(context.getFilesDir(), "mcp_watchdog.json");
            if (!file.isFile()) return out;
            byte[] data = new byte[(int) Math.min(file.length(), 64 * 1024)];
            try (FileInputStream in = new FileInputStream(file)) {
                int off = 0;
                while (off < data.length) {
                    int n = in.read(data, off, data.length - off);
                    if (n <= 0) break;
                    off += n;
                }
            }
            JSONObject status = new JSONObject(new String(data, StandardCharsets.UTF_8));
            status.put("available", true);
            long lastProbe = status.optLong("last_probe_at", 0L);
            status.put("stale", lastProbe <= 0L
                    || System.currentTimeMillis() - lastProbe > 15000L);
            return status;
        } catch (Throwable t) {
            try {
                out.put("available", false);
                out.put("error", String.valueOf(t));
            } catch (Throwable ignored) {
            }
            return out;
        }
    }

    /** 代理调试工具总开关：控制 app_* 与 Shizuku 工具；默认开启以保持完全掌控。 */
    public static boolean isAgentDebugEnabled(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_AGENT_DEBUG, true);
    }

    public static void setAgentDebugEnabled(Context context, boolean enabled) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_AGENT_DEBUG, enabled).apply();
        if (!enabled) {
            // 先通过任务层取消（会触发录制/回放的 generation 校验取消钩子），
            // 再执行调试桥停机（停止录制、取消回放、释放窗口监听）。
            try {
                McpTaskManager.cancelByType("action_record",
                        McpTaskManager.StopCause.SHUTDOWN, "代理调试工具已关闭");
                McpTaskManager.cancelByType("action_replay",
                        McpTaskManager.StopCause.SHUTDOWN, "代理调试工具已关闭");
            } catch (Throwable ignored) {
            }
        }
        try {
            com.wumin.core.debug.AppDebug debug =
                    com.wumin.core.AppServices.find(com.wumin.core.debug.AppDebug.class);
            if (debug != null) debug.onDebugEnabledChanged(context, enabled);
        } catch (Throwable t) {
            AppLog.w(TAG, "通知调试开关变化失败", t);
        }
    }

    /** 当前 token 文件路径（应用专属外部目录，非公共 Download）。 */
    public static String tokenFilePath(Context context) {
        File dir = context.getExternalFilesDir(null);
        if (dir == null) dir = new File(context.getFilesDir(), "mcp");
        return new File(dir, "agent-token").getAbsolutePath();
    }

    public static boolean isEnabled(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean("mcp_enabled", true);
    }

    public static void setEnabled(Context context, boolean enabled) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean("mcp_enabled", enabled).apply();
    }

    /** 本机局域网 IPv4 列表（去重）。 */
    public static java.util.List<String> localIpsPublic() {
        java.util.LinkedHashSet<String> out = new java.util.LinkedHashSet<>();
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
        return new java.util.ArrayList<>(out);
    }

    /** 停止服务（可再由 start 启动）。 */
    public static synchronized void stopServer() {
        if (instance != null) {
            instance.stop();
            instance = null;
        }
    }

    public static String currentToken() {
        return instance == null ? "" : instance.token;
    }

    public static boolean isLanEnabled(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_LAN, false);
    }

    /** 只写入局域网开关，不重启。 */
    public static void setLanPref(Context context, boolean enabled) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_LAN, enabled).apply();
    }

    /** 重启服务（token 持久化，不会变）。 */
    public static synchronized void restart(Context context) {
        if (instance != null) {
            instance.stop();
            instance = null;
        }
        start(context);
    }

    /** 切换局域网访问（同步重启，供内部调用）。 */
    public static void setLan(Context context, boolean enabled) {
        setLanPref(context, enabled);
        restart(context);
    }

    @Override
    public Response serve(IHTTPSession session) {
        if (Method.OPTIONS.equals(session.getMethod())) {
            Response pre = newFixedLengthResponse(Response.Status.NO_CONTENT, "text/plain", "");
            addCors(pre);
            return pre;
        }
        Response resp = serveInner(session);
        addCors(resp);
        return resp;
    }

    private static void addCors(Response r) {
        r.addHeader("Access-Control-Allow-Origin", "*");
        r.addHeader("Access-Control-Allow-Headers", "Content-Type, X-Agent-Token, Accept, Mcp-Session-Id");
        r.addHeader("Access-Control-Allow-Methods", "POST, GET, OPTIONS");
        r.addHeader("Mcp-Protocol-Version", "2025-06-18");
    }

    private Response serveInner(IHTTPSession session) {
        String uri = session.getUri();
        if (!authorized(session)) {
            return json(Response.Status.UNAUTHORIZED,
                    error("unauthorized; pass ?token= or X-Agent-Token"));
        }
        try {
            switch (uri) {
                case "/mcp":
                    return mcp(session);
                case "/api":
                    return apiIndex();
                case "/health":
                    return health();
                case "/ui":
                    return tool(session, "ui_dump", "mode", "full");
                case "/text":
                    return tool(session, "ui_text");
                case "/fg":
                    return foreground();
                case "/device":
                    return tool(session, "app_status");
                case "/tap":
                    return tool(session, "ui_tap");
                case "/longpress":
                    return tool(session, "ui_longpress");
                case "/swipe":
                    return tool(session, "ui_swipe");
                case "/back":
                    return toolWith(session, "ui_key", new JSONObject().put("key", "back"));
                case "/home":
                    return toolWith(session, "ui_key", new JSONObject().put("key", "home"));
                case "/recents":
                    return toolWith(session, "ui_key", new JSONObject().put("key", "recents"));
                case "/input":
                    return tool(session, "ui_input");
                case "/logs":
                    return tool(session, "logs_read");
                case "/waitFor":
                    return tool(session, "ui_wait");
                case "/run":
                    return tool(session, "python_run");
                case "/launch":
                    return tool(session, "app_launch");
                case "/plugins":
                    return tool(session, "plugins_list");
                case "/plugin/activate":
                    return toolWith(session, "plugin_toggle", toggleArgs(true));
                case "/plugin/deactivate":
                    return toolWith(session, "plugin_toggle", toggleArgs(false));
                case "/components":
                    return tool(session, "components_list");
                case "/component/install":
                    return tool(session, "component_install");
                case "/shell":
                    return tool(session, "shell_exec");
                case "/shot":
                    return shot();
                case "/terminal/start":
                    return terminalBridge(true);
                case "/terminal/stop":
                    return terminalBridge(false);
                default:
                    return json(Response.Status.NOT_FOUND, error("unknown endpoint: " + uri));
            }
        } catch (AgentTools.ParamException e) {
            return json(Response.Status.BAD_REQUEST, error(e.getMessage()));
        } catch (AgentTools.ToolNotFoundException e) {
            return json(Response.Status.NOT_FOUND, error(e.getMessage()));
        } catch (Exception e) {
            AppLog.e(TAG, "处理 " + uri + " 失败", e);
            return json(Response.Status.INTERNAL_ERROR, error(e.getMessage()));
        }
    }

    // ================= MCP =================

    private Response mcp(IHTTPSession session) throws Exception {
        if (!Method.POST.equals(session.getMethod())) {
            return json(Response.Status.METHOD_NOT_ALLOWED, error("请用 POST"));
        }
        String contentLength = session.getHeaders().get("content-length");
        if (contentLength != null) {
            try {
                if (Long.parseLong(contentLength) > MAX_BODY_BYTES) {
                    return json(Response.Status.PAYLOAD_TOO_LARGE,
                            error("请求体超过 " + MAX_BODY_BYTES + " 字节上限"));
                }
            } catch (NumberFormatException ignored) {
            }
        }
        Map<String, String> body = new java.util.HashMap<>();
        session.parseBody(body);
        String raw = body.get("postData");
        if (raw == null || raw.trim().isEmpty()) {
            return json(Response.Status.BAD_REQUEST, rpcParseError());
        }
        if (raw.length() > MAX_BODY_BYTES) {
            return json(Response.Status.PAYLOAD_TOO_LARGE,
                    error("请求体超过 " + MAX_BODY_BYTES + " 字节上限"));
        }
        raw = raw.trim();

        // 批量请求（JSON-RPC 数组）
        if (raw.startsWith("[")) {
            JSONArray batch;
            try {
                batch = new JSONArray(raw);
            } catch (Exception e) {
                return json(Response.Status.BAD_REQUEST, rpcParseError());
            }
            JSONArray responses = new JSONArray();
            for (int i = 0; i < batch.length(); i++) {
                JSONObject req = batch.optJSONObject(i);
                if (req == null) continue;
                JSONObject resp = McpProtocol.dispatch(appContext, req);
                if (resp != null) responses.put(resp);
            }
            if (responses.length() == 0) {
                return newFixedLengthResponse(Response.Status.NO_CONTENT, "application/json", "");
            }
            return mcpRaw(session, responses.toString());
        }

        JSONObject request;
        try {
            request = new JSONObject(raw);
        } catch (Exception e) {
            return json(Response.Status.BAD_REQUEST, rpcParseError());
        }
        JSONObject response = McpProtocol.dispatch(appContext, request);
        if (response == null) {
            return newFixedLengthResponse(Response.Status.NO_CONTENT, "application/json", "");
        }
        return mcpRaw(session, response.toString());
    }

    /** 按 Accept 返回 JSON 或 SSE（text/event-stream）。 */
    private Response mcpRaw(IHTTPSession session, String payload) {
        String accept = session.getHeaders().get("accept");
        if (accept != null && accept.contains("text/event-stream")) {
            String body = "event: message\ndata: " + payload + "\n\n";
            Response r = newFixedLengthResponse(Response.Status.OK, "text/event-stream", body);
            r.addHeader("Cache-Control", "no-cache");
            return r;
        }
        return newFixedLengthResponse(Response.Status.OK, "application/json; charset=utf-8", payload);
    }

    private static JSONObject rpcParseError() {
        JSONObject o = new JSONObject();
        try {
            o.put("jsonrpc", "2.0");
            o.put("id", JSONObject.NULL);
            JSONObject err = new JSONObject();
            err.put("code", -32700);
            err.put("message", "parse error");
            o.put("error", err);
        } catch (Exception ignored) {
        }
        return o;
    }

    private Response apiIndex() throws Exception {
        JSONObject o = new JSONObject();
        o.put("name", "wuminpy-app");
        o.put("protocol", "mcp-jsonrpc");
        o.put("mcp_endpoint", "/mcp");
        o.put("protocolVersions", new org.json.JSONArray()
                .put("2025-06-18").put("2025-03-26").put("2024-11-05").put("2024-10-07"));
        o.put("serverVersion", "1.2");
        o.put("lan", isLanEnabled(appContext));
        o.put("port", PORT);
        o.put("sse", "支持 Accept: text/event-stream");
        o.put("rest_endpoints", new org.json.JSONArray()
                .put("/health").put("/api").put("/ui").put("/text").put("/shot")
                .put("/tap").put("/swipe").put("/input").put("/launch").put("/shell").put("/run"));
        o.put("auth", "所有请求带 ?token= 或 X-Agent-Token");
        o.put("tools", McpProtocol.list(appContext));
        return json(Response.Status.OK, o);
    }

    // ================= 兼容 REST 端点 =================

    private Response tool(IHTTPSession session, String name, String... defaults) throws Exception {
        JSONObject args = new JSONObject();
        for (int i = 0; i + 1 < defaults.length; i += 2) {
            args.put(defaults[i], defaults[i + 1]);
        }
        for (Map.Entry<String, String> e : session.getParms().entrySet()) {
            args.put(e.getKey(), coerce(e.getValue()));
        }
        return json(Response.Status.OK, McpProtocol.call(appContext, name, args));
    }

    private Response toolWith(IHTTPSession session, String name, JSONObject base) throws Exception {
        for (Map.Entry<String, String> e : session.getParms().entrySet()) {
            base.put(e.getKey(), coerce(e.getValue()));
        }
        return json(Response.Status.OK, McpProtocol.call(appContext, name, base));
    }

    private static Object coerce(String value) {
        if (value == null) return "";
        String v = value.trim();
        if ("true".equalsIgnoreCase(v) || "false".equalsIgnoreCase(v)) {
            return Boolean.parseBoolean(v);
        }
        try {
            return Integer.parseInt(v);
        } catch (NumberFormatException ignored) {
        }
        try {
            return Double.parseDouble(v);
        } catch (NumberFormatException ignored) {
        }
        return value;
    }

    private static JSONObject toggleArgs(boolean activate) throws Exception {
        return new JSONObject().put("activate", activate);
    }

    private Response health() throws Exception {
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("sdk", Build.VERSION.SDK_INT);
        o.put("accessibility", com.wumin.automation.AutoRuntime.isServiceConnected());
        o.put("foreground", safeForeground());
        o.put("mcp", "/mcp");
        o.put("lan", isLanEnabled(appContext));
        return json(Response.Status.OK, o);
    }

    private Response foreground() throws Exception {
        JSONObject o = new JSONObject();
        o.put("package", safeForeground());
        return json(Response.Status.OK, o);
    }

    /** 截屏直接返回 PNG 字节（MCP 里用 screen_capture）。 */
    private Response shot() throws Exception {
        byte[] png = com.wumin.automation.ScreenCapture.capturePng(5000);
        if (png == null) {
            return json(Response.Status.INTERNAL_ERROR, error("截屏失败"));
        }
        return newFixedLengthResponse(Response.Status.OK, "image/png",
                new java.io.ByteArrayInputStream(png), png.length);
    }

    private Response terminalBridge(boolean start) throws Exception {
        if (start) {
            com.wumin.terminal.TerminalTcpBridge.INSTANCE.startServer(8083, true);
        } else {
            com.wumin.terminal.TerminalTcpBridge.INSTANCE.stopServer();
        }
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("listening", start ? "127.0.0.1:8083" : null);
        return json(Response.Status.OK, o);
    }

    // ================= 辅助 =================

    private boolean authorized(IHTTPSession session) {
        String provided = session.getParms().get("token");
        if (provided == null) provided = session.getHeaders().get("x-agent-token");
        return token.equals(provided);
    }

    private String safeForeground() {
        try {
            String pkg = com.wumin.automation.AutoRuntime.getForegroundPackage();
            return pkg == null ? "" : pkg;
        } catch (Exception e) {
            return "";
        }
    }

    private Response json(Response.Status status, JSONObject body) {
        return newFixedLengthResponse(status, "application/json; charset=utf-8", body.toString());
    }

    private static JSONObject error(String msg) {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", false);
            o.put("error", msg == null ? "unknown" : msg);
        } catch (Exception ignored) {
        }
        return o;
    }

    private static String newToken() {
        byte[] bytes = new byte[16];
        new SecureRandom().nextBytes(bytes);
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private static void writeTokenFile(String token, int port) {
        byte[] data = (token + "\n" + port + "\n").getBytes(StandardCharsets.UTF_8);
        // 删除历史遗留的公共 Download 副本，避免旧 token 泄露或被脚本误读。
        try {
            File legacy = new File(LEGACY_TOKEN_FILE);
            if (legacy.exists() && !legacy.delete()) {
                AppLog.w(TAG, "删除旧 token 文件失败: " + legacy.getAbsolutePath());
            }
        } catch (Exception e) {
            AppLog.w(TAG, "删除旧 token 文件异常: " + e.getMessage());
        }
        try {
            File dir = appContextInstance.getExternalFilesDir(null);
            if (dir == null) dir = new File(appContextInstance.getFilesDir(), "mcp");
            if (!dir.isDirectory() && !dir.mkdirs()) {
                throw new IllegalStateException("无法创建 token 目录: " + dir);
            }
            File f = new File(dir, "agent-token");
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(data);
            }
        } catch (Exception e) {
            AppLog.w(TAG, "写 token 文件失败: " + e.getMessage());
        }
    }
}
