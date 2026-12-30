package com.wumin.automation.tool;

import org.json.JSONObject;

import com.wumin.core.AppServices;
import com.wumin.core.debug.AppDebug;

import android.content.Context;
import android.os.SystemClock;

/**
 * 主 App 进程内调试桥的 MCP 工具。
 *
 * <p>只转发到 {@link AppDebug} 契约；具体页面/业务能力由 app 模块实现或通过
 * DebugStateProvider / DebugActionProvider 注册，本文件不引用具体界面类。</p>
 */
final class AppDebugTools {
    private AppDebugTools() {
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
                if (!AgentServer.isAgentDebugEnabled(context) && !allowedWhenDisabled(name)) {
                    return disabled();
                }
                return action.run(context, args);
            }
        });
    }

    /** 关闭代理调试后仍允许的收尾操作：查询与停止正在进行的通用树录制。 */
    private static boolean allowedWhenDisabled(String name) {
        return "app_record_stop".equals(name) || "app_record_status".equals(name);
    }

    private static JSONObject disabled() throws Exception {
        JSONObject o = new JSONObject();
        o.put("ok", false);
        o.put("error", "代理调试工具已关闭：请在 App 的 AI工具 → MCP 页面打开“代理调试工具”");
        return o;
    }

    private static AppDebug api(Context context) {
        AppDebug api = AppServices.find(AppDebug.class);
        if (api == null || !api.isSupported(context)) {
            throw new IllegalStateException("当前构建不提供主 App 进程内调试桥");
        }
        return api;
    }

    private static JSONObject parse(String raw) throws Exception {
        return new JSONObject(raw == null || raw.isEmpty() ? "{}" : raw);
    }

    private static JSONObject callProvider(Context context, String action, JSONObject args) throws Exception {
        JSONObject payload = new JSONObject();
        payload.put("action", action);
        payload.put("args", args == null ? new JSONObject() : args);
        return parse(api(context).callAction(context, payload.toString()));
    }

    static void install() {
        try {
            register("app_state",
                "读取主 App 的进程内状态聚合：app/activity/config/permissions/mcp，以及已注册的 "
                        + "DebugStateProvider 状态片段。不需要无障碍服务。",
                new String[]{},
                new AgentTools.P()
                        .add("sections", "array", "可选：只返回指定 section，如 [\"app\",\"config\"]"),
                (c, a) -> parse(api(c).state(c, a.toString())));

        register("app_ui_tree",
                "读取当前主 App Activity 的进程内 View 树（android.view.View 层级），包含 resource-id、"
                        + "text、hint、desc、class、bounds、checked/enabled/clickable/visible 等；"
                        + "不依赖无障碍服务，新增标准界面自动可见。非标准节点带 meta：WebView 的 "
                        + "url/title/progress，Compose 根节点的语义节点列表（node_id/text/desc/test_tag/"
                        + "role/checked/bounds 等）。",
                new String[]{},
                new AgentTools.P()
                        .add("max_depth", "integer", "最大深度，默认 12")
                        .add("max_nodes", "integer", "最多节点数，默认 600")
                        .add("include_invisible", "boolean", "是否包含不可见节点，默认 false"),
                (c, a) -> parse(api(c).tree(c, a.toString())));

        register("app_ui_action",
                "对当前主 App 的 View 执行通用动作：click / long_click / set_text / clear_text / "
                        + "scroll / tap / swipe / back。选择器支持 id、text、desc、class、path，可用 index 和 contains；"
                        + "不可点击的文本节点会自动尝试可点击祖先/子节点（例如抽屉行）。"
                        + "tap/swipe 用窗口坐标 x,y(,x2,y2,duration_ms) 派发真实触摸事件，可操作 Compose/自绘等"
                        + "View 树不可见的区域（配合 app_screenshot）。",
                new String[]{"action"},
                new AgentTools.P()
                        .add("action", "string", "click|long_click|set_text|clear_text|scroll|tap|swipe|back")
                        .add("id", "string", "resource-id 或 entry 名，如 tv_title / sw_item")
                        .add("text", "string", "控件文本")
                        .add("desc", "string", "contentDescription")
                        .add("class", "string", "类名全称或简单名，如 TextView / MaterialSwitch")
                        .add("path", "string", "app_ui_tree 返回的 path，如 0/1/0")
                        .add("index", "integer", "多个匹配时的序号，默认 0")
                        .add("contains", "boolean", "text/desc 是否包含匹配，默认 false（精确）")
                        .add("value", "string", "set_text 的目标文本")
                        .add("direction", "string", "scroll 方向：up/down/left/right，默认 down")
                        .add("amount", "integer", "scroll 像素量，默认 600")
                        .add("x", "integer", "tap/swipe 起点 x（窗口坐标）")
                        .add("y", "integer", "tap/swipe 起点 y（窗口坐标）")
                        .add("x2", "integer", "swipe 终点 x")
                        .add("y2", "integer", "swipe 终点 y")
                        .add("duration_ms", "integer", "swipe 时长毫秒，50-1500，默认 250")
                        .add("timeout_ms", "integer", "保留参数，默认 0"),
                (c, a) -> parse(api(c).action(c, a.toString())));

        register("app_action",
                "执行注册到主 App 的语义动作（DebugActionProvider）。当前内置："
                        + "accessibility.set/toggle（args.enabled，有 WRITE_SECURE_SETTINGS 或 Shizuku 时静默开关无障碍）；"
                        + "webview.eval（args.js，在可见 WebView 上执行 JS）；"
                        + "compose.click/long_click/set_text（args.node_id/text/desc/test_tag/value，按 Compose 语义节点"
                        + "操作，无 OnClick 时回退节点 bounds 触摸）。其它模块可注册新动作而无需新增 MCP 工具。",
                new String[]{"action"},
                new AgentTools.P()
                        .add("action", "string", "语义动作名，如 accessibility.set")
                        .add("args", "object", "动作参数，如 {\"enabled\": true}"),
                (c, a) -> {
                    JSONObject payload = new JSONObject();
                    payload.put("action", a.optString("action", ""));
                    JSONObject nested = a.optJSONObject("args");
                    payload.put("args", nested == null ? new JSONObject() : nested);
                    AgentAudit.record("app_action", payload.optString("action", ""));
                    return parse(api(c).callAction(c, payload.toString()));
                });

        register("app_screenshot",
                "截取当前主 App Activity 窗口（优先 PixelCopy，失败回退 decorView.draw），"
                        + "不依赖无障碍且支持 Android 8+；返回 PNG 路径、宽高和来源，"
                        + "as_image=true 附带 base64。整屏/其它应用截图仍用 screen_capture 或 shizuku_exec。",
                new String[]{},
                new AgentTools.P()
                        .add("name", "string", "可选文件名（会自动加 .png）")
                        .add("scale", "number", "缩放比例 0.1-1，默认 1")
                        .add("as_image", "boolean", "是否返回 base64 图像，默认 false"),
                (c, a) -> parse(api(c).screenshot(c, a.toString())));

        register("app_events",
                "读取主 App Activity 生命周期事件（created/started/resumed/paused/stopped/destroyed），"
                        + "支持 since_seq 增量拉取与 wait_ms 长轮询（有新事件立即返回）。",
                new String[]{},
                new AgentTools.P()
                        .add("since_seq", "integer", "只返回 seq 大于该值的事件；首次可传 0")
                        .add("wait_ms", "integer", "没有事件时最多等待毫秒，0-30000，默认 0")
                        .add("limit", "integer", "最多返回条数，默认 100，最大 200")
                        .add("types", "array", "可选事件类型过滤，如 [\"resumed\",\"paused\"]"),
                (c, a) -> parse(api(c).events(c, a.toString())));

        register("app_wait_for",
                "等待主 App 满足条件后返回（减少轮询）：可等控件按 text/desc/id/class 出现或消失（gone=true），"
                        + "等 Activity 切换（activity，支持简单类名），或等 app_state 里的字段"
                        + "（state 用点路径，如 permissions.accessibilityConnected，可配 equals；不配 equals 时等待真值）。"
                        + "多个条件同时给出时需全部满足；超时返回 ok:false, timeout:true, last 诊断。",
                new String[]{},
                new AgentTools.P()
                        .add("text", "string", "等待出现的控件文本")
                        .add("desc", "string", "等待出现的 contentDescription")
                        .add("id", "string", "等待出现的 resource-id entry 名")
                        .add("class", "string", "等待出现的控件类名（全称或简单名）")
                        .add("activity", "string", "等待当前 Activity 类名匹配")
                        .add("state", "string", "app_state 中的点路径，如 permissions.accessibilityConnected")
                        .add("equals", "string", "state 字段期望值（字符串比较，如 true / 1）")
                        .add("contains", "boolean", "text/desc/activity 是否包含匹配，默认 false")
                        .add("gone", "boolean", "true 表示等待控件/Activity 消失，默认 false")
                        .add("timeout_ms", "integer", "超时毫秒，默认 5000，最大 60000")
                        .add("interval_ms", "integer", "轮询间隔毫秒，默认 150"),
                (c, a) -> waitFor(c, a));

        register("app_record_start",
                "开始基于通用树录制主 App 操作（不依赖无障碍）：会记录 MCP 的 app_ui_action/app_action 调用，"
                        + "以及用户在主 App 窗口里的真实点击、长按、滑动和返回键。"
                        + "录制文件为 /sdcard/PYScripts/recordings/<name>.app.jsonl，"
                        + "用 app_record_stop 停止、app_replay 回放。跨 App 录制仍用 record_start（无障碍）。",
                new String[]{},
                new AgentTools.P()
                        .add("name", "string", "录制名称（可选，默认 app_record_月日_时分）"),
                (c, a) -> {
                    JSONObject args = new JSONObject();
                    args.put("name", a.optString("name", ""));
                    JSONObject out = callProvider(c, "record.start", args);
                    AgentAudit.record("app_record_start", out.optString("path", ""));
                    return out;
                });

        register("app_record_stop",
                "停止通用树录制并返回 JSONL 路径与步数；生成的步骤可用 app_replay 回放。",
                new String[]{},
                new AgentTools.P(),
                (c, a) -> {
                    JSONObject out = callProvider(c, "record.stop", new JSONObject());
                    AgentAudit.record("app_record_stop", out.optString("path", ""));
                    return out;
                });

        register("app_record_status",
                "查看通用树录制/回放状态：是否在录制、是否在回放、名称、路径、已录步数。",
                new String[]{},
                new AgentTools.P(),
                (c, a) -> callProvider(c, "record.status", new JSONObject()));

        register("app_replay",
                "按通用树录制文件（app_record_start/stop 生成的 .app.jsonl）顺序回放："
                        + "UI 动作走 app_ui_action，语义动作走 app_action，真实触摸优先用通用树选择器"
                        + "（含 Compose 语义节点）匹配，失败回退坐标 tap/long_click/swipe。"
                        + "默认按录制时间间隔回放（可用 delay_ms 固定间隔或 speed 加速）；失败默认停在出错步骤并返回诊断。",
                new String[]{"path"},
                new AgentTools.P()
                        .add("path", "string", "录制文件绝对路径或 recordings 下的文件名（可省略 .app.jsonl）")
                        .add("speed", "number", "回放速度倍率 0.1-10，默认 1")
                        .add("delay_ms", "integer", "固定步骤间隔毫秒（覆盖录制时间间隔）")
                        .add("stop_on_error", "boolean", "某步失败时停止，默认 true")
                        .add("max_results", "integer", "最多返回的步骤结果数，默认 100"),
                (c, a) -> {
                    JSONObject args = new JSONObject();
                    args.put("path", a.optString("path", ""));
                    if (a.has("speed")) args.put("speed", a.optDouble("speed", 1.0));
                    if (a.has("delay_ms")) args.put("delay_ms", a.optLong("delay_ms", 0));
                    if (a.has("stop_on_error")) args.put("stop_on_error", a.optBoolean("stop_on_error", true));
                    if (a.has("max_results")) args.put("max_results", a.optInt("max_results", 100));
                    JSONObject out = callProvider(c, "record.replay", args);
                    AgentAudit.record("app_replay", out.optString("path", "")
                            + " executed=" + out.optInt("executed", 0));
                    return out;
                });
        } catch (Exception e) {
            throw new IllegalStateException("register app debug tools failed", e);
        }
    }

    private static JSONObject waitFor(Context context, JSONObject args) throws Exception {
        String text = args.optString("text", "").trim();
        String desc = args.optString("desc", "").trim();
        String id = args.optString("id", "").trim();
        String cls = args.optString("class", "").trim();
        String activityNeedle = args.optString("activity", "").trim();
        String statePath = args.optString("state", "").trim();
        boolean contains = args.optBoolean("contains", false);
        boolean gone = args.optBoolean("gone", false);
        boolean hasEquals = args.has("equals") && !args.isNull("equals");
        String expected = hasEquals ? args.optString("equals", "") : "";
        long timeout = Math.max(0, Math.min(60_000, args.optLong("timeout_ms", 5000)));
        long interval = Math.max(50, Math.min(2000, args.optLong("interval_ms", 150)));
        boolean viewCriterion = !text.isEmpty() || !desc.isEmpty()
                || !id.isEmpty() || !cls.isEmpty();
        if (!viewCriterion && activityNeedle.isEmpty() && statePath.isEmpty()) {
            return envelope(false, "app_wait_for 至少需要一个条件：text/desc/id/class/activity/state");
        }
        String label = !text.isEmpty() ? "text=" + text
                : (!desc.isEmpty() ? "desc=" + desc
                : (!id.isEmpty() ? "id=" + id
                : (!activityNeedle.isEmpty() ? "activity=" + activityNeedle
                : "state=" + statePath)));
        McpTaskManager.Task task = McpTaskManager.start("ui_wait", label,
                timeout > 0 ? timeout + 1000L : 0L, null);
        long started = SystemClock.elapsedRealtime();
        JSONObject last = new JSONObject();
        try {
        while (true) {
            if (task.isCancelRequested()) {
                JSONObject out = envelope(false, "app_wait_for 已取消");
                out.put("cancelled", true);
                task.stopped("app_wait_for 已取消");
                out.put("task_id", task.id);
                return out;
            }
            boolean all = true;
            JSONObject detail = new JSONObject();
            if (!statePath.isEmpty()) {
                JSONObject state = parse(api(context).state(context, "{}"));
                JSONObject sections = state.optJSONObject("sections");
                Object actual = pathValue(sections != null ? sections : state, statePath);
                boolean match = hasEquals
                        ? String.valueOf(actual).equals(expected)
                        : truthy(actual);
                if (gone) match = !match;
                detail.put("state", actual == null ? JSONObject.NULL : String.valueOf(actual));
                detail.put("state_match", match);
                all &= match;
            }
            if (!activityNeedle.isEmpty() || viewCriterion) {
                if (!activityNeedle.isEmpty()) {
                    JSONObject state = parse(api(context).state(context, "{\"sections\":[\"activity\"]}"));
                    JSONObject sections = state.optJSONObject("sections");
                    JSONObject activity = sections == null ? null : sections.optJSONObject("activity");
                    String current = activity == null ? "" : activity.optString("current", "");
                    boolean match = contains ? current.contains(activityNeedle)
                            : (current.equals(activityNeedle)
                            || current.endsWith("." + activityNeedle));
                    if (gone) match = !match;
                    detail.put("activity", current);
                    detail.put("activity_match", match);
                    all &= match;
                }
                if (viewCriterion) {
                    JSONObject tree = parse(api(context).tree(context,
                            "{\"max_depth\":24,\"max_nodes\":2500}"));
                    boolean found = treeMatches(tree.optJSONObject("root"),
                            text, desc, id, cls, contains);
                    boolean match = gone ? !found : found;
                    detail.put("view_found", found);
                    detail.put("view_match", match);
                    all &= match;
                }
            }
            last = detail;
            long elapsed = SystemClock.elapsedRealtime() - started;
            if (all) {
                JSONObject out = new JSONObject();
                out.put("ok", true);
                out.put("matched", true);
                out.put("elapsed_ms", elapsed);
                out.put("last", detail);
                if (task.isCancelRequested()) continue;
                task.complete("matched");
                out.put("task_id", task.id);
                return out;
            }
            if (elapsed >= timeout) {
                JSONObject out = envelope(false, "app_wait_for 超时");
                out.put("matched", false);
                out.put("timeout", true);
                out.put("elapsed_ms", elapsed);
                out.put("last", last);
                if (task.isCancelling()) continue;
                task.timeout("app_wait_for 超时");
                out.put("task_id", task.id);
                return out;
            }
            Thread.sleep(Math.min(interval, Math.max(1, timeout - elapsed)));
        }
        } catch (Throwable t) {
            task.fail(String.valueOf(t));
            throw t;
        }
    }

    private static JSONObject envelope(boolean ok, String error) throws Exception {
        JSONObject out = new JSONObject();
        out.put("ok", ok);
        if (!ok) out.put("error", error);
        return out;
    }

    private static Object pathValue(JSONObject root, String path) {
        Object current = root;
        for (String part : path.split("\\.")) {
            if (!(current instanceof JSONObject)) return null;
            JSONObject obj = (JSONObject) current;
            if (!obj.has(part)) return null;
            current = obj.opt(part);
        }
        return current == JSONObject.NULL ? null : current;
    }

    private static boolean truthy(Object value) {
        if (value == null || value == JSONObject.NULL) return false;
        if (value instanceof Boolean) return (Boolean) value;
        if (value instanceof Number) return ((Number) value).doubleValue() != 0d;
        if (value instanceof String) {
            String s = ((String) value).trim().toLowerCase(java.util.Locale.ROOT);
            return !s.isEmpty() && !"false".equals(s) && !"0".equals(s) && !"null".equals(s);
        }
        return true;
    }

    private static boolean treeMatches(JSONObject node, String text, String desc,
                                       String id, String cls, boolean contains) {
        if (node == null) return false;
        boolean ok = true;
        if (!id.isEmpty()) {
            String actual = node.optString("id", "");
            ok = !actual.isEmpty() && actual.equalsIgnoreCase(id);
        }
        if (ok && !text.isEmpty()) {
            String actual = node.optString("text", "");
            ok = contains ? actual.contains(text) : actual.equals(text);
        }
        if (ok && !desc.isEmpty()) {
            String actual = node.optString("desc", "");
            ok = contains ? actual.contains(desc) : actual.equals(desc);
        }
        if (ok && !cls.isEmpty()) {
            String actual = node.optString("cls", "");
            if (!actual.equals(cls)) {
                if (cls.indexOf('.') >= 0) {
                    ok = false;
                } else {
                    int dot = Math.max(actual.lastIndexOf('.'), actual.lastIndexOf('$'));
                    String simple = dot >= 0 ? actual.substring(dot + 1) : actual;
                    ok = simple.equals(cls);
                }
            }
        }
        if (ok) return true;
        org.json.JSONArray children = node.optJSONArray("children");
        if (children != null) {
            for (int i = 0; i < children.length(); i++) {
                if (treeMatches(children.optJSONObject(i), text, desc, id, cls, contains)) {
                    return true;
                }
            }
        }
        return false;
    }
}
