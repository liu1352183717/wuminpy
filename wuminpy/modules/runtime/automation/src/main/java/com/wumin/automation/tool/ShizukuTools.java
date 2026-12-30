package com.wumin.automation.tool;

import org.json.JSONObject;

import com.wumin.core.ShizukuApi;

import android.content.Context;

/**
 * Shizuku 设备通道工具。命令以 Shizuku 的 shell/root 身份执行（取决于 Shizuku 启动方式），
 * 与 App uid 的 shell_exec 分离；MCP 请求线程执行，不会阻塞主线程。
 */
final class ShizukuTools {
    private static final int MAX_STDOUT_CHARS = 100_000;

    private ShizukuTools() {
    }

    private interface Action {
        JSONObject run(Context context, JSONObject args) throws Exception;
    }

    private static void register(String name, String description, String[] required,
                                 AgentTools.P props, Action action) throws Exception {
        AgentToolRegistry.register(new AgentTool() {
            @Override public String name() {
                return name;
            }

            @Override public JSONObject schema() throws Exception {
                return AgentTools.tool(name, description, required, props.json());
            }

            @Override public JSONObject execute(Context context, JSONObject args) throws Exception {
                if (!AgentServer.isAgentDebugEnabled(context)) return disabled();
                return action.run(context, args);
            }
        });
    }

    private static JSONObject disabled() throws Exception {
        JSONObject o = new JSONObject();
        o.put("ok", false);
        o.put("error", "代理调试工具已关闭：请在 App 的 AI工具 → MCP 页面打开“代理调试工具”");
        return o;
    }

    static void install() {
        try {
            register("shizuku_status",
                "查看 Shizuku 状态：是否安装/服务运行/已授权/可用，以及版本与执行身份 uid。",
                new String[]{},
                new AgentTools.P(),
                (c, a) -> status());

        register("shizuku_exec",
                "通过 Shizuku 的 shell/root 身份执行一条命令（例如 pm grant、settings、am、screencap）；"
                        + "以 App uid 运行的 shell_exec 不能完成这些特权操作。返回 stdout（上限 100000 字符）。",
                new String[]{"command"},
                new AgentTools.P()
                        .add("command", "string", "要执行的 shell 命令")
                        .add("timeout_ms", "integer", "超时毫秒，1000-300000，默认 15000"),
                (c, a) -> exec(a.optString("command", ""), a.optInt("timeout_ms", 15000)));

        register("logcat_tail",
                "通过 Shizuku 读取设备 logcat 末尾（需要 Shizuku 已授权运行）。crash_only=true 读取 crash "
                        + "buffer（FATAL EXCEPTION/ANR）；filter 做不区分大小写的包含过滤。Shizuku 不可用时提示改用 "
                        + "logs_read kind=crash 查看 App 崩溃日志。",
                new String[]{},
                new AgentTools.P()
                        .add("lines", "integer", "读取行数，默认 200，最大 2000")
                        .add("filter", "string", "可选：只保留包含该文本的行（不区分大小写）")
                        .add("crash_only", "boolean", "true 读取 crash buffer，默认 false")
                        .add("timeout_ms", "integer", "命令超时毫秒，默认 10000"),
                (c, a) -> logcatTail(a));
        } catch (Exception e) {
            throw new IllegalStateException("register shizuku tools failed", e);
        }
    }

