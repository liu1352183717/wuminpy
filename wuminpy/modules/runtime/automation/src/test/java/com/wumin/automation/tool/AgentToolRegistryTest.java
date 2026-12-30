package com.wumin.automation.tool;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class AgentToolRegistryTest {
    @Test
    public void builtinStatusToolsAreRegistered() {
        assertEquals("app_status", AgentToolRegistry.get("app_status").name());
        assertEquals("debug_info", AgentToolRegistry.get("debug_info").name());
        assertEquals("app_launch", AgentToolRegistry.get("app_launch").name());
    }

    @Test
    public void uiReadToolsAreRegistered() {
        String[] names = {"ui_dump", "ui_text", "ui_find", "ui_wait", "ui_wait_stable", "ui_node_at"};
        for (String name : names) assertEquals(name, AgentToolRegistry.get(name).name());
    }

    @Test
    public void uiActionToolsAreRegistered() {
        String[] names = {"ui_tap", "ui_longpress", "ui_swipe", "ui_scroll",
                "ui_key", "ui_input", "screen_capture"};
        for (String name : names) assertEquals(name, AgentToolRegistry.get(name).name());
    }

    @Test
    public void visionToolsAreRegistered() {
        String[] names = {"vision_detect", "ocr_image", "ocr_screen",
                "mcp_server", "yolo_export"};
        for (String name : names) assertEquals(name, AgentToolRegistry.get(name).name());
    }

    @Test
    public void imageColorToolsAreRegistered() {
        String[] names = {"image_find", "image_find_multi", "color_at", "color_check",
                "color_find_any", "color_find_regions", "feature_find", "shape_find",
                "color_find", "color_find_multi", "models_list"};
        for (String name : names) assertEquals(name, AgentToolRegistry.get(name).name());
    }

    @Test
    public void executionToolsAreRegistered() {
        String[] names = {"python_run", "script_pool", "python_session", "java_call",
                "python_eval", "shell_exec", "term_start", "term_write", "term_read",
                "term_close", "term_list", "job_start", "job_status", "job_list", "job_cancel"};
        for (String name : names) assertEquals(name, AgentToolRegistry.get(name).name());
    }

    @Test
    public void remainingToolsAreRegistered() {
        String[] names = {"logs_clear", "logs_read", "plugins_list", "plugin_toggle",
                "logs_wait",
                "components_list", "component_remove", "component_install",
                "files_list", "file_read", "file_write", "http_fetch", "download",
                "clipboard", "notify", "apps_list", "events_recent", "events_wait",
                "events_emit", "events_status", "trigger_list", "trigger_add",
                "trigger_remove", "trigger_clear", "trigger_run", "record_start",
                "record_stop", "record_status", "record_floaty"};
        for (String name : names) assertEquals(name, AgentToolRegistry.get(name).name());
    }

    @Test
    public void runtimeToolsAreRegistered() {
        String[] names = {"runtime_list_tasks", "runtime_list_processes",
                "runtime_get_memory", "runtime_cancel", "runtime_get_diagnostics", "runtime_get_resources"};
        for (String name : names) assertEquals(name, AgentToolRegistry.get(name).name());
    }

    @Test
    public void unknownToolReturnsNull() {
        assertNull(AgentToolRegistry.get("tool_that_does_not_exist"));
    }

    @Test
    public void debugToolsAreRegistered() {
        String[] names = {"debug_session", "debug_breakpoints", "debug_control", "debug_state"};
        for (String name : names) assertEquals(name, AgentToolRegistry.get(name).name());
    }

    @Test
    public void appDebugAndShizukuToolsAreRegistered() {
        String[] names = {"app_state", "app_ui_tree", "app_ui_action",
                "app_action", "app_screenshot", "app_events", "app_wait_for",
                "app_record_start", "app_record_stop", "app_record_status", "app_replay",
                "shizuku_status", "shizuku_exec", "logcat_tail", "media_projection",
                "mcp_tasks"};
        for (String name : names) assertEquals(name, AgentToolRegistry.get(name).name());
    }

    @Test
    public void customToolCanBeRegistered() {
        AgentTool custom = new AgentTool() {
            @Override public String name() { return "test_custom_tool"; }
            @Override public org.json.JSONObject schema() { return null; }
            @Override public org.json.JSONObject execute(android.content.Context context,
                    org.json.JSONObject args) { return null; }
        };
        AgentToolRegistry.register(custom);
        assertNotNull(AgentToolRegistry.get("test_custom_tool"));
        assertEquals(custom, AgentToolRegistry.get("test_custom_tool"));
    }
}
