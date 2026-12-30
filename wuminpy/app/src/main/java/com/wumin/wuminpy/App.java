package com.wumin.wuminpy;

import com.wumin.core.AppConfig;
import com.wumin.core.AppContext;
import com.wumin.core.WebViewProcess;
import com.wumin.logger.LogManager;
import com.wumin.wuminpy.crash.CrashHandler;
import com.wumin.wuminpy.util.ThemeHelper;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.ArrayList;

public class App extends Application {
    static {
        try {
            // ShizukuProvider 所在进程即主进程（manifest 未设 android:process）。
            boolean providerProcess = BuildConfig.APPLICATION_ID
                    .equals(com.wumin.core.ProcessInfo.processName());
            com.wumin.shizuku.ShizukuBridgeImpl.enableMultiProcessSupport(providerProcess);
        } catch (Throwable t) {
            com.wumin.logger.AppLog.w("App", "shizuku multiprocess init failed", t);
        }
    }

    private static App instance;
    private boolean uiEnvironmentReady;
    private boolean hostVisible;
    private final Object pythonInitLock = new Object();
    private boolean pythonInitStarted;
    private boolean pythonInitComplete;
    private final java.util.List<PythonInitListener> pythonInitListeners = new ArrayList<>();
    private com.wumin.codeeditor.PylspServerManager pylspManager;

    interface PythonInitListener {
        void onPythonInitFinished(boolean ready, Throwable error);
    }

    void onUiEnvironmentReady() {
        uiEnvironmentReady = true;
        if (hostVisible) updateUiWarmup();
    }

    /**
     * Process-wide, one-shot Python/LSP initialization. Activity recreation only
     * subscribes another listener; it cannot drop the pending completion.
     */
    void ensurePythonRuntime(boolean environmentReady, PythonInitListener listener) {
        boolean start = false;
        boolean alreadyReady;
        synchronized (pythonInitLock) {
            alreadyReady = pythonInitComplete;
            if (!alreadyReady) {
                if (listener != null) pythonInitListeners.add(listener);
                if (!pythonInitStarted) {
                    pythonInitStarted = true;
                    start = true;
                }
            }
        }
        if (alreadyReady) {
            if (environmentReady) onUiEnvironmentReady();
            if (listener != null) listener.onPythonInitFinished(true, null);
            return;
        }
        if (!start) return;
        try {
            new Thread(() -> {
                boolean ready = false;
                Throwable failure = null;
                try {
                    com.wumin.python.PythonRunner.ensureInitialized(this);
                    ready = true;
                } catch (Throwable t) {
                    failure = t;
                    android.util.Log.e("App", "Python runtime initialization failed", t);
                }
                final boolean ok = ready;
                final Throwable error = failure;
                new Handler(Looper.getMainLooper()).post(
                        () -> completePythonRuntimeInit(ok, error, environmentReady));
            }, "PythonInit").start();
        } catch (Throwable failure) {
            completePythonRuntimeInit(false, failure, environmentReady);
        }
    }

    private void completePythonRuntimeInit(boolean ready, Throwable error, boolean environmentReady) {
        java.util.List<PythonInitListener> listeners;
        synchronized (pythonInitLock) {
            if (ready) {
                pythonInitComplete = true;
            } else {
                // A failed load can be retried after the user rebuilds the runtime
                // environment and recreates the Activity.
                pythonInitStarted = false;
            }
            listeners = new ArrayList<>(pythonInitListeners);
            pythonInitListeners.clear();
        }
        if (ready) {
            try {
                if (pylspManager == null) {
                    pylspManager = new com.wumin.codeeditor.PylspServerManager(this);
                    com.wumin.core.ServiceRegistry.INSTANCE.register(
                            com.wumin.codeeditor.PylspServerManager.class, pylspManager);
                    if (AppConfig.INSTANCE.getLspEnabled()) pylspManager.start();
                }
            } catch (Throwable t) {
                android.util.Log.w("App", "LSP initialization failed", t);
            }
            if (environmentReady) onUiEnvironmentReady();
        }
        for (PythonInitListener listener : listeners) {
            try {
                listener.onPythonInitFinished(ready, error);
            } catch (Throwable t) {
                android.util.Log.w("App", "Python init listener failed", t);
            }
        }
    }

