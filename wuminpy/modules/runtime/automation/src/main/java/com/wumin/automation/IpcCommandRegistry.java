package com.wumin.automation;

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
        if (handler != null) handler.handle(action, cmd, writer, service);
    }
}
