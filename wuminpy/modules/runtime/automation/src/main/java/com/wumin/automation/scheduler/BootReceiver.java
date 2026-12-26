package com.wumin.automation.scheduler;

import com.wumin.automation.AutoLog;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 开机 / 应用更新后恢复定时任务（AlarmManager 的闹钟在重启后会丢）。
 *
 * <p>前台保活与 MCP 的恢复需要依赖 app 层的服务实现，由
 * {@code com.wumin.wuminpy.events.KeepAliveBootReceiver} 单独处理，避免模块反向依赖。</p>
 */
public class BootReceiver extends BroadcastReceiver {

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            return;
        }
        AutoLog.log("boot/update received (" + action + "), restoring triggers");
        try {
            TriggerScheduler.reload(context.getApplicationContext());
        } catch (Exception ignored) {
        }
    }
}
