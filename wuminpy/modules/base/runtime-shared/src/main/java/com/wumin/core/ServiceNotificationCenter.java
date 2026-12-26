package com.wumin.core;

import java.util.LinkedHashMap;
import java.util.Map;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import androidx.core.app.NotificationCompat;

/**
 * 前台服务的"唯一一条通知"聚合器。
 *
 * <p>主进程里原来有 8 个前台服务各自挂一条常驻通知，通知栏能同时出现七八条。
 * 现在改成：{@code ForegroundService} 是唯一的前台服务持有者，其他组件只声明
 * "我在跑 + 一句话状态"，由这里合并成一条通知刷新。</p>
 *
 * <p>为什么能这么做：这些服务都在主进程（manifest 里没有 {@code android:process}），
 * 进程被一个前台服务保活后，其他 Service 不需要自己 startForeground 也能活着。
 * 例外：<b>屏幕录制</b>（MediaProjection 要求该服务自己是 mediaProjection 类型的前台服务）
 * 与 <b>:ai_service</b> 进程的 AI 服务（跨进程，无法共享通知），它们各自保留一条，
 * 但都进同一个通知分组，系统会折叠。</p>
 */
public final class ServiceNotificationCenter {

    /** 聚合通知的固定 id：全 App 只此一条。 */
    public static final int NOTIFICATION_ID = 0x5757;

    private static final Map<String, String> ACTIVE = new LinkedHashMap<>();

    /** 由 app 模块注入：拉起 {@code ForegroundService}（模块不能反向依赖 app）。 */
    public interface OwnerStarter {
        void start(Context context);
    }

    private static OwnerStarter sStarter;
    private static OwnerStopper sStopper;

    /** 后台保活默认常开：没有任何业务在跑时也尝试保留一条常驻通知。没有单独 UI 开关。 */
    private static boolean sKeepAliveRequested;
    private static boolean sOwnerAlive;

    private ServiceNotificationCenter() {
    }

    public static void setOwnerStarter(OwnerStarter starter) {
        sStarter = starter;
    }

    /** 由 app 模块注入：停止 {@code ForegroundService}。 */
    public interface OwnerStopper {
        void stop(Context context);
    }

    public static void setOwnerStopper(OwnerStopper stopper) {
        sStopper = stopper;
    }

    /**
     * 主进程启动 / 开机恢复时请求后台保活（默认常开，不依赖通知权限或抽屉开关）。
     *
     * <p>业务正在跑时也始终需要聚合通知——那些服务已经不再各自 startForeground，
     * 必须有人持有聚合通知，否则进程会被回收，终端/MCP 会莫名断掉。</p>
     */
    public static void setKeepAliveRequested(Context context, boolean requested) {
        sKeepAliveRequested = requested;
        if (context == null) return;
        syncOwner(context.getApplicationContext());
    }

    /** 由 ForegroundService 在 onCreate / onDestroy 回填真实状态。 */
    public static void onOwnerAlive(boolean alive) {
        sOwnerAlive = alive;
    }

    /** 现在的通知是否应该存在。 */
    public static boolean shouldRunOwner() {
        return sKeepAliveRequested || !ACTIVE.isEmpty();
    }

    /**
     * 声明一个"正在运行"的子状态。
     *
     * @param key  稳定键（例如 "terminal"、"mcp"），重复 attach 会覆盖文案
     * @param text 一句话状态，显示在聚合通知的正文里
     */
    public static void attach(Context context, String key, String text) {
        if (context == null || key == null) return;
        Context app = context.getApplicationContext();
        ACTIVE.put(key, text == null ? "" : text);
        syncOwner(app);
        refresh(app);
    }

    /** 撤销一个子状态；全部撤销后聚合通知正文回到"服务正在后台运行"。 */
    public static void detach(Context context, String key) {
        if (context == null || key == null) return;
        Context app = context.getApplicationContext();
        ACTIVE.remove(key);
        syncOwner(app);
        if (shouldRunOwner()) {
            refresh(app);
        } else {
            cancel(app);
        }
    }

    public static boolean hasAny() {
        return !ACTIVE.isEmpty();
    }

    /** 聚合前台服务此刻是否存活；仅用于主进程内判断是否需要再次尝试拉起。 */
    public static boolean isOwnerAlive() {
        return sOwnerAlive;
    }

    /** 主服务被系统回收时清空，避免下次启动显示残留状态。 */
    public static void reset() {
        ACTIVE.clear();
    }

    /** 通知里的说明行：让用户看懂这条常驻通知是干什么的。 */
    private static final String HINT = "用于保持 MCP / 终端 / 定时任务在后台运行";

    /** 构建聚合通知（ForegroundService.startForeground 用它）。 */
    public static Notification build(Context context) {
        String text = joinActive();
        // 折叠态只放业务列表；展开态补一行说明，避免"不知道这条通知为什么在"。
        String big = ACTIVE.isEmpty() ? text : text + "\n" + HINT;
        return NotificationFacade.ongoing(context, NotificationChannels.SERVICE,
                "WuminPy 运行中", text,
                NotificationFacade.openApp(context, openTargetClass(context)))
                .setSubText(HINT)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(big))
                .build();
    }

    private static Class<?> openTargetClass(Context context) {
        Intent launch = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
        if (launch != null && launch.getComponent() != null) {
            try {
                return Class.forName(launch.getComponent().getClassName());
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    /**
     * 按"保活开关 || 有活跃业务"决定主服务该不该在。
     *
     * <p>注意：这里**不尊重**开关的"关闭"语义去阻止业务保活——终端/MCP 这些服务
     * 已经不再自己 startForeground，没有主服务就没有前台优先级，会被系统直接回收。</p>
     */
    private static void syncOwner(Context app) {
        boolean need = shouldRunOwner();
        if (need && !sOwnerAlive && sStarter != null) {
            try {
                sStarter.start(app);
            } catch (Throwable ignored) {
                // Android 12+ 后台启动受限：已有前台服务时不影响，未起来则下次业务操作再试
            }
        } else if (!need && sOwnerAlive && sStopper != null) {
            try {
                sStopper.stop(app);
            } catch (Throwable ignored) {
            }
        }
    }

    private static void cancel(Context app) {
        NotificationManager nm = NotificationFacade.manager(app);
        if (nm == null) return;
        try {
            nm.cancel(NOTIFICATION_ID);
        } catch (Throwable ignored) {
        }
    }

    private static void refresh(Context app) {
        NotificationManager nm = NotificationFacade.manager(app);
        if (nm == null) return;
        try {
            nm.notify(NOTIFICATION_ID, build(app));
        } catch (Throwable ignored) {
        }
    }

    private static String joinActive() {
        if (ACTIVE.isEmpty()) return "空闲保活 · " + HINT;
        StringBuilder sb = new StringBuilder();
        for (String text : ACTIVE.values()) {
            if (text.isEmpty()) continue;
            if (sb.length() > 0) sb.append(" · ");
            sb.append(text);
        }
        return sb.length() == 0 ? "空闲保活 · " + HINT : sb.toString();
    }
}
