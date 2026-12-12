package com.wumin.core;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.content.Context;
import android.os.Build;

/**
 * 通知渠道与 Builder 的版本兼容入口。
 * 调用方不再各自判断 SDK 版本；渠道 id、名称与重要性由调用方决定。
 */
public final class NotificationFacade {
    private NotificationFacade() {
    }

    public static NotificationManager manager(Context context) {
        return (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
    }

    public static void createChannel(Context context, String channelId,
                                     CharSequence name, int importance) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager = manager(context);
        if (manager == null) return;
        manager.createNotificationChannel(new NotificationChannel(channelId, name, importance));
    }

    public static Notification.Builder builder(Context context, String channelId) {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(context, channelId)
                : new Notification.Builder(context);
    }
}
