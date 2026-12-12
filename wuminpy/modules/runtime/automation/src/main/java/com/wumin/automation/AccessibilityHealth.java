package com.wumin.automation;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import com.wumin.logger.AppLog;

import com.wumin.core.NotificationFacade;

/**
 * 无障碍健康检查。
 *
 * <p>系统/厂商在进程被杀后经常不会自动重绑无障碍服务，表现是设置里还开着、但脚本报
 * service unavailable。App 启动后延迟检查一次：设置中启用但服务实例为空，就发通知
 * 引导用户点开无障碍设置重新开启。</p>
 */
public final class AccessibilityHealth {

    private static final String TAG = "AccessibilityHealth";
    private static final String CHANNEL_ID = "wumin_auto_status";
    private static final int NOTIFY_ID = 1002;
    private static final long DELAY_MS = 2500L;

    private static boolean checkedThisProcess = false;
    private static boolean everConnected = false;

    private AccessibilityHealth() {}

    public static void checkAsync(final Context context) {
        final Context app = context.getApplicationContext();
        new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
            @Override
            public void run() {
                checkNow(app);
            }
        }, DELAY_MS);
    }

    public static void checkNow(final Context context) {
        if (checkedThisProcess) return;
        try {
            if (!enabledInSettings(context)) {
                checkedThisProcess = true;
                return;
            }
            cancelStale(context);
            if (AccessibilityBridges.isConnected()) {
                everConnected = true;
                checkedThisProcess = true;
                return;
            }
            // 服务重绑有延迟：稍后再确认一次，避免启动瞬间误报
            new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (AccessibilityBridges.isConnected()) {
                        everConnected = true;
                        checkedThisProcess = true;
                        return;
                    }
                    if (everConnected) {  // 本进程连上过又断了，交给服务自己通知
                        checkedThisProcess = true;
                        return;
                    }
                    // 设置里启用但实例还没连上：多数是系统重绑延迟（尤其刚装完/进程被杀后），
                    // 不再弹 toast 打扰用户；真正用到无障碍时 require_service 会给出明确错误。
                    AutoLog.log("health check: enabled but not connected yet (no toast)");
                    checkedThisProcess = true;
                }
            }, 6000L);
        } catch (Exception e) {
            AppLog.w(TAG, "无障碍健康检查失败", e);
        }
    }

    /** 清掉历史版本遗留的常驻提醒。 */
    private static void cancelStale(Context context) {
        cancelReconnect(context);
    }

    /** 服务连上后撤销「未连接」提醒。 */
    public static void cancelReconnect(Context context) {
        try {
            NotificationManager nm =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null) nm.cancel(NOTIFY_ID);
        } catch (Exception ignored) {
        }
    }

    /** 设置里是否勾选了本应用的无障碍服务（不代表已连接）。 */
    public static boolean enabledInSettings(Context context) {
        try {
            String enabled = Settings.Secure.getString(
                    context.getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            if (enabled == null) return false;
            String needle = context.getPackageName() + "/"
                    + PythonAccessibilityService.class.getName();
            return enabled.contains(needle);
        } catch (Exception e) {
            return false;
        }
    }

    private static void notifyReconnect(Context context) {
        NotificationManager nm =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationFacade.createChannel(context, CHANNEL_ID, "无障碍状态",
                NotificationManager.IMPORTANCE_DEFAULT);
        Intent open = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pending = PendingIntent.getActivity(context, 0, open, flags);
        Notification.Builder builder = NotificationFacade.builder(context, CHANNEL_ID);
        builder.setSmallIcon(android.R.drawable.ic_dialog_alert)
                .setContentTitle("WuminPy 无障碍未连接")
                .setContentText("设置里还开着，点此处重新打开即可恢复自动化")
                .setContentIntent(pending)
                .setAutoCancel(true);
        nm.notify(NOTIFY_ID, builder.build());
    }
}
