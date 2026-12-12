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
 * MCP（JSON-RPC 2.0）协议层：请求分发、工具列举、工具调用、结果包装。
 *
 * 从 AgentTools 拆出（原 3064 行）。这里只管「协议怎么说」，
 * 「工具做什么」仍由 AgentToolRegistry 里的 AgentTool 实现负责。
 * 两者边界：本类不认识任何具体工具名。
 */
final class McpProtocol {

    private McpProtocol() {
    }

    public static JSONArray list() throws Exception {
        return list(null);
    }

    public static JSONArray list(Context context) throws Exception {
        JSONArray t = AgentToolRegistry.listSchemas();

                // 合并 /sdcard/PYLibs 里注册的自定义工具
        java.util.Set<String> builtin = new java.util.HashSet<>();
        for (int i = 0; i < t.length(); i++) builtin.add(t.getJSONObject(i).optString("name"));
        JSONArray custom = AgentCustomTools.customTools(context);
        for (int i = 0; i < custom.length(); i++) {
            JSONObject item = custom.optJSONObject(i);
            if (item == null) continue;
            String name = item.optString("name");
            if (name.isEmpty() || builtin.contains(name)) continue;
            JSONObject def = new JSONObject();
            def.put("name", name);
            def.put("description", item.optString("description", "自定义 Python 工具"));
            JSONObject schema = item.optJSONObject("inputSchema");
            if (schema == null) schema = schema(new String[]{}, new JSONObject());
            def.put("inputSchema", schema);
            t.put(def);
        }
        return t;
    }

    public static JSONObject dispatch(Context context, JSONObject request) {
        Object id = request.opt("id");
        JSONObject response = new JSONObject();
        try {
            response.put("jsonrpc", "2.0");
            if (id != null) response.put("id", id);
            String method = request.optString("method", "");
            switch (method) {
                case "initialize": {
                    JSONObject params = request.optJSONObject("params");
                    String requested = params == null ? "" : params.optString("protocolVersion", "");
                    JSONArray supported = new JSONArray();
                    supported.put("2025-06-18");
                    supported.put("2025-03-26");
                    supported.put("2024-11-05");
                    supported.put("2024-10-07");
                    String chosen = "2025-06-18";
                    for (int i = 0; i < supported.length(); i++) {
                        if (supported.optString(i).equals(requested)) {
                            chosen = requested;
                            break;
                        }
                    }
                    JSONObject result = new JSONObject();
                    result.put("protocolVersion", chosen);
                    JSONObject server = new JSONObject();
                    server.put("name", "wuminpy-app");
                    server.put("version", "1.2");
                    result.put("serverInfo", server);
                    result.put("capabilities", new JSONObject()
                            .put("tools", new JSONObject().put("listChanged", false))
                            .put("resources", new JSONObject().put("subscribe", false).put("listChanged", false))
                            .put("prompts", new JSONObject().put("listChanged", false))
                            .put("logging", new JSONObject()));
                    response.put("result", result);
                    break;
                }
                case "notifications/initialized":
                case "notifications/cancelled":
                    return null;
                case "ping":
                    response.put("result", new JSONObject());
                    break;
                case "resources/list":
                    response.put("result", new JSONObject().put("resources", new JSONArray()));
                    break;
                case "prompts/list":
                    response.put("result", new JSONObject().put("prompts", new JSONArray()));
                    break;
                case "logging/setLevel":
                    response.put("result", new JSONObject());
                    break;
                case "tools/list": {
                    JSONObject result = new JSONObject();
                    result.put("tools", list(context));
                    response.put("result", result);
                    break;
                }
                case "tools/call": {
                    JSONObject params = request.optJSONObject("params");
                    if (params == null) throw new ParamException("缺少 params");
                    String name = params.optString("name", "");
                    if (name.isEmpty()) throw new ParamException("缺少工具名");
                    JSONObject args = params.optJSONObject("arguments");
                    JSONObject output = call(context, name, args == null ? new JSONObject() : args);
                    response.put("result", toContent(output));
                    break;
                }
                default:
                    response.put("error", rpcError(-32601, "unknown method: " + method));
            }
        } catch (ParamException e) {
            response = rpcFailure(id, -32602, e.getMessage());
        } catch (ToolNotFoundException e) {
            response = rpcFailure(id, -32601, e.getMessage());
        } catch (Exception e) {
            response = rpcFailure(id, -32603, String.valueOf(e.getMessage()));
        }
        return response;
    }

    static JSONObject rpcFailure(Object id, int code, String message) {
        JSONObject o = new JSONObject();
        try {
            o.put("jsonrpc", "2.0");
            if (id != null) o.put("id", id);
            o.put("error", rpcError(code, message));
        } catch (Exception ignored) {
        }
        return o;
    }

    /** 把工具结果转成 MCP content 数组；带 imageBase64 时额外返回图像内容。 */
    static JSONObject toContent(JSONObject output) throws Exception {
        JSONObject result = new JSONObject();
        JSONArray content = new JSONArray();
        String image = output.optString("imageBase64", "");
        if (!image.isEmpty()) {
            JSONObject img = new JSONObject();
            img.put("type", "image");
            img.put("data", image);
            img.put("mimeType", output.optString("mimeType", "image/png"));
            content.put(img);
            output.remove("imageBase64");
        }
        JSONObject textPart = new JSONObject();
        textPart.put("type", "text");
        textPart.put("text", output.toString());
        content.put(textPart);
        result.put("content", content);
        result.put("isError", !output.optBoolean("ok", true));
        return result;
    }

    public static JSONObject call(Context context, String name, JSONObject a) throws Exception {
        AgentTool registered = AgentToolRegistry.get(name);
        if (registered != null) return registered.execute(context, a);
        JSONObject custom = AgentCustomTools.findCustomTool(context, name);
        if (custom != null) return AgentCustomTools.runCustomTool(context, custom, a);
        throw new ToolNotFoundException("unknown tool: " + name);
    }

    static JSONObject rpcError(int code, String message) throws Exception {
        JSONObject o = new JSONObject();
        o.put("code", code);
        o.put("message", message);
        return o;
    }
}
