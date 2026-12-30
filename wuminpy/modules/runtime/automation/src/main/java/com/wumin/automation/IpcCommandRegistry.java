package com.wumin.automation;

import com.wumin.logger.AppLog;

import org.json.JSONObject;

import java.io.PrintWriter;
import java.util.HashMap;
import java.util.Map;

/** IPC 命令注册表：action → 处理器。 */
final class IpcCommandRegistry {
    interface CommandHandler {
        void handle(String action, JSONObject cmd, PrintWriter writer, AccessibilityBridge service) throws Exception;
    }

    private static final Map<String, CommandHandler> HANDLERS = new HashMap<>();

    static {
        IpcCommandHandlersA.install();
        IpcCommandHandlersB.install();
    }

    private IpcCommandRegistry() {}

    static void register(String action, CommandHandler handler) {
        HANDLERS.put(action, handler);
    }

    static void handle(JSONObject cmd, PrintWriter writer) throws Exception {
        String action = cmd.optString("action");
        AccessibilityBridge service = AccessibilityBridges.current();
        if (service == null) {
            writer.println("{\"status\": \"error\", \"msg\": \"无障碍服务未运行\"}");
            return;
        }
        CommandHandler handler = HANDLERS.get(action);
        if (handler == null) {
            JSONObject response = new JSONObject();
            response.put("status", "error");
            response.put("msg", "unknown action: " + action);
            writer.println(response.toString());
            return;
        }
        try {
            handler.handle(action, cmd, writer, service);
        } catch (Exception e) {
            AppLog.e("IPC", "command failed: " + action, e);
            JSONObject response = new JSONObject();
            response.put("status", "error");
            response.put("msg", "command failed: " + action);
            writer.println(response.toString());
        }
    }
}
