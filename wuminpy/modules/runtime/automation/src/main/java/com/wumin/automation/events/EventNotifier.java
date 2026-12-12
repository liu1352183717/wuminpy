package com.wumin.automation.events;

import android.app.Notification;
import android.app.NotificationManager;
import android.content.Context;

import com.wumin.core.NotificationFacade;

/** 事件/触发器相关通知的统一入口。 */
public final class EventNotifier {

    private static final String CHANNEL_ID = "wumin_events";
    private static int nextId = 26000;

    private EventNotifier() {}

    public static int notify(Context context, String title, String text) {
        try {
            NotificationManager nm =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return -1;
            NotificationFacade.createChannel(context, CHANNEL_ID, "定时与事件",
                    NotificationManager.IMPORTANCE_DEFAULT);
            Notification.Builder builder = NotificationFacade.builder(context, CHANNEL_ID);
            builder.setSmallIcon(android.R.drawable.ic_popup_reminder)
                    .setContentTitle(title)
                    .setContentText(text)
                    .setAutoCancel(true);
            int id = ++nextId;
            nm.notify(id, builder.build());
            return id;
        } catch (Exception e) {
            return -1;
        }
    }
}
