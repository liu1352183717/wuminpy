package com.wumin.service;

import com.wumin.core.NotificationChannels;
import com.wumin.core.ServiceNotificationCenter;
import com.wumin.logger.AppLog;
import com.wumin.wuminpy.keepalive.KeepAliveGuard;

import android.app.Notification;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;
import androidx.annotation.Nullable;

/**
 * 全 App <b>唯一</b>的前台服务：持有那一条"WuminPy 运行中"的聚合通知。
 *
 * <p>终端、值守、录制、MCP、定时任务等不再各自 startForeground（那会让通知栏平铺七八条），
 * 它们只调 {@link ServiceNotificationCenter#attach}，由这里合并成一条。</p>
 */
public class ForegroundService extends Service {
    private static final String TAG = "ForegroundService";

    public static final String ACTION_START = "com.wumin.action.START_FOREGROUND";
    public static final String ACTION_STOP = "com.wumin.action.STOP_FOREGROUND";
    /** 由独立 MCP 守护进程发起：拉起/恢复主进程内的 MCP 服务（不影响其它业务）。 */
    public static final String ACTION_RECOVER_MCP = "com.wumin.action.RECOVER_MCP";

    /** 从任意位置拉起聚合服务（合并通知的入口）。 */
    public static void start(Context context) {
        Intent intent = new Intent(context, ForegroundService.class);
        intent.setAction(ACTION_START);
        context.startForegroundService(intent);
    }

    /** 停止聚合服务（仅当没有保活需求且没有业务在跑时才允许；正常路径默认常开，不会走到这里）。 */
    public static void stop(Context context) {
        Intent intent = new Intent(context, ForegroundService.class);
        intent.setAction(ACTION_STOP);
        context.startService(intent);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        AppLog.d(TAG, "onCreate");
        NotificationChannels.ensureAll(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        AppLog.d(TAG, "收到命令: " + action);

        if (ACTION_STOP.equals(action)) {
            // 还有业务在跑时不能停：它们已经不自己 startForeground，
            // 停掉这条通知等于把进程从"前台"降级，会被系统回收。
            if (ServiceNotificationCenter.shouldRunOwner()) {
                AppLog.d(TAG, "仍有业务在跑，忽略 STOP");
                return START_STICKY;
            }
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }

        // 系统重启服务（START_STICKY）时若已没有任何业务、开关也关着，直接退场
        if (!ServiceNotificationCenter.shouldRunOwner()) {
            AppLog.d(TAG, "无业务且未开启保活，退出");
            stopSelf();
            return START_NOT_STICKY;
        }

        Notification notification = ServiceNotificationCenter.build(this);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            // Android 14+ 必须显式给类型，且要与 manifest 的 specialUse 一致
            startForeground(ServiceNotificationCenter.NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            // 14 以下不传类型：传了反而要求是 manifest 类型的子集（specialUse 在旧版本没有常量）
            startForeground(ServiceNotificationCenter.NOTIFICATION_ID, notification);
        }

        ServiceNotificationCenter.onOwnerAlive(true);
        if (ACTION_RECOVER_MCP.equals(action)) {
            try {
                com.wumin.automation.tool.AgentServer.start(getApplicationContext());
            } catch (Throwable t) {
                AppLog.w(TAG, "恢复 MCP 失败: " + t.getMessage());
            }
        }
        // 被系统回收后要能自己回来，聚合通知才不会消失
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        ServiceNotificationCenter.onOwnerAlive(false);
        super.onDestroy();
    }

    /**
     * 划掉最近任务不等于强行停止：manifest 已显式 stopWithTask=false，
     * 只要保活开关或任一业务仍需要前台优先级，这里就不主动 stopSelf。
     * 系统设置里的强行停止仍会把整个包置为 STOPPED，任何应用内回调都不会执行。
     */
    @Override
    public void onTaskRemoved(Intent rootIntent) {
        boolean keep = ServiceNotificationCenter.shouldRunOwner();
        AppLog.i(TAG, "最近任务被移除；仍需前台保活=" + keep);
        if (!keep) {
            stopForeground(true);
            stopSelf();
        } else {
            // 最近任务被移除后挂一次性恢复 Job：若服务稍后被回收/杀掉，由它再核对一次。
            KeepAliveGuard.scheduleRecovery(this, 5_000L);
        }
        super.onTaskRemoved(rootIntent);
    }

    /** Android 14 的短时前台服务超时回调；WuminPy 目前用 specialUse，保留兜底以防系统策略变化。 */
    @Override
    public void onTimeout(int startId) {
        handleForegroundTimeout(startId, "legacy");
    }

    /** Android 15+ 限时前台服务超时回调：先挂恢复 Job，再主动停掉本次实例，避免系统 ANR。 */
    @Override
    public void onTimeout(int startId, int fgsType) {
        handleForegroundTimeout(startId, "type=" + fgsType);
    }

    private void handleForegroundTimeout(int startId, String reason) {
        AppLog.w(TAG, "前台服务超时(" + reason + ")，挂恢复 Job 后停止本次实例");
        KeepAliveGuard.scheduleRecovery(this, 10_000L);
        stopForeground(true);
        stopSelf(startId);
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
