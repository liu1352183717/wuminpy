package com.wumin.automation.tool;

import android.content.Context;

import org.json.JSONObject;

/** B 阶段第一批：UI 读取类工具的 schema 与执行入口。 */
final class UiReadTools {
    private UiReadTools() {
    }

    static void install() {
        AgentToolRegistry.register(new AgentTool() {
            @Override public String name() { return "ui_dump"; }

            @Override public JSONObject schema() throws Exception {
                return AgentTools.tool("ui_dump", "读取界面节点树。mode=interactive 只保留可点击/有文字节点。",
                        new String[]{},
                        new AgentTools.P().add("mode", "string", "full 或 interactive，默认 interactive")
                                .add("max_nodes", "integer", "最多节点数，默认 400")
                                .add("package", "string", "只看该包名；foreground 表示前台包（默认），all 表示全部").json());
            }

            @Override public JSONObject execute(Context context, JSONObject a) throws Exception {
                return AgentUiTree.uiDump(a.optString("mode", "interactive"), a.optInt("max_nodes", 400),
                        AgentUiTree.resolvePackageFilter(a.optString("package", "foreground")));
            }
        });

        AgentToolRegistry.register(new AgentTool() {
            @Override public String name() { return "ui_text"; }

            @Override public JSONObject schema() throws Exception {
                return AgentTools.tool("ui_text", "读取界面扁平文字列表（带中心坐标，可按包名过滤）。",
                        new String[]{},
                        new AgentTools.P().add("package", "string", "foreground（默认）/ all / 具体包名").json());
            }

            @Override public JSONObject execute(Context context, JSONObject a) throws Exception {
                return AgentUiTree.uiText(AgentUiTree.resolvePackageFilter(a.optString("package", "foreground")));
            }
        });

        AgentToolRegistry.register(new AgentTool() {
            @Override public String name() { return "ui_find"; }

            @Override public JSONObject schema() throws Exception {
                return AgentTools.tool("ui_find", "按文字/描述查找节点，可等待、可直接点击。",
                        new String[]{"text"},
                        new AgentTools.P().add("text", "string", "要查找的文字/描述")
                                .add("timeout_ms", "integer", "最长等待毫秒，默认 0")
                                .add("click", "boolean", "找到后是否点击，默认 false")
                                .add("exact", "boolean", "精确匹配，默认 false")
                                .add("prefer_clickable", "boolean", "优先点可点击祖先（默认 true）")
                                .add("index", "integer", "取第几个匹配，默认 0")
                                .add("package", "string", "只看该包名（默认前台包）").json());
            }

            @Override public JSONObject execute(Context context, JSONObject a) throws Exception {
                return AgentUiTree.uiFind(a);
            }
        });

        AgentToolRegistry.register(new AgentTool() {
            @Override public String name() { return "ui_wait"; }

            @Override public JSONObject schema() throws Exception {
                return AgentTools.tool("ui_wait", "等待文字出现。",
                        new String[]{"text"},
                        new AgentTools.P().add("text", "string", "要等待的文字")
                                .add("timeout_ms", "integer", "超时毫秒，默认 5000")
                                .add("package", "string", "只看该包名（默认前台包）").json());
            }

            @Override public JSONObject execute(Context context, JSONObject a) throws Exception {
                return AgentUiTree.uiFind(AgentTools.waitArgs(AgentTools.requireString(a, "text"),
                        a.optLong("timeout_ms", 5000))
                        .put("package", a.optString("package", "foreground")));
            }
        });

        AgentToolRegistry.register(new AgentTool() {
            @Override public String name() { return "ui_wait_stable"; }

            @Override public JSONObject schema() throws Exception {
                return AgentTools.tool("ui_wait_stable", "等待界面稳定（节点树连续一段时间不变），减少误操作。",
                        new String[]{},
                        new AgentTools.P().add("timeout_ms", "integer", "最长等待，默认 5000")
                                .add("stable_ms", "integer", "稳定多久算稳定，默认 300").json());
            }

            @Override public JSONObject execute(Context context, JSONObject a) throws Exception {
                return AgentUiTree.uiWaitStable(a.optLong("timeout_ms", 5000), a.optLong("stable_ms", 300));
            }
        });

        AgentToolRegistry.register(new AgentTool() {
            @Override public String name() { return "ui_node_at"; }

            @Override public JSONObject schema() throws Exception {
                return AgentTools.tool("ui_node_at", "查询屏幕坐标处的节点（用于确认点击目标）。",
                        new String[]{"x", "y"},
                        new AgentTools.P().add("x", "integer", "横坐标")
                                .add("y", "integer", "纵坐标").json());
            }

            @Override public JSONObject execute(Context context, JSONObject a) throws Exception {
                return AgentUiTree.uiNodeAt(a.getInt("x"), a.getInt("y"));
            }
        });
    }
}
