package com.wumin.automation.tool;

import java.util.Locale;

import org.json.JSONArray;
import org.json.JSONObject;

import com.wumin.python.runtime.PythonRuntimeManager;
import com.wumin.automation.runtime.RuntimeProcesses;

import android.content.Context;

/**
 * 运行时管理 MCP 工具（阶段五）：任务 / 进程 / 内存 / 取消 / 诊断。
 * 数据源与「运行时管理」页面一致：{@link PythonRuntimeManager} + ActivityManager。
 */
final class RuntimeTools {
    private RuntimeTools() {
    }

    private interface Props {
        JSONObject build() throws Exception;
    }

    private interface Action {
        JSONObject run(Context context, JSONObject a) throws Exception;
    }

    private static void register(String name, String description, String[] required,
                                 Props props, Action action) {
        AgentToolRegistry.register(new AgentTool() {
            @Override public String name() { return name; }

            @Override public JSONObject schema() throws Exception {
                return AgentTools.tool(name, description, required, props.build());
            }

            @Override public JSONObject execute(Context context, JSONObject a) throws Exception {
                return action.run(context, a);
            }
        });
    }

    static void install() {
        register("runtime_list_tasks", "列出脚本运行时任务（排队/启动/运行/停止/结束），可按状态过滤。",
                new String[]{},
                () -> new AgentTools.P()
                        .add("state", "string",
                                "按状态过滤：QUEUED / STARTING / RUNNING / STOPPING / FINISHED / FAILED / CANCELLED")
                        .add("limit", "integer", "最多返回条数，默认 50")
                        .json(),
                RuntimeTools::listTasks);

        register("runtime_list_processes", "列出本应用相关进程（pid / 进程名 / 角色 / 是否纳管 / 重要性 / 槽位状态）。",
                new String[]{},
                () -> new AgentTools.P().json(),
                (c, a) -> listProcesses(c, false));

        register("runtime_get_memory", "读取各进程 PSS、Java/Native 堆和图形内存摘要（KB）、线程数、文件描述符数及系统内存压力。",
                new String[]{},
                () -> new AgentTools.P().json(),
                (c, a) -> listProcesses(c, true));

        register("runtime_cancel", "停止/取消一个脚本任务：排队中直接取消，运行中走三级停止。",
                new String[]{"script_id"},
                () -> new AgentTools.P()
                        .add("script_id", "string", "任务/脚本 id（python_run 返回的 scriptId）")
                        .json(),
                (c, a) -> {
                    String id = a.optString("script_id", "").trim();
                    if (id.isEmpty()) id = a.optString("task_id", "").trim();
                    if (id.isEmpty()) throw new AgentTools.ParamException("缺少参数: script_id");
                    boolean ok = PythonRuntimeManager.getInstance().requestStop(id);
                    JSONObject o = new JSONObject();
                    o.put("ok", ok);
                    o.put("script_id", id);
                    o.put("stopRequested", ok);
                    if (!ok) o.put("error", "任务不存在或已结束: " + id);
                    return o;
                });

        register("runtime_get_resources", "按任务查询资源，运行时返回 current，结束后返回清理前后的 before 和 after；未采集到时 available=false。",
                new String[]{"task_id"},
                () -> new AgentTools.P().add("task_id", "string", "runtime_list_tasks 返回的任务 id").json(),
                (c, a) -> {
                    String id = AgentTools.requireString(a, "task_id").trim();
                    if (id.isEmpty()) throw new AgentTools.ParamException("缺少参数: task_id");
                    return PythonRuntimeManager.getInstance().taskResources(id);
                });

        register("runtime_get_diagnostics", "运行时诊断快照：槽位/任务/队列 + 进程内存（与页面同源）。",
                new String[]{},
                () -> new AgentTools.P().json(),
                RuntimeTools::diagnostics);
    }

    private static JSONObject listTasks(Context context, JSONObject a) throws Exception {
        JSONObject diag = new JSONObject(PythonRuntimeManager.getInstance().diagnosticsJson());
        JSONArray tasks = diag.optJSONArray("tasks");
        String filter = a.optString("state", "").trim().toUpperCase(Locale.ROOT);
        int limit = Math.max(1, a.optInt("limit", 50));
        JSONArray out = new JSONArray();
        int total = 0;
        for (int i = 0; tasks != null && i < tasks.length(); i++) {
            JSONObject t = tasks.optJSONObject(i);
            if (t == null) continue;
            if (!filter.isEmpty() && !filter.equalsIgnoreCase(t.optString("state", ""))) continue;
            total++;
            if (out.length() < limit) out.put(t);
        }
        JSONArray queue = diag.optJSONArray("queue");
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("total", total);
        o.put("tasks", out);
        o.put("queued", queue != null ? queue.length() : 0);
        o.put("queue", queue != null ? queue : new JSONArray());
        o.put("max_queue", diag.optInt("max_queue", 0));
        return o;
    }

    private static JSONObject listProcesses(Context context, boolean withMemory) throws Exception {
        return listProcesses(context, withMemory,
                new JSONObject(PythonRuntimeManager.getInstance().diagnosticsJson()));
    }

    private static JSONObject listProcesses(Context context, boolean withMemory, JSONObject diag) throws Exception {
        JSONObject result = RuntimeProcesses.snapshot(context, withMemory);
        String pkg = context.getPackageName();
        JSONObject slotByProc = new JSONObject();
        JSONArray tasks = diag.optJSONArray("tasks");
        for (int i = 0; tasks != null && i < tasks.length(); i++) {
            JSONObject task = tasks.getJSONObject(i);
            if (task.has("finishedAtMs") || "QUEUED".equals(task.optString("state"))) continue;
            String name = task.optString("slot");
            if (!name.startsWith(":")) continue;
            slotByProc.put(pkg + name, new JSONObject().put("state", task.getString("state"))
                    .put("taskId", task.getString("id")));
        }
        JSONArray slots = diag.optJSONArray("slots");
        for (int i = 0; slots != null && i < slots.length(); i++) {
            JSONObject s = slots.optJSONObject(i);
            if (s != null) slotByProc.put(pkg + s.optString("name"), s);
        }

        JSONArray processes = result.getJSONArray("processes");
        for (int i = 0; i < processes.length(); i++) {
            JSONObject o = processes.getJSONObject(i);
            JSONObject slot = slotByProc.optJSONObject(o.getString("process"));
            if (slot != null) {
                o.put("slotState", slot.optString("state", ""));
                o.put("slotTaskId", slot.optString("taskId", ""));
            }
        }
        return result;
    }

    private static JSONObject diagnostics(Context context, JSONObject a) throws Exception {
        JSONObject diag = new JSONObject(PythonRuntimeManager.getInstance().diagnosticsJson());
        JSONObject o = listProcesses(context, true, diag);
        o.put("diagnostics", diag);
        return o;
    }
}
