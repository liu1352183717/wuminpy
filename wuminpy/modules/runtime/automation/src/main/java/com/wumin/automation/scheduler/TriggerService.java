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
            // 不再用 startForegroundService：本服务不再自己挂通知，
            // 状态由 ServiceNotificationCenter 合并进唯一的前台通知。
            context.startService(new Intent(context, TriggerService.class));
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
        notifyAggregate();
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
        com.wumin.core.ServiceNotificationCenter.detach(this, "trigger");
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

    private void notifyAggregate() {
        // 触发数量变化时刷新聚合通知正文
        com.wumin.core.ServiceNotificationCenter.attach(this, "trigger",
                enabledCount > 0 ? ("定时任务 " + enabledCount + " 个") : "定时任务");
    }
}
