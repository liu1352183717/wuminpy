package com.wumin.automation.tool;

import android.content.Context;

import org.json.JSONObject;

/** B 阶段收尾：日志 / 插件 / 组件 / 文件 / 网络 / 事件 / 触发器 / 录制类工具。 */
final class RemainingTools {
    private RemainingTools() {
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
        register("logs_clear", "清空 App 日志（crash 日志默认保留）。", new String[]{},
                () -> (new AgentTools.P().add("kind", "string", "all / script / plugin / system，默认 all").json()),
                (context, a) -> {
                    return AgentTasksLogs.logsClear(a.optString("kind", "all"));
                });
    register("logs_read", "读取 App 日志，可按分类/时间/关键字筛选。", new String[]{},
        () -> (new AgentTools.P().add("kind", "string", "app / plugin / script / crash，默认 app")
        .add("n", "integer", "条数，默认 100")
        .add("since_ms", "integer", "只取该时间之后的日志")
        .add("tag", "string", "标签包含该字符串")
        .add("error_only", "boolean", "只看错误").json()),
        (context, a) -> {
        return AgentTasksLogs.logs(a);
        });
    register("logs_wait", "等待 App 日志出现匹配条目（长轮询）：支持 kind/tag/text/error_only/since_ms；默认从调用时刻开始等新日志。", new String[]{},
        () -> (new AgentTools.P().add("kind", "string", "app / plugin / script / crash，默认 app")
        .add("text", "string", "文本包含（不区分大小写）")
        .add("tag", "string", "标签包含该字符串")
        .add("error_only", "boolean", "只看错误")
        .add("since_ms", "integer", "起始时间戳；不传则从调用时刻开始")
        .add("timeout_ms", "integer", "超时毫秒，默认 5000，最大 60000")
        .add("interval_ms", "integer", "轮询间隔毫秒，默认 150")
        .add("limit", "integer", "最多返回条数，默认 20").json()),
        (context, a) -> {
        return AgentTasksLogs.logsWait(a);
        });
        register("plugins_list", "列出插件与状态。", new String[]{},
                () -> (new AgentTools.P().json()),
                (context, a) -> {
                    return AgentTasksPlugins.plugins();
                });
        register("plugin_toggle", "启用/停用插件。", new String[]{"id"},
                () -> (new AgentTools.P().add("id", "string", "插件 id")
                        .add("activate", "boolean", "true 启用").json()),
                (context, a) -> {
                    return AgentTasksPlugins.pluginToggle(AgentTools.requireString(a, "id"), a.optBoolean("activate", true));
                });
        register("components_list", "列出可下载组件及状态。", new String[]{},
                () -> (new AgentTools.P().json()),
                (context, a) -> {
                    return AgentTasksComponent.components(context);
                });
        register("component_remove", "删除已安装组件（共享目录组件会按清单文件清理）。", new String[]{"id"},
                () -> (new AgentTools.P().add("id", "string", "组件 id").json()),
                (context, a) -> {
                    return AgentTasksComponent.componentRemove(context, AgentTools.requireString(a, "id"));
                });
        register("component_install", "下载安装组件。默认异步返回 jobId；wait_ms>0 时同步等待。", new String[]{"id"},
                () -> (new AgentTools.P().add("id", "string", "组件 id")
                        .add("wait_ms", "integer", "同步等待毫秒，默认 0（异步）").json()),
                (context, a) -> {
                    return AgentTasksComponent.componentInstall(context, AgentTools.requireString(a, "id"), a.optLong("wait_ms", 0));
                });
        register("files_list", "列出目录内容（默认最多 200 项，目录优先）。", new String[]{"path"},
                () -> (new AgentTools.P().add("path", "string", "目录路径")
                        .add("limit", "integer", "最多返回多少项，默认 200").json()),
                (context, a) -> {
                    return AgentTasksFiles.filesList(context, AgentTools.requireString(a, "path"), a.optInt("limit", 200));
                });
        register("file_read", "读取文本文件。", new String[]{"path"},
                () -> (new AgentTools.P().add("path", "string", "文件路径")
                        .add("max_bytes", "integer", "最多读多少字节，默认 200000").json()),
                (context, a) -> {
                    return AgentTasksFiles.fileRead(context, AgentTools.requireString(a, "path"), a.optInt("max_bytes", 200000));
                });
        register("file_write", "写入文本文件（仅 /sdcard）。", new String[]{"path", "content"},
                () -> (new AgentTools.P().add("path", "string", "文件路径")
                        .add("content", "string", "内容")
                        .add("append", "boolean", "是否追加，默认 false").json()),
                (context, a) -> {
                    return AgentTasksFiles.fileWrite(context, AgentTools.requireString(a, "path"), AgentTools.requireString(a, "content"),
                    a.optBoolean("append", false));
                });
        register("http_fetch", "发起 HTTP 请求并返回文本（限时限量）。", new String[]{"url"},
                () -> (new AgentTools.P().add("url", "string", "完整 URL")
                        .add("method", "string", "GET/POST，默认 GET")
                        .add("body", "string", "请求体")
                        .add("headers", "object", "附加请求头（键值对）")
                        .add("timeout_ms", "integer", "超时毫秒，默认 15000")
                        .add("max_bytes", "integer", "最多返回字节，默认 200000").json()),
                (context, a) -> {
                    return AgentTools.httpFetch(a);
                });
        register("download", "下载 URL 到手机文件（二进制安全，默认存 /sdcard/Download/DSH-Go/downloads）。", new String[]{"url"},
                () -> (new AgentTools.P().add("url", "string", "完整 URL")
                        .add("path", "string", "保存路径，省略则自动命名")
                        .add("max_bytes", "integer", "大小上限，默认 50MB，最大 200MB")
                        .add("timeout_ms", "integer", "超时毫秒，默认 30000").json()),
                (context, a) -> {
                    return AgentTasksIo.download(context, a);
                });
        register("clipboard", "读写剪贴板文本。action=get 读取，set 写入。", new String[]{},
                () -> (new AgentTools.P().add("action", "string", "get（默认）/ set")
                        .add("text", "string", "set 时要写入的文字").json()),
                (context, a) -> {
                    return AgentTasksIo.clipboard(context, a);
                });
        register("notify", "发一条系统通知（任务完成提醒）。", new String[]{"title", "text"},
                () -> (new AgentTools.P().add("title", "string", "通知标题")
                        .add("text", "string", "通知正文").json()),
                (context, a) -> {
                    return AgentTasksIo.notifyUser(context, a);
                });
        register("apps_list", "列出可启动的应用（名称 + 包名），可按关键字过滤。", new String[]{},
                () -> (new AgentTools.P().add("query", "string", "名称/包名关键字，可省略")
                        .add("limit", "integer", "最多返回几个，默认 100").json()),
                (context, a) -> {
                    return AgentTasksSystem.appsList(context, a);
                });
        register("events_recent", "读取最近事件（屏幕/充电/网络/通知/前台应用/触发器）。", new String[]{},
                () -> (new AgentTools.P().add("limit", "integer", "最多返回几条，默认 30")
                        .add("type", "string", "只看该类型，如 screen_on / charging / notification").json()),
                (context, a) -> {
                    return AgentTools.eventsRecent(a);
                });
        register("events_wait", "等待下一个事件（阻塞到超时）。", new String[]{},
                () -> (new AgentTools.P().add("type", "string", "事件类型；省略表示任意事件")
                        .add("timeout_ms", "integer", "超时毫秒，默认 5000，最大 30000")
                        .add("since_seq", "integer", "只返回该序号之后的事件；省略则返回最近一条").json()),
                (context, a) -> {
                    return AgentTools.eventsWait(a);
                });
        register("events_emit", "手动发一个事件（调试/自测用）。", new String[]{"type"},
                () -> (new AgentTools.P().add("type", "string", "事件类型")
                        .add("data", "object", "附加数据").json()),
                (context, a) -> {
                    return AgentTools.eventsEmit(a);
                });
        register("events_status", "事件与触发器状态：通知监听授权、启用触发器数量。", new String[]{},
                () -> (new AgentTools.P().json()),
                (context, a) -> {
                    return AgentTasksSystem.eventsStatus(context);
                });
        register("trigger_list", "列出定时/事件触发器。", new String[]{},
                () -> (new AgentTools.P().json()),
                (context, a) -> {
                    return AgentTasksTrigger.triggerList(context);
                });
        register("trigger_add", "新增或更新触发器：interval(秒)/daily(HH:MM,HH:MM)/event(事件名)。", new String[]{"script", "type", "value"},
                () -> (new AgentTools.P().add("script", "string", "脚本绝对路径")
                        .add("type", "string", "interval / daily / event")
                        .add("value", "string", "秒数、时间列表或事件名")
                        .add("id", "string", "触发器 id，省略自动生成")
                        .add("enabled", "boolean", "是否启用，默认 true")
                        .add("event_filter", "string", "事件内容需包含的字符串（可选）").json()),
                (context, a) -> {
                    return AgentTasksTrigger.triggerAdd(context, a);
                });
        register("trigger_remove", "删除触发器。", new String[]{"id"},
                () -> (new AgentTools.P().add("id", "string", "触发器 id").json()),
                (context, a) -> {
                    return AgentTasksTrigger.triggerRemove(context, AgentTools.requireString(a, "id"));
                });
        register("trigger_clear", "清空所有触发器。", new String[]{},
                () -> (new AgentTools.P().json()),
                (context, a) -> {
                    return AgentTasksTrigger.triggerClear(context);
                });
        register("trigger_run", "立即执行一次触发器（不影响下次计划）。", new String[]{"id"},
                () -> (new AgentTools.P().add("id", "string", "触发器 id").json()),
                (context, a) -> {
                    return AgentTasksTrigger.triggerRun(context, AgentTools.requireString(a, "id"));
                });
        register("record_start", "开始录制操作（点击/输入/滚动），停止时生成脚本。", new String[]{},
                () -> (new AgentTools.P().add("name", "string", "录制名，省略自动生成").json()),
                (context, a) -> {
                    return AgentTasksRecord.recordStart(context, a.optString("name", ""));
                });
        register("record_stop", "停止录制并生成 /sdcard/PYScripts/<name>.py。", new String[]{},
                () -> (new AgentTools.P().json()),
                (context, a) -> {
                    return AgentTasksRecord.recordStop(context);
                });
        register("record_status", "录制状态：是否在录、已录步数、文件路径。", new String[]{},
                () -> (new AgentTools.P().json()),
                (context, a) -> {
                    return AgentTasksRecord.recordStatus();
                });
        register("record_floaty", "显示/关闭悬浮录制按钮（点按开始或停止录制）。", new String[]{"enabled"},
                () -> (new AgentTools.P().add("enabled", "boolean", "true 显示，false 关闭").json()),
                (context, a) -> {
                    return AgentTasksRecord.recordFloaty(context, a.optBoolean("enabled", true));
                });
    }
}
