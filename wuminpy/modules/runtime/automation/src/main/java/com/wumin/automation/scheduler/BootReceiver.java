package com.wumin.automation.scheduler;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import com.wumin.automation.AutoLog;

/** 开机后恢复定时任务（AlarmManager 的闹钟在重启后会丢）。 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)) {
            return;
        }
        AutoLog.log("boot received, restoring triggers");
        try {
            TriggerScheduler.reload(context.getApplicationContext());
        } catch (Exception ignored) {
        }
    }
}
