package com.wumin.automation.tool;

import android.content.Context;

import com.wumin.automation.AutoRuntime;
import com.wumin.automation.GestureManager;

import org.json.JSONObject;

/** B 阶段第二批：UI 操作与截屏类工具的 schema 与执行入口。 */
final class UiActionTools {
    private UiActionTools() {
    }

    static void install() {
        AgentToolRegistry.register(new AgentTool() {
            @Override public String name() { return "ui_tap"; }

            @Override public JSONObject schema() throws Exception {
                return AgentTools.tool("ui_tap", "点击屏幕坐标。",
                        new String[]{"x", "y"},
                        new AgentTools.P().add("x", "integer", "横坐标")
                                .add("y", "integer", "纵坐标").json());
            }

            @Override public JSONObject execute(Context context, JSONObject a) throws Exception {
                AutoRuntime.performClick(a.getInt("x"), a.getInt("y"));
                return AgentTools.ok("tapped");
            }
        });

        AgentToolRegistry.register(new AgentTool() {
            @Override public String name() { return "ui_longpress"; }

            @Override public JSONObject schema() throws Exception {
                return AgentTools.tool("ui_longpress", "长按屏幕坐标。",
                        new String[]{"x", "y"},
                        new AgentTools.P().add("x", "integer", "横坐标")
                                .add("y", "integer", "纵坐标")
                                .add("ms", "integer", "按住毫秒，默认 600").json());
            }

            @Override public JSONObject execute(Context context, JSONObject a) throws Exception {
                GestureManager.performLongPress(a.getInt("x"), a.getInt("y"), a.optInt("ms", 600), null);
                return AgentTools.ok("long-pressed");
            }
        });

        AgentToolRegistry.register(new AgentTool() {
            @Override public String name() { return "ui_swipe"; }

            @Override public JSONObject schema() throws Exception {
                return AgentTools.tool("ui_swipe", "从一点滑到另一点。",
                        new String[]{"x1", "y1", "x2", "y2"},
                        new AgentTools.P().add("x1", "integer", "起点 x")
                                .add("y1", "integer", "起点 y")
                                .add("x2", "integer", "终点 x")
                                .add("y2", "integer", "终点 y")
                                .add("ms", "integer", "时长毫秒，默认 300").json());
            }

            @Override public JSONObject execute(Context context, JSONObject a) throws Exception {
                AutoRuntime.performSwipe(a.getInt("x1"), a.getInt("y1"), a.getInt("x2"),
                        a.getInt("y2"), a.optInt("ms", 300));
                return AgentTools.ok("swiped");
            }
        });

        AgentToolRegistry.register(new AgentTool() {
            @Override public String name() { return "ui_scroll"; }

            @Override public JSONObject schema() throws Exception {
                return AgentTools.tool("ui_scroll", "滚动屏幕；可指定 until_text 自动滚到文字出现为止。",
                        new String[]{"direction"},
                        new AgentTools.P().add("direction", "string", "up / down / left / right")
                                .add("ms", "integer", "滑动时长，默认 300")
                                .add("until_text", "string", "滚到这段文字出现就停")
                                .add("max_times", "integer", "最多滚几次，默认 5").json());
            }

            @Override public JSONObject execute(Context context, JSONObject a) throws Exception {
                return AgentUiTree.scroll(context, a);
            }
        });

        AgentToolRegistry.register(new AgentTool() {
            @Override public String name() { return "ui_key"; }

            @Override public JSONObject schema() throws Exception {
                return AgentTools.tool("ui_key", "发送系统按键：back / home / recents / notifications / quick_settings。",
                        new String[]{"key"},
                        new AgentTools.P().add("key", "string",
                                "back / home / recents / notifications / quick_settings").json());
            }

            @Override public JSONObject execute(Context context, JSONObject a) throws Exception {
                return AgentTools.key(a.optString("key", "back"));
            }
        });

        AgentToolRegistry.register(new AgentTool() {
            @Override public String name() { return "ui_input"; }

            @Override public JSONObject schema() throws Exception {
                return AgentTools.tool("ui_input", "向输入框写文字：可清空、可提交（回车）。",
                        new String[]{"text"},
                        new AgentTools.P().add("text", "string", "要输入的文字")
                                .add("clear", "boolean", "先清空原内容，默认 false")
                                .add("submit", "boolean", "输入后回车提交，默认 false")
                                .add("node_text", "string", "按该文字找输入框（默认用焦点输入框）").json());
            }

            @Override public JSONObject execute(Context context, JSONObject a) throws Exception {
                return AgentUiTree.input(a);
            }
        });

        AgentToolRegistry.register(new AgentTool() {
            @Override public String name() { return "screen_capture"; }

            @Override public JSONObject schema() throws Exception {
                return AgentTools.tool("screen_capture", "截屏。支持裁剪区域与缩放，as_image=true 直接返回图像内容。",
                        new String[]{},
                        new AgentTools.P().add("name", "string", "可选文件名")
                                .add("region", "string", "裁剪区域 x,y,w,h")
                                .add("scale", "number", "缩放比例 0.1-1，默认 1")
                                .add("source", "string",
                                        "截屏通道：auto（默认，无障碍→MediaProjection→Shizuku）/ "
                                                + "accessibility / mediaprojection / shizuku")
                                .add("as_image", "boolean", "是否直接返回 base64 图像，默认 false").json());
            }

            @Override public JSONObject execute(Context context, JSONObject a) throws Exception {
                return AgentVisionRuntime.capture(a.optString("name", ""), a.optBoolean("as_image", false),
                        a.optString("region", ""), (float) a.optDouble("scale", 1.0),
                        a.optString("format", "png"), a.optString("source", "auto"));
            }
        });
    }
}
