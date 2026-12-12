package com.wumin.automation.events;

import android.content.ComponentName;
import android.content.Context;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.service.notification.StatusBarNotification;
import com.wumin.logger.AppLog;

import com.wumin.automation.AutoLog;
import com.wumin.automation.EventCenter;

import org.json.JSONObject;

/**
 * 通知监听：用户授权后把通知（包名/标题/正文）作为事件发出。
 * 未授权时静默，不影响其它功能。
 */
public class NotificationWatcher extends NotificationListenerService {

    private static final String TAG = "NotificationWatcher";

    @Override
    public void onNotificationPosted(StatusBarNotification sbn) {
        if (sbn == null || sbn.getNotification() == null) return;
        try {
            JSONObject data = new JSONObject();
            data.put("package", sbn.getPackageName());
            data.put("id", sbn.getId());
            data.put("time", sbn.getPostTime());
            android.os.Bundle extras = sbn.getNotification().extras;
            if (extras != null) {
                CharSequence title = extras.getCharSequence("android.title");
                CharSequence text = extras.getCharSequence("android.text");
                if (title != null) data.put("title", title.toString());
                if (text != null) data.put("text", text.toString());
            }
            EventCenter.emit("notification", data);
        } catch (Exception e) {
            AppLog.w(TAG, "onNotificationPosted failed", e);
        }
    }

    /** 用户是否在设置里启用了本应用的通知使用权。 */
    public static boolean isEnabled(Context context) {
        try {
            String enabled = Settings.Secure.getString(context.getContentResolver(),
                    "enabled_notification_listeners");
            if (enabled == null) return false;
            String target = context.getPackageName() + "/" + NotificationWatcher.class.getName();
            String alt = new ComponentName(context, NotificationWatcher.class).flattenToString();
            return enabled.contains(target) || enabled.contains(alt)
                    || enabled.contains(context.getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    public static void logStatus(Context context) {
        AutoLog.log("notification listener enabled=" + isEnabled(context));
    }
}
