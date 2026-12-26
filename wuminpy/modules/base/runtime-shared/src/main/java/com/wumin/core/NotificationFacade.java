package com.wumin.core;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.Context;
import android.content.res.TypedArray;
import androidx.core.app.NotificationCompat;

/**
 * 通知渠道与 Builder 的版本兼容入口，外加统一的小图标/主色/分组。
 *
 * <p>各 Service 只关心"标题、正文、渠道"，图标（单色状态栏图）、强调色、分组由这里统一给，
 * 避免出现 7 个地方用 {@code android.R.drawable.ic_dialog_info} 这种系统内置图标。</p>
 */
public final class NotificationFacade {

    /** App 启动时注入 {@code R.drawable.ic_stat_wumin}（模块拿不到 app 的 R）。 */
    private static int sSmallIconRes;

    private NotificationFacade() {
    }

    public static void setDefaultSmallIcon(int resId) {
        sSmallIconRes = resId;
    }

    public static NotificationManager manager(Context context) {
        return (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
    }

    public static void createChannel(Context context, String channelId,
                                     CharSequence name, int importance) {
        NotificationManager manager = manager(context);
        if (manager == null) return;
        manager.createNotificationChannel(new NotificationChannel(channelId, name, importance));
    }

    public static Notification.Builder builder(Context context, String channelId) {
        return new Notification.Builder(context, channelId);
    }

    /** 统一外观的 Compat Builder：单色小图标 + 主题主色 + 服务分组。 */
    public static NotificationCompat.Builder styled(Context context, String channelId,
                                                    CharSequence title, CharSequence text) {
        NotificationCompat.Builder builder = new NotificationCompat.Builder(context, channelId)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(text))
                .setGroup(NotificationChannels.GROUP_SERVICES)
                .setGroupSummary(false)
                .setShowWhen(false)
                .setSilent(true)
                .setPriority(NotificationCompat.PRIORITY_LOW);
        if (sSmallIconRes != 0) {
            builder.setSmallIcon(sSmallIconRes);
        } else {
            builder.setSmallIcon(android.R.drawable.stat_sys_download_done);
        }
        return builder;
    }

    /** 服务类通知：点一下回到 App，常驻且不响。 */
    public static NotificationCompat.Builder ongoing(Context context, String channelId,
                                                     CharSequence title, CharSequence text,
                                                     PendingIntent contentIntent) {
        NotificationCompat.Builder builder = styled(context, channelId, title, text)
                .setOngoing(true)
                .setAutoCancel(false);
        if (contentIntent != null) builder.setContentIntent(contentIntent);
        return builder;
    }

    public static PendingIntent openApp(Context context, Class<?> activity) {
        Intent intent;
        if (activity != null) {
            intent = new Intent(context, activity);
        } else {
            intent = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
        }
        if (intent == null) return null;
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        return PendingIntent.getActivity(context, 0, intent, flags);
    }

    /** 兼容旧调用：拿 Notification.Builder（非 Compat）。 */
    public static Notification buildLegacy(Context context, String channelId) {
        return builder(context, channelId).build();
    }
}
