package com.wumin.wuminpy.events;

import com.wumin.automation.tool.AgentServer;
import com.wumin.automation.tool.McpKeepAliveService;
import com.wumin.core.ServiceNotificationCenter;
import com.wumin.logger.AppLog;
import com.wumin.wuminpy.keepalive.KeepAliveGuard;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * 开机 / 应用更新后恢复默认常开的后台保活。
 *
 * <p>真正的强行停止会取消该广播和所有闹钟，普通应用无法绕过；
 * 这里只处理正常重启、覆盖安装，以及 ROM 清理进程后的重新拉起。</p>
 */
public class KeepAliveBootReceiver extends BroadcastReceiver {
    private static final String TAG = "KeepAliveBootReceiver";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) {
            return;
        }
        Context app = context.getApplicationContext();
        try {
            // 先恢复聚合前台服务；已有前台优先级后再拉起挂在它下面的 MCP 服务。
            // 没有通知权限也照常尝试；启动受限由 ServiceNotificationCenter 静默处理。
            ServiceNotificationCenter.setKeepAliveRequested(app, true);
            // 覆盖安装/重启后确认周期守护仍在；JobScheduler 自身也会恢复 persisted Job。
            KeepAliveGuard.ensurePeriodic(app);
            AppLog.i(TAG, action + " keepalive attempt");
            if (AgentServer.isEnabled(app)) {
                McpKeepAliveService.start(app);
                com.wumin.wuminpy.keepalive.McpWatchdogService.start(app);
            }
        } catch (Throwable t) {
            AppLog.w(TAG, action + " restore keepalive failed", t);
        }
    }
}
