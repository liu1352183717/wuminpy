package com.wumin.automation.scheduler;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import com.wumin.logger.AppLog;

import com.wumin.automation.AutoLog;

/** AlarmManager 到点回调：转给调度器执行脚本。 */
public class TriggerReceiver extends BroadcastReceiver {

    public static final String ACTION_FIRE = "com.wumin.wuminpy.TRIGGER_FIRE";

    @Override
    public void onReceive(final Context context, Intent intent) {
        if (intent == null) return;
        final String id = intent.getStringExtra("trigger_id");
        if (id == null || id.isEmpty()) return;
        AutoLog.log("alarm fired trigger=" + id);
        final Context app = context.getApplicationContext();
        // 立即返回，避免阻塞广播线程
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    TriggerScheduler.onAlarm(app, id);
                } catch (Exception e) {
                    AppLog.w("TriggerReceiver", "onAlarm failed", e);
                }
            }
        }, "trigger-alarm").start();
    }
}
