package com.wumin.core;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;

/**
 * 全 App 的通知渠道登记表。
 *
 * <p>所有渠道只在这里定义一次：id、名称、重要性、描述。各 Service 不再各自
 * {@code new NotificationChannel}，一律引用本类常量并调用 {@link #ensureAll(Context)}。</p>
 *
 * <p>为什么要统一：Android 上渠道的重要性/声音一旦创建就<b>不可回改</b>，
 * 同一个 id 在多个地方用不同参数创建时，先注册的那份配置会赢，后面改文案也无效。
 * 之前 {@code wuminpy_service} 在 4 个 Service 里各写一遍，就是靠"四处抄得一模一样"才没出事。</p>
 */
public final class NotificationChannels {

    /** 常驻聚合通知：主服务、终端、值守、录制、MCP 都挂在它下面（同一条通知）。 */
    public static final String SERVICE = "wuminpy_service";
    /** 定时任务触发记录。 */
    public static final String TRIGGER = "wumin_trigger";
    /** 录制控制条。 */
    public static final String RECORD = "wumin_record";
    /** MCP 工具投递的提醒（默认重要性，会响）。 */
    public static final String MCP = "wumin_mcp";
    /** MCP 常驻保活。 */
    public static final String MCP_KEEPALIVE = "mcp_keepalive";
    /** AI 悬浮窗。 */
    public static final String AI_FLOATING = "ai_floating_channel";
    /** 脚本侧 AI Agent 运行时（独立进程 :ai_service）。 */
    public static final String AI_AGENT = "ai_agent_runtime_channel";
    /** 屏幕录制（系统要求：mediaProjection 必须有自己的前台服务与通知）。 */
    public static final String SCREEN_CAPTURE = "wumin_capture";

    /** 通知栏分组：折叠成一组，避免多条平铺。 */
    public static final String GROUP_SERVICES = "com.wumin.notif.services";

    private NotificationChannels() {
    }

    /** 幂等注册全部渠道；重复调用无副作用。 */
    public static void ensureAll(Context context) {
        NotificationManager nm = NotificationFacade.manager(context);
        if (nm == null) return;

        nm.createNotificationChannel(build(SERVICE, "WuminPy 服务",
                NotificationManager.IMPORTANCE_LOW, "WuminPy 后台服务通知（运行状态、终端、值守等）"));
        nm.createNotificationChannel(build(TRIGGER, "定时任务",
                NotificationManager.IMPORTANCE_LOW, "定时任务的触发记录"));
        nm.createNotificationChannel(build(RECORD, "录制控制",
                NotificationManager.IMPORTANCE_LOW, "操作录制的控制条"));
        nm.createNotificationChannel(build(MCP, "MCP 提醒",
                NotificationManager.IMPORTANCE_DEFAULT, "MCP 工具推送给你的提醒"));
        nm.createNotificationChannel(build(MCP_KEEPALIVE, "MCP 服务",
                NotificationManager.IMPORTANCE_LOW, "MCP 常驻服务"));
        nm.createNotificationChannel(build(AI_FLOATING, "AI 悬浮窗",
                NotificationManager.IMPORTANCE_LOW, "AI 悬浮窗运行状态"));
        nm.createNotificationChannel(build(AI_AGENT, "AI Agent Runtime",
                NotificationManager.IMPORTANCE_LOW, "AI 助手后台运行通知"));
        nm.createNotificationChannel(build(SCREEN_CAPTURE, "屏幕录制",
                NotificationManager.IMPORTANCE_LOW, "屏幕录制进行中"));
    }

    private static NotificationChannel build(String id, CharSequence name, int importance, String desc) {
        NotificationChannel channel = new NotificationChannel(id, name, importance);
        channel.setDescription(desc);
        if (importance <= NotificationManager.IMPORTANCE_LOW) {
            channel.setShowBadge(false);
            channel.setSound(null, null);
            channel.enableLights(false);
            channel.enableVibration(false);
        }
        return channel;
    }
}
