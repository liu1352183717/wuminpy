package com.wumin.wuminpy;

import com.wumin.core.AppConfig;
import com.wumin.core.AppContext;
import com.wumin.logger.LogManager;
import com.wumin.wuminpy.crash.CrashHandler;
import com.wumin.wuminpy.util.ThemeHelper;

import android.app.Activity;
import android.app.Application;
import android.os.Bundle;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public class App extends Application {
    private static App instance;

    @Override
    public void onCreate() {
        long startAt = android.os.SystemClock.uptimeMillis();
        super.onCreate();
        instance = this;
        // 设置全局崩溃捕获
        Thread.setDefaultUncaughtExceptionHandler(new CrashHandler(this));
        // 注册导航服务
        AppConfig.init(this);
        AppContext.init(this);
        ThemeHelper.setThemeMode(ThemeHelper.getThemeMode());
        // 深浅资源要跟背景档走（日间模式也可能选 ink/navy），否则对话框/菜单深底深字。
        com.wumin.core.ui.accent.ThemeRuntime.applyNightMode(this, ThemeHelper.getThemeMode());
        // 异步加载历史日志
        LogManager.getInstance().init(this);

        FeatureBootstrap.init(this);

        // 事件总线 + 定时触发器（屏幕/充电/网络/通知/前台应用）
        try {
            com.wumin.wuminpy.events.EventReceivers.register(this);
            com.wumin.automation.events.NotificationWatcher.logStatus(this);
            com.wumin.automation.scheduler.TriggerScheduler.reload(this);
        } catch (Throwable t) {
            com.wumin.logger.AppLog.w("App", "event/trigger init failed", t);
        }
        // 无障碍被系统静默断连时给用户提示（进程被杀后常见）
        com.wumin.automation.AccessibilityHealth.checkAsync(this);

        // 启动本机 Agent 桥（默认开启，可在设置里关闭）。
        // 只在主进程启动：Application.onCreate 在每个进程都会跑，脚本进程
        // 抢 8099 只会拿到 EADDRINUSE 并白初始化一遍 nanohttpd。
        if (!com.wumin.core.ProcessInfo.isScriptProcess()
                && com.wumin.automation.tool.AgentServer.isEnabled(this)) {
            com.wumin.automation.tool.AgentServer.start(this);
            com.wumin.automation.tool.McpKeepAliveService.start(this);
        }

        long cost = android.os.SystemClock.uptimeMillis() - startAt;
        try {
            LogManager.getInstance().addLog("App 启动耗时 " + cost + "ms", false,
                    com.wumin.logger.LogSource.SYSTEM);
        } catch (Throwable ignored) {
        }

        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            int activityCount = 0;

            @Override
            public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle savedInstanceState) {

            }

            @Override
            public void onActivityDestroyed(@NonNull Activity activity) {

            }

            @Override
            public void onActivityPaused(@NonNull Activity activity) {

            }

            @Override
            public void onActivityResumed(@NonNull Activity activity) {

            }

            @Override
            public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle outState) {

            }

            @Override
            public void onActivityStarted(android.app.Activity activity) {
                activityCount++;
            }

            @Override
            public void onActivityStopped(android.app.Activity activity) {
                activityCount--;
                if (activityCount == 0) {
                    // 应用进入后台，保存日志
//                    new Thread(() -> LogManager.getInstance().saveToFile(getApplicationContext())).start();
                }
            }
            // 其他回调留空
        });
    }

    public static App getInstance() {
        return instance;
    }

}
