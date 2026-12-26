package com.wumin.automation.tool;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.json.JSONArray;
import org.json.JSONObject;

import com.wumin.core.debug.DebugSessionManager;
import com.wumin.core.debug.SessionSnapshot;
import com.wumin.core.debug.StackFrame;
import com.wumin.core.debug.ThreadInfo;
import com.wumin.core.debug.Variable;
import com.wumin.python.runtime.PythonRuntimeManager;

import android.content.Context;

/**
 * MCP 调试工具：独立调试会话管理、断点、单步控制与状态查询。
 * 与编辑器共用 DebugSessionManager，不要求编辑器页面打开。
 */
final class DebugTools {
    private DebugTools() {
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
                try {
                    return action.run(context, a);
                } catch (AgentTools.ParamException | AgentTools.ToolNotFoundException e) {
                    throw e;
                } catch (Exception e) {
                    JSONObject o = new JSONObject();
                    o.put("ok", false);
                    o.put("error", e.getMessage() != null ? e.getMessage() : e.toString());
                    return o;
                }
            }
        });
    }

    static void install() {
        register("debug_session", "管理独立调试会话：start 启动脚本调试并建立 DAP 会话，stop 结束会话并停止脚本，list 列出会话，status 查询单个会话。",
                new String[]{"action"},
                () -> new AgentTools.P()
                        .add("action", "string", "start / stop / list / status")
                        .add("path", "string", "start 时的脚本路径（/sdcard 或 App 私有目录）")
                        .add("task_id", "string", "调试会话任务 id（python_run 的 scriptId，也兼容 script_id）")
                        .add("script_id", "string", "任务/脚本 id，task_id 的别名")
                        .add("wait_ms", "integer", "start 时等待会话就绪的最长毫秒数（默认 0，最大 15000）")
                        .json(),
                DebugTools::session);

        register("debug_breakpoints", "查看或修改调试断点（进程级共享，对编辑器和 MCP 调试会话同时生效）。",
                new String[]{"action"},
                () -> new AgentTools.P()
                        .add("action", "string", "set / add / remove / list / clear")
                        .add("path", "string", "脚本路径")
                        .add("line", "integer", "单行行号")
                        .add("lines", "array", "多行行号数组")
                        .json(),
                DebugTools::breakpoints);

        register("debug_control", "控制已暂停/运行中的 Python 调试会话：continue / next / step_in / step_out / pause。",
                new String[]{"command"},
                () -> new AgentTools.P()
                        .add("task_id", "string", "调试会话任务 id（也兼容 script_id）")
                        .add("script_id", "string", "任务/脚本 id，task_id 的别名")
                        .add("command", "string", "continue / next / step_in / step_out / pause（兼容 stepOver/stepInto/stepOut）")
                        .add("thread_id", "integer", "线程 id，0/省略时使用当前停止线程或首个线程")
                        .json(),
                DebugTools::control);

        register("debug_state", "查询调试会话状态：session / threads / stack / variables / evaluate。",
                new String[]{"task_id"},
                () -> new AgentTools.P()
                        .add("task_id", "string", "调试会话任务 id（也兼容 script_id）")
                        .add("script_id", "string", "任务/脚本 id，task_id 的别名")
                        .add("kind", "string", "session（默认）/ threads / stack / variables / evaluate")
                        .add("thread_id", "integer", "threads/stack 可选线程 id")
                        .add("frame_id", "integer", "variables/evaluate 的栈帧 id")
                        .add("expression", "string", "evaluate 时的表达式")
                        .json(),
                DebugTools::state);
    }

    // ── debug_session ──

    private static JSONObject session(Context context, JSONObject a) throws Exception {
        DebugSessionManager manager = DebugSessionManager.getInstance();
        String action = AgentTools.requireString(a, "action").trim().toLowerCase(java.util.Locale.ROOT);
        if ("start".equals(action)) {
            String path = AgentTools.requireString(a, "path");
            File file = AgentTools.checkedFile(path, context);
            JSONObject run = AgentTools.pythonRun(file.getAbsolutePath(), true);
            if (!run.optBoolean("ok", false)) return run;
            String scriptId = run.optString("scriptId", "").trim();
            if (scriptId.isEmpty()) {
                JSONObject o = new JSONObject();
                o.put("ok", false);
                o.put("error", "没有返回 scriptId");
                return o;
            }
            DebugSessionManager.Session session = manager.openSession(scriptId, file.getAbsolutePath(), 30_000L);
            long waitMs = Math.max(0L, Math.min(15_000L, a.optLong("wait_ms", 0L)));
            long deadline = System.currentTimeMillis() + waitMs;
            SessionSnapshot snapshot = manager.snapshot(scriptId);
            while (waitMs > 0 && System.currentTimeMillis() < deadline) {
                snapshot = manager.snapshot(scriptId);
                if (snapshot == null) break;
                String state = snapshot.getState();
                if (!"PENDING".equals(state) && !"WAITING_ENDPOINT".equals(state)
                        && !"CONNECTING".equals(state) && !"HANDSHAKING".equals(state)) {
                    break;
                }
                Thread.sleep(50L);
            }
            if (snapshot == null) snapshot = manager.snapshot(scriptId);
            JSONObject o = new JSONObject();
            boolean failed = snapshot == null || "TERMINATED".equals(snapshot.getState()) || "FAILED".equals(snapshot.getState());
            o.put("ok", !failed);
            o.put("action", "start");
            o.put("task_id", scriptId);
            o.put("scriptId", scriptId);
            if (snapshot != null) o.put("session", sessionJson(snapshot));
            else o.put("error", session.getLastError() != null ? session.getLastError() : "调试会话已结束");
            return o;
        }
        if ("stop".equals(action)) {
            String id = idOf(a);
            boolean sessionStopped = manager.stopSession(id);
            boolean runtimeStopped = PythonRuntimeManager.getInstance().requestStop(id);
            JSONObject o = new JSONObject();
            o.put("ok", sessionStopped || runtimeStopped);
            o.put("action", "stop");
            o.put("task_id", id);
            o.put("sessionStopped", sessionStopped);
            o.put("runtimeStopRequested", runtimeStopped);
            if (!sessionStopped && !runtimeStopped) o.put("error", "任务不存在或已结束: " + id);
            return o;
        }
        if ("list".equals(action)) {
            List<SessionSnapshot> snapshots = manager.listSessions();
            JSONArray arr = new JSONArray();
            for (SessionSnapshot snapshot : snapshots) arr.put(sessionJson(snapshot));
            JSONObject o = new JSONObject();
            o.put("ok", true);
            o.put("action", "list");
            o.put("sessions", arr);
            o.put("count", arr.length());
            return o;
        }
        if ("status".equals(action)) {
            String id = idOf(a);
            SessionSnapshot snapshot = manager.snapshot(id);
            JSONObject o = new JSONObject();
            o.put("ok", snapshot != null);
            o.put("action", "status");
            o.put("task_id", id);
            if (snapshot != null) o.put("session", sessionJson(snapshot));
            else o.put("error", "没有调试会话: " + id);
            return o;
        }
        throw new AgentTools.ParamException("未知 action: " + action);
    }

    // ── debug_breakpoints ──

    private static JSONObject breakpoints(Context context, JSONObject a) throws Exception {
        DebugSessionManager manager = DebugSessionManager.getInstance();
        String action = AgentTools.requireString(a, "action").trim().toLowerCase(java.util.Locale.ROOT);
        String path = a.optString("path", "").trim();
        JSONObject o = new JSONObject();
        if ("list".equals(action)) {
            o.put("ok", true);
            o.put("action", "list");
            if (path.isEmpty()) {
                JSONObject all = new JSONObject();
                for (Map.Entry<String, List<Integer>> entry : manager.getAllBreakpoints().entrySet()) {
                    all.put(entry.getKey(), new JSONArray(entry.getValue()));
                }
                o.put("breakpoints", all);
            } else {
                o.put("path", path);
                o.put("lines", new JSONArray(manager.getBreakpoints(path)));
            }
            return o;
        }
        if ("clear".equals(action)) {
            manager.clearBreakpoints(path.isEmpty() ? null : path);
            o.put("ok", true);
            o.put("action", "clear");
            if (!path.isEmpty()) o.put("path", path);
            return o;
        }
        if (path.isEmpty()) throw new AgentTools.ParamException("缺少参数: path");
        List<Integer> lines = linesOf(a);
        if ("set".equals(action)) {
            if (lines.isEmpty()) throw new AgentTools.ParamException("缺少参数: line / lines");
            manager.setBreakpoints(path, lines);
            o.put("ok", true);
            o.put("action", "set");
            o.put("path", path);
            o.put("lines", new JSONArray(manager.getBreakpoints(path)));
            return o;
        }
        if ("add".equals(action) || "remove".equals(action)) {
            if (lines.isEmpty()) throw new AgentTools.ParamException("缺少参数: line / lines");
            for (int line : lines) {
                if ("add".equals(action)) manager.addBreakpoint(path, line);
                else manager.removeBreakpoint(path, line);
            }
            o.put("ok", true);
            o.put("action", action);
            o.put("path", path);
            o.put("lines", new JSONArray(manager.getBreakpoints(path)));
            return o;
        }
        throw new AgentTools.ParamException("未知 action: " + action);
    }

    // ── debug_control ──

    private static JSONObject control(Context context, JSONObject a) throws Exception {
        DebugSessionManager manager = DebugSessionManager.getInstance();
        String id = idOf(a);
        String raw = AgentTools.requireString(a, "command").trim();
        String command;
        switch (raw.toLowerCase(java.util.Locale.ROOT)) {
            case "continue":
                command = "continue";
                break;
            case "next":
            case "step_over":
            case "stepover":
                command = "next";
                break;
            case "step_in":
            case "stepinto":
            case "stepinto_":
                command = "stepIn";
                break;
            case "step_in_":
            case "stepin":
                command = "stepIn";
                break;
            case "step_out":
            case "stepout":
                command = "stepOut";
                break;
            case "pause":
                command = "pause";
                break;
            default:
                throw new AgentTools.ParamException("未知 command: " + raw);
        }
        int threadId = a.optInt("thread_id", 0);
        JSONObject response = manager.control(id, command, threadId, 10_000L);
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("task_id", id);
        o.put("command", command);
        o.put("response", response);
        return o;
    }

    // ── debug_state ──

    private static JSONObject state(Context context, JSONObject a) throws Exception {
        DebugSessionManager manager = DebugSessionManager.getInstance();
        String id = idOf(a);
        String kind = a.optString("kind", "session").trim().toLowerCase(java.util.Locale.ROOT);
        JSONObject o = new JSONObject();
        if ("session".equals(kind)) {
            SessionSnapshot snapshot = manager.snapshot(id);
            if (snapshot == null) throw new IllegalStateException("没有调试会话: " + id);
            o.put("ok", true);
            o.put("kind", "session");
            o.put("session", sessionJson(snapshot));
            return o;
        }
        if ("threads".equals(kind)) {
            List<ThreadInfo> threads = manager.fetchThreads(id, 5_000L);
            JSONArray arr = new JSONArray();
            for (ThreadInfo t : threads) {
                arr.put(new JSONObject().put("id", t.getId()).put("name", t.getName()));
            }
            o.put("ok", true);
            o.put("kind", "threads");
            o.put("threads", arr);
            return o;
        }
        if ("stack".equals(kind)) {
            List<StackFrame> frames = manager.fetchStackFrames(id, a.optInt("thread_id", 0), 5_000L);
            JSONArray arr = new JSONArray();
            for (StackFrame f : frames) {
                JSONObject frame = new JSONObject();
                frame.put("id", f.getId());
                frame.put("name", f.getName());
                frame.put("line", f.getLine());
                if (f.getSourcePath() != null) frame.put("sourcePath", f.getSourcePath());
                arr.put(frame);
            }
            o.put("ok", true);
            o.put("kind", "stack");
            o.put("frames", arr);
            return o;
        }
        if ("variables".equals(kind)) {
            int frameId = a.optInt("frame_id", 0);
            if (frameId <= 0) throw new AgentTools.ParamException("缺少参数: frame_id");
            List<Variable> vars = manager.fetchVariables(id, frameId, 5_000L);
            JSONArray arr = new JSONArray();
            for (Variable v : vars) {
                JSONObject item = new JSONObject();
                item.put("name", v.getName());
                item.put("value", v.getValue());
                if (v.getType() != null) item.put("type", v.getType());
                item.put("variablesReference", v.getVariablesReference());
                arr.put(item);
            }
            o.put("ok", true);
            o.put("kind", "variables");
            o.put("frame_id", frameId);
            o.put("variables", arr);
            return o;
        }
        if ("evaluate".equals(kind)) {
            String expression = AgentTools.requireString(a, "expression");
            int frameId = a.optInt("frame_id", 0);
            String result = manager.evaluate(id, expression, frameId > 0 ? Integer.valueOf(frameId) : null, 5_000L);
            o.put("ok", true);
            o.put("kind", "evaluate");
            o.put("expression", expression);
            o.put("result", result);
            return o;
        }
        throw new AgentTools.ParamException("未知 kind: " + kind);
    }

    // ── helpers ──

    private static String idOf(JSONObject a) throws AgentTools.ParamException {
        String id = a.optString("task_id", "").trim();
        if (id.isEmpty()) id = a.optString("script_id", "").trim();
        if (id.isEmpty()) throw new AgentTools.ParamException("缺少参数: task_id");
        return id;
    }

    private static List<Integer> linesOf(JSONObject a) {
        List<Integer> lines = new ArrayList<>();
        if (a.has("lines")) {
            JSONArray arr = a.optJSONArray("lines");
            if (arr != null) {
                for (int i = 0; i < arr.length(); i++) {
                    int line = arr.optInt(i, 0);
                    if (line > 0) lines.add(line);
                }
            }
        }
        int line = a.optInt("line", 0);
        if (line > 0 && !lines.contains(line)) lines.add(line);
        return lines;
    }

    private static JSONObject sessionJson(SessionSnapshot s) throws Exception {
        JSONObject o = new JSONObject();
        o.put("taskId", s.getTaskId());
        o.put("filePath", s.getFilePath());
        o.put("state", s.getState());
        o.put("port", s.getPort());
        o.put("threadId", s.getThreadId());
        if (s.getLastError() != null) o.put("lastError", s.getLastError());
        return o;
    }
}
