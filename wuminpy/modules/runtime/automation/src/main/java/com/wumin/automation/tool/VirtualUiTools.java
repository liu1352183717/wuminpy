package com.wumin.automation.tool;

import android.content.Context;

import com.wumin.core.ServiceRegistry;
import com.wumin.core.VirtualUiDebug;

import org.json.JSONObject;

/**
 * 虚拟屏 Python UI 调试工具（宿主 App 独有）：通过 core-api 契约调用 app 模块实现。
 * 独立 APK 模板没有注册实现，调用会明确报「当前构建不提供虚拟屏调试」。
 */
final class VirtualUiTools {

    private VirtualUiTools() {
    }

    private interface Props {
        JSONObject build() throws Exception;
    }

    private interface Action {
        JSONObject run(Context context, VirtualUiDebug api, JSONObject a) throws Exception;
    }

    private static void register(String name, String description, String[] required,
                                 Props props, Action action) {
        AgentToolRegistry.register(new AgentTool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public JSONObject schema() throws Exception {
                return AgentTools.tool(name, description, required, props.build());
            }

            @Override
            public JSONObject execute(Context context, JSONObject a) throws Exception {
                VirtualUiDebug api = ServiceRegistry.INSTANCE.getOrNull(VirtualUiDebug.class);
                if (api == null || !api.isSupported(context)) {
                    throw new IllegalStateException("当前构建不提供虚拟屏调试（只有宿主 App 有，独立 APK 模板没有）");
                }
                return action.run(context, api, a);
            }
        });
    }

    /**
     * 返回完整信封（含 ok:false / error / 诊断字段）。McpProtocol.toContent 会按
     * 顶层 ok 置 isError，所以预期失败（找不到 View、没有会话、启动失败…）不再抛成 -32603。
     */
    private static JSONObject parseEnvelope(String raw) throws Exception {
        if (raw == null) {
            throw new IllegalStateException("虚拟屏没有返回内容");
        }
        return new JSONObject(raw);
    }

    static void install() {
        register("vdisplay_run",
                "在宿主 App 里运行/重启一个 .ui.py 界面脚本，有两种宿主模式（参数 mode）："
                        + "float（默认，推荐交互调试）= 对话框主题的真实悬浮 Activity，可拖动/缩放，"
                        + "原生弹窗/输入法/权限/Activity API 都可用，悬浮在编辑器上方；"
                        + "virtual = 应用内虚拟屏 Presentation + 系统悬浮预览，默认 1080x1920@420，"
                        + "可用 width/height/dpi 自定义（如 width=720,height=1280,dpi=320）；"
                        + "截图来自虚拟屏帧读取（ImageReader），不再依赖预览窗口是否显示。"
                        + "脚本里照常写 App(...).run()；等界面就绪后用 vdisplay_tree 观察、"
                        + "vdisplay_click / vdisplay_action 操作。返回 session（mode/scriptPath/requestId/lastError 等）。",
                new String[]{"path"},
                () -> new AgentTools.P()
                        .add("path", "string", "脚本绝对路径，例如 /sdcard/PYScripts/demo.ui.py")
                        .add("debug", "boolean", "调试模式，默认 false")
                        .add("mode", "string", "宿主模式：float（默认，悬浮 Activity）| virtual（虚拟屏）")
                        .add("width", "integer", "仅 virtual：虚拟屏宽（320-2048），默认 1080")
                        .add("height", "integer", "仅 virtual：虚拟屏高（320-4096），默认 1920")
                        .add("dpi", "integer", "仅 virtual：虚拟屏 DPI（120-640），默认 420")
                        .json(),
                (c, api, a) -> parseEnvelope(api.start(c,
                        AgentTools.requireString(a, "path"), a.optBoolean("debug", false),
                        a.optString("mode", "float"), a.optInt("width", 0), a.optInt("height", 0),
                        a.optInt("dpi", 0))));

        register("vdisplay_stop",
                "停止当前 UI 调试会话（悬浮 Activity 或虚拟屏）并关闭窗口/预览。",
                new String[]{},
                () -> new AgentTools.P().json(),
                (c, api, a) -> parseEnvelope(api.stop(c)));

        register("vdisplay_status",
                "查看 UI 调试会话状态：mode(float/virtual)/running/scriptPath/requestId/displayId/size/"
                        + "window/previewShowing/previewFrames/lastError。未启动时 reachable=false 表示调试服务没在运行（正常）。",
                new String[]{},
                () -> new AgentTools.P().json(),
                (c, api, a) -> parseEnvelope(api.status(c)));

        register("vdisplay_tree",
                "dump 当前宿主里 wumin.ui 的 View 树 JSON（含 text/desc/bounds/clickable/visible/cls/path）。"
                        + "树根 path=0 是宿主内容容器（虚拟屏的 Presentation 容器 / 悬浮 Activity 的 android.R.id.content），"
                        + "0/0 通常是脚本根 View；bounds 是屏幕坐标（可直接给 tap）。"
                        + "寻址：path（0/1/0）、text:<包含文本或描述>（推荐）、id:<资源名>（wumin.ui 多为生成 id，常不可用）。",
                new String[]{},
                () -> new AgentTools.P()
                        .add("maxDepth", "integer", "最大层数，默认 14")
                        .json(),
                (c, api, a) -> parseEnvelope(api.command(c, "tree " + a.optInt("maxDepth", 14))));

        register("vdisplay_click",
                "对虚拟屏里的控件执行 performClick()。target 可以是 path（如 0/0/1/2）、text:<文本片段>、"
                        + "id:<资源名>。点击后 Python 事件异步处理，稍等再 vdisplay_tree / vdisplay_status 查看变化。",
                new String[]{"target"},
                () -> new AgentTools.P()
                        .add("target", "string", "控件寻址：0/1/0 或 text:登录 或 id:btn_x")
                        .json(),
                (c, api, a) -> parseEnvelope(api.command(c,
                        "click " + AgentTools.requireString(a, "target"))));

        register("vdisplay_capture",
                "抓取当前 UI 画面保存为 PNG，返回绝对路径（可用现有图片/视觉工具读取）。"
                        + "virtual 模式读虚拟屏自己的 ImageReader 帧（无窗口也能截图）；float 模式画悬浮 Activity 窗口（decorView.draw）。"
                        + "PNG 压缩在调试 socket 线程执行，不占主线程。",
                new String[]{},
                () -> new AgentTools.P().json(),
                (c, api, a) -> parseEnvelope(api.command(c, "capture")));

        register("vdisplay_action",
                "执行一条虚拟屏调试命令（高级/通用入口）。可用命令："
                        + "tree [depth]、text <target>、click <target>、tap <x> <y>（View 树 bounds 的屏幕坐标，真实 DOWN/UP 触摸）、"
                        + "settext <target> <text>、resize <target> <w> <h>、capture、back（触发 on_back/路由返回）、"
                        + "logs [n]、status、help。"
                        + "例：{\"command\":\"tap 540 800\"}、{\"command\":\"settext text:输入框 你好\"}、{\"command\":\"back\"}。",
                new String[]{"command"},
                () -> new AgentTools.P()
                        .add("command", "string", "一条调试命令，不含换行")
                        .json(),
                (c, api, a) -> parseEnvelope(api.command(c,
                        AgentTools.requireString(a, "command"))));
    }
}
