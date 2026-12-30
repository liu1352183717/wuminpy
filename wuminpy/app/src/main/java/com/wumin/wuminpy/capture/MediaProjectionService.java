package com.wumin.wuminpy.capture;

import org.json.JSONObject;

import com.wumin.core.NotificationChannels;
import com.wumin.core.NotificationFacade;
import com.wumin.logger.AppLog;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

/**
 * MCP 可选 MediaProjection 通道的宿主前台服务（mediaProjection 类型）。
 *
 * <p>用户授权后由 MainActivity 启动；会话的实际状态在 {@link MediaProjectionSession}。
 * 屏幕捕获/录屏属于系统要求必须持有独立 mediaProjection 前台通知的场景之一。</p>
 */
public class MediaProjectionService extends Service {

    private static final String TAG = "MediaProjectionService";
    public static final int NOTIFICATION_ID = 0x5759;
    private static volatile MediaProjectionService sInstance;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    public static void onSessionEnded() {
        MAIN.post(() -> {
            MediaProjectionService service = sInstance;
            if (service != null) {
                try {
                    service.stopForeground(STOP_FOREGROUND_REMOVE);
                    service.stopSelf();
                } catch (Throwable ignored) {
                }
            }
        });
    }

    public static void noteDenied() {
        MediaProjectionSession.noteDenied();
    }

    public static void refreshNotification() {
        MAIN.post(() -> {
            MediaProjectionService service = sInstance;
            if (service == null) return;
            try {
                NotificationManager nm = service.getSystemService(NotificationManager.class);
                if (nm != null) nm.notify(NOTIFICATION_ID, service.buildNotification());
            } catch (Throwable ignored) {
            }
        });
    }

    @Override
    public void onCreate() {
        super.onCreate();
        sInstance = this;
        NotificationChannels.ensureAll(this);
        startForegroundCompat(buildNotification());
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForegroundCompat(buildNotification());
        if (intent == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        int resultCode = intent.getIntExtra("resultCode", 0);
        Intent resultData = intent.getParcelableExtra("resultData");
        int width = intent.getIntExtra("screenWidth", 0);
        int height = intent.getIntExtra("screenHeight", 0);
        int density = intent.getIntExtra("screenDensity", 0);
        if (resultCode == 0 || resultData == null || width <= 0 || height <= 0) {
            AppLog.w(TAG, "onStartCommand 缺少录屏授权数据");
            MediaProjectionSession.noteDenied();
            stopSelf();
            return START_NOT_STICKY;
        }
        boolean ok = MediaProjectionSession.get().startSession(
                this, resultCode, resultData, width, height, density);
        if (!ok) {
            JSONObject status = MediaProjectionSession.get().status();
            AppLog.w(TAG, "MediaProjection 启动失败: " + status.optString("last_error", ""));
            stopSelf();
            return START_NOT_STICKY;
        }
        refreshNotification();
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        if (sInstance == this) sInstance = null;
        try {
            MediaProjectionSession.get().release();
        } catch (Throwable ignored) {
        }
        try {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void startForegroundCompat(Notification notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIFICATION_ID, notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            } else {
                startForeground(NOTIFICATION_ID, notification);
            }
        } catch (Throwable t) {
            AppLog.w(TAG, "startForeground 失败: " + t.getMessage());
        }
    }

    private Notification buildNotification() {
        boolean recording = MediaProjectionSession.get().isActive()
                && MediaProjectionSession.get().status().optBoolean("recording", false);
        String title = recording ? "WuminPy 录屏中" : "WuminPy 屏幕捕获中";
        String text = recording
                ? "MediaProjection 正在录制屏幕（MCP media_projection）"
                : "MCP 可通过 MediaProjection 截取整屏 / 开始录屏";
        return NotificationFacade.ongoing(this, NotificationChannels.SCREEN_CAPTURE,
                title, text, NotificationFacade.openApp(this, null)).build();
    }
}
