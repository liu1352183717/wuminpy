package com.wumin.virtualui;

import android.app.Notification;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import com.wumin.core.ServiceNotificationCenter;
import com.wumin.core.VirtualUiDebug;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * 两种 UI 调试宿主（:ui_script 悬浮 Activity / :ui_virtual 虚拟屏）共用的调试服务基类：
 * 调试 socket + 令牌（先 bind 成功再写 token，只有 owner 才删）、瞬时前台、START/STOP 路由到
 * {@link UiDebugSessionManager}、idle→stopSelf、销毁时按模式决定是否结束进程。
 * 子类只提供 Mode 和通知 id。
 */
abstract class UiDebugService extends Service {

    public static final String ACTION_START = "com.wumin.virtualui.action.UI_START";
    public static final String ACTION_STOP = "com.wumin.virtualui.action.UI_STOP";
    public static final String EXTRA_SCRIPT_PATH = "script_path";
    public static final String EXTRA_DEBUG = "debug";
    public static final String EXTRA_REQUEST_ID = "request_id";
    public static final String EXTRA_WIDTH = "width";
    public static final String EXTRA_HEIGHT = "height";
    public static final String EXTRA_DPI = "dpi";

    private static volatile boolean sStarting;

    /** 服务已创建但 onStartCommand 还没登记 pending：status 要把它当作「有会话正在启动」。 */
    static boolean isStarting() {
        return sStarting;
    }

    static String serviceClassForMode(String mode) {
        return VirtualUiDebug.MODE_VIRTUAL.equals(mode)
                ? "com.wumin.virtualui.VirtualUiDebugService"
                : "com.wumin.virtualui.FloatingUiDebugService";
    }

    private UiDebugServer server;
    private File tokenFile;
    private boolean serverReady;
    private UiDebugSessionManager.Mode mode;

    protected abstract UiDebugSessionManager.Mode createMode();

    protected abstract int notificationId();

    @Override
    public void onCreate() {
        super.onCreate();
        sStarting = true;
        mode = createMode();
        UiDebugSessionManager.get().install(mode);
        server = new UiDebugServer();
        String token = UUID.randomUUID().toString();
        tokenFile = new File(getFilesDir(), UiDebugServer.TOKEN_FILE);
        try {
            server.start(token);
            serverReady = true;
            try (FileOutputStream out = new FileOutputStream(tokenFile)) {
                out.write(token.getBytes(StandardCharsets.UTF_8));
            } catch (Throwable t) {
                VirtualUiLog.warn("写调试令牌失败: " + t);
            }
        } catch (Throwable t) {
            serverReady = false;
            VirtualUiLog.error("调试 socket 启动失败（端口 " + UiDebugServer.PORT + " 被占用？）", t);
        }
        UiDebugSessionManager.get().setIdleListener(() -> {
            VirtualUiLog.record("没有 UI 调试会话，停止调试服务");
            stopSelf();
        });
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        enterTransientForeground();
        if (!serverReady) {
            String path = intent == null ? "" : intent.getStringExtra(EXTRA_SCRIPT_PATH);
            String rid = intent == null ? "" : intent.getStringExtra(EXTRA_REQUEST_ID);
            String err = "调试服务绑定调试端口失败（另一个 UI 调试会话正在运行？）";
            VirtualUiLog.error("未拥有调试 socket，放弃本次启动: " + err, null);
            UiDebugTerminalState.write(getApplicationContext(), "", path == null ? "" : path,
                    rid == null ? "" : rid, System.currentTimeMillis(), err);
            sStarting = false;
            stopSelf();
            return START_NOT_STICKY;
        }
        String action = intent == null ? null : intent.getAction();
        UiDebugSessionManager manager = UiDebugSessionManager.get();
        if (ACTION_START.equals(action)) {
            String path = intent.getStringExtra(EXTRA_SCRIPT_PATH);
            boolean debug = intent.getBooleanExtra(EXTRA_DEBUG, false);
            if (path == null || path.trim().isEmpty()) {
                VirtualUiLog.error("ACTION_START 缺少 script_path", null);
            } else {
                manager.requestStart(this, path, debug, intent.getStringExtra(EXTRA_REQUEST_ID),
                        intent.getIntExtra(EXTRA_WIDTH, 0), intent.getIntExtra(EXTRA_HEIGHT, 0),
                        intent.getIntExtra(EXTRA_DPI, 0));
            }
        } else if (ACTION_STOP.equals(action)) {
            manager.requestStopCurrent("service-stop");
        } else {
            VirtualUiLog.warn("调试服务未知 action: " + action);
        }
        sStarting = false;
        return START_NOT_STICKY;
    }

    private void enterTransientForeground() {
        try {
            Notification n = ServiceNotificationCenter.build(this);
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(notificationId(), n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(notificationId(), n);
            }
        } catch (Throwable t) {
            VirtualUiLog.warn("startForeground 失败: " + t);
        }
        try {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onDestroy() {
        sStarting = false;
        UiDebugSessionManager manager = UiDebugSessionManager.get();
        manager.setIdleListener(null);
        manager.requestStopCurrent("service-destroy");
        if (server != null) {
            server.stop();
        }
        if (serverReady && tokenFile != null) {
            // 只有成功 bind 并写过令牌的服务才能删：bind 失败的服务不能删掉 winner 的 token。
            //noinspection ResultOfMethodCallIgnored
            tokenFile.delete();
        }
        super.onDestroy();
        if (mode != null && mode.shouldKillWhenIdle()) {
            VirtualUiLog.record("调试服务销毁，结束 " + mode.id() + " 进程（每次运行新解释器）");
            android.os.Process.killProcess(android.os.Process.myPid());
        } else {
            VirtualUiLog.record("调试服务销毁：仍有其它 UI 宿主在运行，保留本进程");
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
