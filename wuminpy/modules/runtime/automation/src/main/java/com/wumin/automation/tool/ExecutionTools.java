package com.wumin.automation.tool;

import android.content.Context;

import org.json.JSONObject;

/** B 阶段第四批：执行 / 终端 / 任务类工具。 */
final class ExecutionTools {
    private ExecutionTools() {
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
        register("python_run", "运行手机目录下的 Python 脚本（异步，返回 scriptId）。",
                new String[]{"path"},
                () -> new AgentTools.P().add("path", "string", "脚本绝对路径")
                        .add("debug", "boolean", "调试模式，默认 false").json(),
                (c, a) -> {
                    String path = AgentTools.requireString(a, "path");
                    boolean debug = a.optBoolean("debug", false);
                    JSONObject out = AgentTools.pythonRun(path, debug);
                    String scriptId = out.optString("scriptId", "");
                    if (out.optBoolean("ok", false) && !scriptId.isEmpty()) {
                        String label;
                        try {
                            label = new java.io.File(path).getName();
                        } catch (Throwable t) {
                            label = path;
                        }
                        final String sid = scriptId;
                        McpTaskManager.Task task = McpTaskManager.start("python_run", label, 0L,
                                (cause, reason) -> {
                                    try {
                                        com.wumin.python.runtime.PythonRuntimeManager.getInstance()
                                                .requestStop(sid);
                                    } catch (Throwable ignored) {
                                    }
                                    return false;
                                },
                                scriptId,
                                () -> PythonTaskReporter.probe(sid));
                        PythonTaskReporter.register(scriptId, task);
                        out.put("task_id", task.id);
                    }
                    return out;
                });

        register("script_pool", "脚本进程池：status / diagnostics / reset（卡死恢复）。"
                        + " status 返回 slots/general_slots/session_slots/busy/free/running/queued "
                        + "以及每槽位明细 slots_detail 与任务列表 tasks。",
                new String[]{},
                () -> new AgentTools.P().add("action", "string", "status | diagnostics | reset").json(),
                (c, a) -> AgentTools.scriptPool(c, a));

        register("python_session", "内嵌 Python 常驻会话管理：status / stop。",
                new String[]{},
                () -> new AgentTools.P().add("action", "string", "status | stop").json(),
                (c, a) -> AgentTools.pythonSession(c, a));

        register("java_call", "直接调用 Java 类：静态方法/字段/构造函数（内嵌解释器，javabridge）。",
                new String[]{"class"},
                () -> new AgentTools.P().add("class", "string",
                                "全限定类名，如 java.lang.System、android.os.Build$VERSION")
                        .add("method", "string", "静态方法名")
                        .add("field", "string", "静态字段名")
                        .add("args", "string", "方法参数 JSON 数组，默认 []")
                        .add("new", "boolean", "true 表示调用构造函数").json(),
                (c, a) -> AgentTools.javaCall(c, a));

        register("python_eval", "直接执行一段 Python 代码并返回输出（同步，限时）。",
                new String[]{"code"},
                () -> new AgentTools.P().add("code", "string", "要执行的代码")
                        .add("timeout_ms", "integer", "超时毫秒，默认 20000")
                        .add("engine", "string",
                                "shell（默认，外部进程）| app（内嵌解释器，可用 javabridge）").json(),
                (c, a) -> {
                    if ("app".equalsIgnoreCase(a.optString("engine", ""))
                            || "inproc".equalsIgnoreCase(a.optString("engine", ""))) {
                        return AgentTools.pythonEvalInApp(c, AgentTools.requireString(a, "code"),
                                a.optLong("timeout_ms", 30000));
                    }
                    return AgentTools.pythonEval(c, AgentTools.requireString(a, "code"),
                            a.optLong("timeout_ms", 20000));
                });

        register("shell_exec", "执行一条命令（一次性 shell，环境变量齐全，自动去掉启动横幅）。长命令用 async。",
                new String[]{"cmd"},
                () -> new AgentTools.P().add("cmd", "string", "要执行的命令")
                        .add("cwd", "string", "工作目录，默认 App 家目录")
                        .add("env", "object", "额外环境变量（键值对）")
                        .add("timeout_ms", "integer", "同步超时，默认 20000，最大 30000")
                        .add("async", "boolean", "是否转异步任务，默认 false")
                        .add("clean", "boolean", "是否去掉启动横幅，默认 true").json(),
                (c, a) -> AgentShellRuntime.shellExec(c, a));

        register("term_start", "开一个持久终端会话（cd/export 会保留）。",
                new String[]{},
                () -> new AgentTools.P().add("cwd", "string", "初始工作目录，默认家目录").json(),
                (c, a) -> AgentShellRuntime.termStart(c, a.optString("cwd", "")));

        register("term_write", "向会话写入命令或文本。",
                new String[]{"session", "input"},
                () -> new AgentTools.P().add("session", "string", "会话 id")
                        .add("input", "string", "要写入的文本（默认自动补换行）")
                        .add("newline", "boolean", "是否补换行，默认 true").json(),
                (c, a) -> AgentShellRuntime.termWrite(AgentTools.requireString(a, "session"),
                        AgentTools.requireString(a, "input"), a.optBoolean("newline", true)));

        register("term_read", "读取会话新增输出（可等待）。",
                new String[]{"session"},
                () -> new AgentTools.P().add("session", "string", "会话 id")
                        .add("wait_ms", "integer", "等待新输出的毫秒，默认 0")
                        .add("max_chars", "integer", "最多返回字符，默认 20000").json(),
                (c, a) -> AgentShellRuntime.termRead(AgentTools.requireString(a, "session"),
                        a.optLong("wait_ms", 0), a.optInt("max_chars", 20000)));

        register("term_close", "关闭终端会话。",
                new String[]{"session"},
                () -> new AgentTools.P().add("session", "string", "会话 id").json(),
                (c, a) -> AgentShellRuntime.termClose(AgentTools.requireString(a, "session")));

        register("term_list", "列出终端会话。",
                new String[]{},
                () -> new AgentTools.P().json(),
                (c, a) -> AgentShellRuntime.termList());

        register("job_start", "启动后台任务（长命令、安装等），立即返回 jobId。",
                new String[]{"cmd"},
                () -> new AgentTools.P().add("cmd", "string", "命令")
                        .add("name", "string", "任务名（可选）")
                        .add("timeout_ms", "integer", "任务超时毫秒，默认 0 表示不限").json(),
                (c, a) -> AgentShellRuntime.jobStart(c, AgentTools.requireString(a, "cmd"),
                        a.optString("name", ""), a.optLong("timeout_ms", 0)));

        register("job_status", "查询任务状态与输出。",
                new String[]{"id"},
                () -> new AgentTools.P().add("id", "string", "jobId")
                        .add("tail", "integer", "只返回末尾多少字符，默认全部").json(),
                (c, a) -> AgentShellRuntime.jobStatus(AgentTools.requireString(a, "id"),
                        a.optInt("tail", 0)));

        register("job_list", "列出所有任务。",
                new String[]{},
                () -> new AgentTools.P().json(),
                (c, a) -> AgentShellRuntime.jobList());

        register("job_cancel", "取消任务。",
                new String[]{"id"},
                () -> new AgentTools.P().add("id", "string", "jobId").json(),
                (c, a) -> AgentShellRuntime.jobCancel(AgentTools.requireString(a, "id")));
    }
}
