package com.wumin.automation.tool;

import org.json.JSONObject;

import android.content.Context;

/**
 * MCP 统一任务管理工具：`mcp_tasks`。
 *
 * <p>action=list/status/cancel/cancel_all；任务由各能力通过 {@link McpTaskManager}
 * 注册，便于统一查看任务 ID、状态、超时、取消与结果摘要。</p>
 */
final class McpTaskTools {

    private McpTaskTools() {
    }

    private static JSONObject error(String message) throws Exception {
        JSONObject out = new JSONObject();
        out.put("ok", false);
        out.put("error", message);
        return out;
    }

    static void install() {
        AgentToolRegistry.register(new AgentTool() {
            @Override public String name() {
                return "mcp_tasks";
            }

            @Override public JSONObject schema() throws Exception {
                return AgentTools.tool("mcp_tasks",
                        "MCP 统一任务管理：列出/查询/取消 MCP 长耗时任务（动作录制回放、"
                                + "UI 等待、logs_wait、Shizuku 执行、屏幕录制、python_run、后台 shell job 等）。"
                                + "每个任务有统一 task_id、type、state（running/completed/failed/cancelled/timed_out）、"
                                + "elapsed_ms、timeout_ms、ref_id、error/result 摘要；取消会触发对应能力的取消钩子。",
                        new String[]{},
                        new AgentTools.P()
                                .add("action", "string", "list（默认）| status | cancel | cancel_all")
                                .add("id", "string", "status/cancel 的任务 ID（mcp-...）")
                                .add("type", "string", "按任务类型过滤，如 action_replay / action_record / "
                                        + "ui_wait / logs_wait / shizuku_exec / logcat_tail / screen_record / "
                                        + "python_run / shell_job")
                                .add("state", "string", "列表过滤：running/completed/failed/cancelled/timed_out")
                                .add("limit", "integer", "list 最多返回条数，默认 50")
                                .json());
            }

            @Override public JSONObject execute(Context context, JSONObject a) throws Exception {
                String action = a.optString("action", "list").trim();
                if (action.isEmpty()) action = "list";
                switch (action) {
                    case "list":
                        return McpTaskManager.list(a.optString("type", ""),
                                a.optString("state", ""), a.optInt("limit", 50));
                    case "status": {
                        String id = a.optString("id", "").trim();
                        if (id.isEmpty()) return error("mcp_tasks status 需要 id");
                        return McpTaskManager.status(id);
                    }
                    case "cancel": {
                        String id = a.optString("id", "").trim();
                        if (id.isEmpty()) return error("mcp_tasks cancel 需要 id");
                        JSONObject out = McpTaskManager.cancel(id, "mcp_tasks cancel");
                        AgentAudit.record("mcp_tasks", "cancel " + id);
                        return out;
                    }
                    case "cancel_all": {
                        String type = a.optString("type", "").trim();
                        JSONObject out = McpTaskManager.cancelAll(type, "mcp_tasks cancel_all");
                        AgentAudit.record("mcp_tasks", "cancel_all " + type);
                        return out;
                    }
                    default:
                        return error("未知 action: " + action
                                + "（支持 list/status/cancel/cancel_all）");
                }
            }
        });
    }
}
