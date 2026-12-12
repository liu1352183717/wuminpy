package com.wumin.automation.scheduler;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;


import org.json.JSONArray;

/**
 * 触发器常驻服务：保证事件型触发器在后台有进程可挂；
 * 没有启用任何触发器时自动停止。
 */
public class TriggerService extends Service {

    private static final String CHANNEL_ID = "wumin_trigger";
    private static final int NOTIFY_ID = 2101;
    private static int enabledCount = 0;
    private static volatile boolean running = false;
    private final android.os.Handler ticker =
            new android.os.Handler(android.os.Looper.getMainLooper());

    public static void sync(Context context, JSONArray triggers) {
        int count = TriggerStore.enabledCount(triggers);
        enabledCount = count;
        if (count > 0) {
            start(context);
        } else {
            stop(context);
        }
    }

    public static void start(Context context) {
        if (running) return;
        try {
            Intent intent = new Intent(context, TriggerService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Exception ignored) {
        }
    }

    public static void stop(Context context) {
        try {
            context.stopService(new Intent(context, TriggerService.class));
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        createChannel();
        try {
            startForeground(NOTIFY_ID, buildNotification());
        } catch (Exception ignored) {
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // 服务在，事件总线就活着；触发器由 TriggerScheduler 注册
        startTicker();
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        ticker.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    /** 进程存活时每秒检查一次到期触发器，避免非精确闹钟的分钟级漂移。 */
    private void startTicker() {
        ticker.removeCallbacksAndMessages(null);
        ticker.postDelayed(new Runnable() {
            @Override
            public void run() {
                checkDue();
                ticker.postDelayed(this, 1000);
            }
        }, 1000);
    }

    private void checkDue() {
        try {
            JSONArray triggers = TriggerStore.load(getApplicationContext());
            long now = System.currentTimeMillis();
            for (int i = 0; i < triggers.length(); i++) {
                org.json.JSONObject t = triggers.optJSONObject(i);
                if (t == null || !t.optBoolean("enabled", true)) continue;
                long next = t.optLong("next_run", 0);
                if (next > 0 && next <= now) {
                    TriggerScheduler.onAlarm(getApplicationContext(), t.optString("id"));
                }
            }
        } catch (Exception ignored) {
        }
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm =
                (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "定时任务", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("定时与事件触发器运行中");
        nm.createNotificationChannel(channel);
    }

    private Notification buildNotification() {
        PendingIntent pending = null;
        try {
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            pending = PendingIntent.getActivity(this, 0,
                    new Intent().setClassName(this, "com.wumin.wuminpy.MainActivity"), flags);
        } catch (Exception ignored) {
        }
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        builder.setSmallIcon(android.R.drawable.ic_popup_reminder)
                .setContentTitle("定时任务运行中")
                .setContentText(enabledCount + " 个触发器已启用")
                .setOngoing(true);
        if (pending != null) builder.setContentIntent(pending);
        return builder.build();
    }
}