    private static JSONObject status() throws Exception {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", true);
            o.put("installed", ShizukuApi.isInstalled());
            o.put("available", ShizukuApi.isAvailable());
            o.put("hasPermission", ShizukuApi.hasPermission());
            o.put("preV11", ShizukuApi.isPreV11());
            o.put("ready", ShizukuApi.isReady());
            o.put("version", ShizukuApi.getVersion());
            o.put("uid", ShizukuApi.getUid());
        } catch (Throwable t) {
            o.put("ok", false);
            o.put("error", message(t));
        }
        return o;
    }

    private static JSONObject exec(String command, int timeoutMs) throws Exception {
        JSONObject o = new JSONObject();
        String cmd = command == null ? "" : command.trim();
        if (cmd.isEmpty()) {
            o.put("ok", false);
            o.put("error", "缺少参数: command");
            return o;
        }
        AgentAudit.record("shizuku_exec", cmd);
        int timeout = Math.max(1000, Math.min(300_000, timeoutMs <= 0 ? 15000 : timeoutMs));
        String label = cmd.length() > 80 ? cmd.substring(0, 80) : cmd;
        McpTaskManager.Task task = McpTaskManager.start("shizuku_exec", label,
                timeout + 1000L, null);
        try {
            String stdout = ShizukuApi.runCommand(cmd, timeout);
            boolean truncated = stdout != null && stdout.length() > MAX_STDOUT_CHARS;
            if (truncated) stdout = stdout.substring(0, MAX_STDOUT_CHARS) + "\n…(truncated)";
            o.put("ok", true);
            o.put("stdout", stdout == null ? "" : stdout);
            o.put("truncated", truncated);
            o.put("timeout_ms", timeout);
            if (task.isCancelRequested()) {
                task.stopped("shizuku_exec 已取消");
            } else {
                task.complete("stdout=" + (stdout == null ? 0 : stdout.length()));
            }
        } catch (Throwable t) {
            o.put("ok", false);
            o.put("error", message(t));
            o.put("timeout_ms", timeout);
            if (task.isCancelRequested()) task.stopped("shizuku_exec 已取消");
            else task.fail(message(t));
        }
        o.put("task_id", task.id);
        return o;
    }

    private static JSONObject logcatTail(JSONObject args) throws Exception {
        JSONObject o = new JSONObject();
        int lines = Math.max(1, Math.min(2000, args.optInt("lines", 200)));
        String filter = args.optString("filter", "").trim().toLowerCase(java.util.Locale.ROOT);
        boolean crashOnly = args.optBoolean("crash_only", false);
        AgentAudit.record("logcat_tail",
                "lines=" + lines + " crash_only=" + crashOnly + " filter=" + filter);
        int timeout = Math.max(1000, Math.min(30_000, args.optInt("timeout_ms", 10000)));
        if (!ShizukuApi.isReady()) {
            o.put("ok", false);
            o.put("error", "Shizuku 未就绪，无法读取系统 logcat；可先用 logs_read kind=crash 查看 App 崩溃日志");
            return o;
        }
        McpTaskManager.Task task = McpTaskManager.start("logcat_tail",
                (crashOnly ? "crash" : "main") + " lines=" + lines,
                timeout + 1000L, null);
        String command = crashOnly
                ? "logcat -d -b crash -v threadtime -t " + lines
                : "logcat -d -v threadtime -t " + lines;
        try {
            String raw = ShizukuApi.runCommand(command, timeout / 1000);
            String[] all = raw == null ? new String[0] : raw.split("\n");
            java.util.List<String> kept = new java.util.ArrayList<>();
            for (String line : all) {
                if (!filter.isEmpty()
                        && !line.toLowerCase(java.util.Locale.ROOT).contains(filter)) {
                    continue;
                }
                kept.add(line);
            }
            StringBuilder text = new StringBuilder();
            boolean truncated = false;
            for (String line : kept) {
                if (text.length() + line.length() + 1 > MAX_STDOUT_CHARS) {
                    truncated = true;
                    break;
                }
                text.append(line).append('\n');
            }
            o.put("ok", true);
            o.put("crash_only", crashOnly);
            o.put("filter", filter);
            o.put("count", kept.size());
            o.put("lines", text.toString());
            o.put("truncated", truncated);
            if (task.isCancelRequested()) {
                task.stopped("logcat_tail 已取消");
            } else {
                task.complete("lines=" + kept.size());
            }
        } catch (Throwable t) {
            o.put("ok", false);
            o.put("error", message(t));
            if (task.isCancelRequested()) task.stopped("logcat_tail 已取消");
            else task.fail(message(t));
        }
        o.put("task_id", task.id);
        return o;
    }

    private static String message(Throwable t) {
        if (t == null) return "";
        String m = t.getMessage();
        return m == null || m.isEmpty() ? t.getClass().getSimpleName() : m;
    }
}
