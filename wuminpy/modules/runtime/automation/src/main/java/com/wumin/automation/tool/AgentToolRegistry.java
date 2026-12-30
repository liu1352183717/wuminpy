package com.wumin.automation.tool;

import java.util.LinkedHashMap;
import java.util.Map;

import org.json.JSONArray;
import org.json.JSONObject;

import android.content.Context;

/**
 * MCP 工具注册表。清单由注册表生成。
 * McpProtocol.call 先查注册表，未命中再查运行时自定义工具；
 * 80 个内置工具全部在下面的 static 块注册。
 */
public final class AgentToolRegistry {
    private static final Map<String, AgentTool> TOOLS = new LinkedHashMap<>();

    static {
        register(new AppStatusTool());
        register(new DebugInfoTool());
        register(new AppLaunchTool());
        UiReadTools.install();
        UiActionTools.install();
        VisionTools.install();
        ImageColorTools.install();
        ExecutionTools.install();
        RemainingTools.install();
        RuntimeTools.install();
        DebugTools.install();
        VirtualUiTools.install();
        AppDebugTools.install();
        ShizukuTools.install();
        MediaProjectionTools.install();
        McpTaskTools.install();
    }

    private AgentToolRegistry() {
    }

    public static synchronized void register(AgentTool tool) {
        if (tool == null) throw new IllegalArgumentException("tool must not be null");
        String name = tool.name();
        if (name == null || name.isEmpty()) throw new IllegalArgumentException("tool name must not be empty");
        if (TOOLS.containsKey(name)) throw new IllegalStateException("tool already registered: " + name);
        TOOLS.put(name, tool);
    }

    public static AgentTool get(String name) {
        return TOOLS.get(name);
    }

    public static JSONArray listSchemas() throws Exception {
        JSONArray schemas = new JSONArray();
        for (AgentTool tool : TOOLS.values()) schemas.put(tool.schema());
        return schemas;
    }

    private static final class AppStatusTool implements AgentTool {
        @Override public String name() { return "app_status"; }

        @Override public JSONObject schema() throws Exception {
            return AgentTools.tool("app_status",
                    "查看 App 与设备状态：前台包名、无障碍是否可用、系统版本、屏幕尺寸、版本号。",
                    new String[]{}, new AgentTools.P().json());
        }

        @Override public JSONObject execute(Context context, JSONObject args) throws Exception {
            return AgentTools.appStatus(context);
        }
    }

    private static final class DebugInfoTool implements AgentTool {
        @Override public String name() { return "debug_info"; }

        @Override public JSONObject schema() throws Exception {
            return AgentTools.tool("debug_info", "调试信息：进程、内存、目录、Python 环境、组件数量。",
                    new String[]{}, new AgentTools.P().json());
        }

        @Override public JSONObject execute(Context context, JSONObject args) throws Exception {
            return AgentTools.debugInfo(context);
        }
    }

    private static final class AppLaunchTool implements AgentTool {
        @Override public String name() { return "app_launch"; }

        @Override public JSONObject schema() throws Exception {
            return AgentTools.tool("app_launch", "按包名拉起应用。",
                    new String[]{"package"},
                    new AgentTools.P().add("package", "string", "目标包名").json());
        }

        @Override public JSONObject execute(Context context, JSONObject args) throws Exception {
            String pkg = args.optString("package", "");
            if (pkg.isEmpty()) throw new AgentTools.ParamException("缺少参数: package");
            return AgentTools.launch(context, pkg);
        }
    }
}
