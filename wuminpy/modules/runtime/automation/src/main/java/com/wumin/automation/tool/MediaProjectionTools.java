package com.wumin.automation.tool;

import org.json.JSONObject;

import com.wumin.core.MediaProjectionBridge;
import com.wumin.core.ServiceRegistry;

import android.content.Context;

/**
 * 可选 MediaProjection 整屏截图/录屏通道的 MCP 工具。
 *
 * <p>只负责会话控制（授权/状态/停止/录屏/恢复截图）；整屏截图走 screen_capture 的
 * {@code source="mediaprojection"}。录制任务由 MediaProjectionSession 在真实控制点
 * 登记/上报（事件驱动），本工具不维护第二份任务状态。</p>
 */
final class MediaProjectionTools {

    private MediaProjectionTools() {
    }

    private static MediaProjectionBridge bridge() {
        MediaProjectionBridge bridge = ServiceRegistry.INSTANCE.getOrNull(MediaProjectionBridge.class);
        if (bridge == null) {
            throw new IllegalStateException("当前构建不提供 MediaProjection 通道（只有宿主 App 提供）");
        }
        return bridge;
    }

    private static JSONObject parse(String raw) throws Exception {
        return new JSONObject(raw == null || raw.isEmpty() ? "{}" : raw);
    }

    static void install() {
        AgentToolRegistry.register(new AgentTool() {
            @Override public String name() {
                return "media_projection";
            }

            @Override public JSONObject schema() throws Exception {
                return AgentTools.tool("media_projection",
                        "可选的 MediaProjection 整屏截图/录屏通道（不依赖无障碍或 Shizuku）。"
                                + "action=status 查状态；request 通过 MainActivity 弹出系统录屏授权"
                                + "（用户需在手机弹窗点“立即开始”）；授权后 screen_capture 可传 "
                                + "source=\"mediaprojection\" 或 auto 自动使用；"
                                + "record_start/record_stop 用 MediaRecorder 录制 MP4 到 "
                                + "/sdcard/Download/DSH-Go/recordings/；"
                                + "restore_capture 在录制后恢复截图输出（output_mode=capture_unavailable 时）；"
                                + "stop 关闭投屏会话。MediaProjection 授权每次会话有效，进程重启后需重新 request。",
                        new String[]{"action"},
                        new AgentTools.P()
                                .add("action", "string",
                                        "status|request|stop|record_start|record_stop|restore_capture")
                                .add("name", "string", "录屏文件名（record_start 可选，自动加 .mp4；同名自动编号不覆盖）")
                                .add("bitrate", "integer", "录屏码率 bps（record_start，默认 6000000）")
                                .json());
            }

            @Override public JSONObject execute(Context context, JSONObject a) throws Exception {
                String action = a.optString("action", "").trim();
                if (action.isEmpty()) {
                    JSONObject out = new JSONObject();
                    out.put("ok", false);
                    out.put("error", "缺少 action：支持 status/request/stop/record_start/record_stop/restore_capture");
                    return out;
                }
                MediaProjectionBridge bridge = bridge();
                JSONObject out;
                switch (action) {
                    case "status":
                        out = parse(bridge.status(context));
                        break;
                    case "request": {
                        boolean started = bridge.requestPermission(context);
                        out = new JSONObject();
                        out.put("ok", started);
                        out.put("requested", started);
                        if (started) {
                            out.put("message", "已发起系统录屏授权：请在手机弹窗点“立即开始”，"
                                    + "随后用 media_projection action=status 查询 active");
                        } else {
                            out.put("error", "无法发起 MediaProjection 授权请求");
                        }
                        break;
                    }
                    case "stop":
                        out = parse(bridge.stop(context));
                        break;
                    case "restore_capture":
                        out = parse(bridge.restoreCapture(context));
                        break;
                    case "record_start": {
                        JSONObject options = new JSONObject();
                        options.put("name", a.optString("name", ""));
                        if (a.has("bitrate")) options.put("bitrate", a.optInt("bitrate", 6_000_000));
                        out = parse(bridge.startRecording(context, options.toString()));
                        break;
                    }
                    case "record_stop":
                        out = parse(bridge.stopRecording(context, "{}"));
                        break;
                    default:
                        out = new JSONObject();
                        out.put("ok", false);
                        out.put("error", "未知 action: " + action
                                + "（支持 status/request/stop/record_start/record_stop/restore_capture）");
                        break;
                }
                try {
                    AgentAudit.record("media_projection_" + action,
                            out.optString("path", out.optString("error", "")));
                } catch (Throwable ignored) {
                }
                return out;
            }
        });
    }
}
