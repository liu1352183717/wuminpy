package com.wumin.ai;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.os.IBinder;
import android.view.Gravity;
import android.view.WindowManager;

import androidx.core.app.NotificationCompat;

/**
 * AI 悬浮窗服务
 * <p>
 * 在应用上层显示 AI 聊天悬浮窗，使用 TYPE_APPLICATION_OVERLAY。
 * 支持两种模式：
 * - 展开模式：完整聊天界面（可拖动、缩放）
 * - 气泡模式：圆形小气泡（可拖动、点击恢复），带 AI 状态指示灯
 * <p>
 * 最小化时服务保持运行，气泡保留在屏幕上；关闭时服务销毁。
 */
public class AIFloatingService extends Service {

    private WindowManager windowManager;
    private FloatingChatView floatingView;
    private WindowManager.LayoutParams layoutParams;

    private boolean isViewAdded = false;

    @Override
    public void onCreate() {
        super.onCreate();

        // 状态并入全 App 唯一的前台通知，不再自己 startForeground（通知栏只留一条）
        com.wumin.core.ServiceNotificationCenter.attach(this, "ai", "AI 悬浮窗运行中");

        windowManager = (WindowManager) getApplicationContext()
                .getSystemService(Context.WINDOW_SERVICE);
        floatingView = new FloatingChatView(this);

        floatingView.setOnModeChangeListener(new FloatingChatView.OnModeChangeListener() {
            @Override
            public void onMinimize() {
                // 最小化：视图缩成气泡，仍留在屏幕上
                // 不 removeView，气泡模式由 FloatingChatView 内部处理
            }

            @Override
            public void onClose() {
                // 彻底关闭：结束 Service
                stopSelf();
            }
        });

        // 气泡被点击时，展开回大窗
        floatingView.setOnExpandListener(() -> {
            floatingView.expand();
        });

        setupWindowParams();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // 如果视图还没加到屏幕上，加回来
        if (!isViewAdded && floatingView != null) {
            windowManager.addView(floatingView, layoutParams);
            isViewAdded = true;
            // 如果之前是最小化状态，展开它
            if (floatingView.isMinimized()) {
                floatingView.expand();
            }
        } else if (floatingView != null && floatingView.isMinimized()) {
            // 已经在屏幕上但是气泡模式 → 展开
            floatingView.expand();
        }
        return START_NOT_STICKY;
    }

    private void setupWindowParams() {
        int type = WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY;

        layoutParams = new WindowManager.LayoutParams();
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int screenH = getResources().getDisplayMetrics().heightPixels;
        layoutParams.width = (int) (screenW * 0.75);
        layoutParams.height = (int) (screenH * 0.45);

        layoutParams.format = PixelFormat.RGBA_8888;
        layoutParams.type = type;
        layoutParams.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;

        // 居中显示
        layoutParams.gravity = Gravity.TOP | Gravity.START;
        layoutParams.x = (screenW - layoutParams.width) / 2;
        layoutParams.y = (screenH - layoutParams.height) / 2;

        floatingView.setLayoutParams(layoutParams);
    }

    @Override
    public void onDestroy() {
        com.wumin.core.ServiceNotificationCenter.detach(this, "ai");
        if (floatingView != null) {
            floatingView.destroy();
            if (isViewAdded && floatingView.getParent() != null) {
                windowManager.removeView(floatingView);
                isViewAdded = false;
            }
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    public static void start(Context context) {
        context.startService(new Intent(context, AIFloatingService.class));
    }

    public static void stop(Context context) {
        context.stopService(new Intent(context, AIFloatingService.class));
    }
}
