package com.wumin.automation.tool;

import com.wumin.core.ServiceNotificationCenter;

import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;

/**
 * MCP 常驻：以前 MCP 只活在 App 进程里，进程被系统杀掉后端口就没了。
 *
 * <p>现在不再自己 startForeground —— 由 {@link ServiceNotificationCenter} 合并进
 * "WuminPy 运行中"那一条通知，进程仍由主聚合服务保住。</p>
 */
public class McpKeepAliveService extends Service {

    private static final String KEY = "mcp";

    public static void start(Context context) {
        try {
            context.startService(new Intent(context, McpKeepAliveService.class));
        } catch (Exception ignored) {
            // 后台限制拒绝启动时忽略，前台打开 App 会再次尝试
        }
    }

    public static void stop(Context context) {
        try {
            context.stopService(new Intent(context, McpKeepAliveService.class));
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        ServiceNotificationCenter.attach(this, KEY, "MCP 可用");
        try {
            AgentServer.start(this);
        } catch (Exception ignored) {
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            if (AgentServer.isEnabled(this)) AgentServer.start(this);
        } catch (Throwable ignored) {
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        ServiceNotificationCenter.detach(this, KEY);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