    private void updateUiWarmup() {
        if (uiEnvironmentReady) {
            com.wumin.python.runtime.PythonRuntimeManager.getInstance()
                    .setUiHostVisible(this, hostVisible);
        }
    }

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        WebViewProcess.configure(base);
    }

    @Override
    public void onCreate() {
        long startAt = android.os.SystemClock.uptimeMillis();
        super.onCreate();
        instance = this;
        try {
            // 非主进程通过广播共享主进程的 Shizuku binder；主进程内部直接返回。
            com.wumin.shizuku.ShizukuBridgeImpl.requestBinderForNonProviderProcess(this);
        } catch (Throwable t) {
            com.wumin.logger.AppLog.w("App", "shizuku binder request failed", t);
        }
        // 设置全局崩溃捕获
        Thread.setDefaultUncaughtExceptionHandler(new CrashHandler(this));
        if (com.wumin.core.ProcessInfo.isMcpGuardProcess()) {
            // 独立 MCP 守护进程只做最小初始化：不启动 AgentServer/事件/触发器/Python，
            // 避免守护进程与主进程重复监听 8099 或加载重资源。
            try {
                com.wumin.core.NotificationChannels.ensureAll(this);
                com.wumin.core.NotificationFacade.setDefaultSmallIcon(R.drawable.ic_stat_wumin);
            } catch (Throwable ignored) {
            }
            return;
        }
        // 注册导航服务
        AppConfig.init(this);
        AppContext.init(this);
        boolean scriptUi = isScriptUiProcess();
        if (scriptUi) {
            // The UI process is disposable. Overlap VM setup with host service
            // registration, but leave imports and task admission to the host.
            com.wumin.python.UiWarmupService.prepareProcess(this);
        }
        // 通知：渠道集中注册 + 统一图标；聚合通知的持有者由 ServiceNotificationCenter 按需拉起。
        try {
            com.wumin.core.NotificationChannels.ensureAll(this);
            com.wumin.core.NotificationFacade.setDefaultSmallIcon(R.drawable.ic_stat_wumin);
            com.wumin.core.ServiceNotificationCenter.setOwnerStarter(
                    com.wumin.service.ForegroundService::start);
            com.wumin.core.ServiceNotificationCenter.setOwnerStopper(
                    com.wumin.service.ForegroundService::stop);
            // 保活默认常开：只在主进程尝试拉起，避免脚本/UI 子进程重复请求。
            // setKeepAliveRequested 内部吞掉后台启动受限等异常，没有通知权限也不阻断。
            if (BuildConfig.APPLICATION_ID.equals(com.wumin.core.ProcessInfo.processName())) {
                com.wumin.core.ServiceNotificationCenter.setKeepAliveRequested(this, true);
                // 前台服务之外再挂一个系统合规的周期守护 Job，覆盖普通回收/超时后的重试。
                com.wumin.wuminpy.keepalive.KeepAliveGuard.ensurePeriodic(this);
            }
        } catch (Throwable t) {
            com.wumin.logger.AppLog.w("App", "notification init failed", t);
        }
        if (scriptUi) {
            // 脚本 UI 宿主进程：用户脚本里的颜色是写死的（多为浅底深字），
            // 跟着 App 走夜间/深色背景档会变成深底深字。这里固定浅色，
            // 脚本界面只认"浅色基准"，与 App 选了什么主色/背景档无关。
            androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(
                    androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO);
        } else {
            ThemeHelper.setThemeMode(ThemeHelper.getThemeMode());
            // 深浅资源要跟背景档走（日间模式也可能选 ink/navy），否则对话框/菜单深底深字。
            com.wumin.core.ui.accent.ThemeRuntime.applyNightMode(this, ThemeHelper.getThemeMode());
        }
        // 异步加载历史日志
        LogManager.getInstance().init(this);

        FeatureBootstrap.init(this);

        // 以下初始化不占首屏关键路径（实测 Redmi Note 7 Pro：事件/触发器 ~13–17ms、
        // Agent 桥 ~22–24ms）。冷启动时挪到首帧之后：主线程空闲再注册事件、触发器，
        // Agent 桥（HTTP 服务 + token 文件写入）直接放后台线程。
        // 顺序要求：AgentServer 只依赖 AppConfig/SharedPreferences，已在此前完成。
        boolean mainProcess = BuildConfig.APPLICATION_ID
                .equals(com.wumin.core.ProcessInfo.processName());
        if (mainProcess && !com.wumin.core.ProcessInfo.isScriptProcess()
                && com.wumin.automation.tool.AgentServer.isEnabled(this)) {
            new Thread(() -> {
                try {
                    com.wumin.automation.tool.AgentServer.start(this);
                    com.wumin.automation.tool.McpKeepAliveService.start(this);
                    com.wumin.wuminpy.keepalive.McpWatchdogService.start(this);
                } catch (Throwable t) {
                    com.wumin.logger.AppLog.w("App", "agent server start failed", t);
                }
            }, "startup-agent").start();
        }
        // 事件总线 + 定时触发器（屏幕/充电/网络/通知/前台应用）+ 无障碍健康检查：
        // 延迟到主线程空闲（首帧后）再跑，避免和 Activity 首屏抢主线程。
        android.os.Looper.myQueue().addIdleHandler(() -> {
            try {
                com.wumin.wuminpy.events.EventReceivers.register(this);
                com.wumin.automation.events.NotificationWatcher.logStatus(this);
                com.wumin.automation.scheduler.TriggerScheduler.reload(this);
            } catch (Throwable t) {
                com.wumin.logger.AppLog.w("App", "event/trigger init failed", t);
            }
            // 无障碍被系统静默断连时给用户提示（进程被杀后常见）
            com.wumin.automation.AccessibilityHealth.checkAsync(this);
            return false;  // 只跑一次
        });

        long cost = android.os.SystemClock.uptimeMillis() - startAt;
        android.util.Log.i("AppStartup", "App.onCreate " + cost + "ms");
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
                if (++activityCount == 1) {
                    hostVisible = true;
                    updateUiWarmup();
                }
            }

            @Override
            public void onActivityStopped(android.app.Activity activity) {
                activityCount--;
                if (activityCount == 0) {
                    hostVisible = false;
                    updateUiWarmup();
                }
            }
            // 其他回调留空
        });
    }

    public static App getInstance() {
        return instance;
    }

    /** :ui_script 是脚本界面专用进程。 */
    private boolean isScriptUiProcess() {
        String proc = getApplicationInfo() == null ? "" : getProcessNameCompat();
        return proc != null && proc.endsWith(":ui_script");
    }

    private String getProcessNameCompat() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
            return android.app.Application.getProcessName();
        }
        try {
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.FileReader("/proc/self/cmdline"));
            String line = r.readLine();
            r.close();
            return line == null ? null : line.trim();
        } catch (Throwable t) {
            return null;
        }
    }

}
