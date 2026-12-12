package com.wumin.screen;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.IBinder;
import android.util.Log;

import androidx.core.app.NotificationCompat;

public class ScreenCaptureService extends Service {
    private static final String TAG = "ScreenCaptureService";
    private H264StreamServer mStreamServer;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // 1. 启动前台通知
        createNotificationChannel();
        Notification notification = new NotificationCompat.Builder(this, "wuminpy_service")
                .setContentTitle("WuminPy")
                .setContentText("正在向 VS Code 推送屏幕画面...")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setSilent(true)
                .setOngoing(true)
                .build();

        startForeground(1001, notification);

        int resultCode = intent.getIntExtra("resultCode", 0);
        Intent resultData = intent.getParcelableExtra("resultData");

        if (resultCode != 0 && resultData != null) {
            MediaProjectionManager projectionManager = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
            MediaProjection mediaProjection = projectionManager.getMediaProjection(resultCode, resultData);

            int screenWidth = intent.getIntExtra("screenWidth", 1080);
            int screenHeight = intent.getIntExtra("screenHeight", 2400);
            int screenDensity = intent.getIntExtra("screenDensity", 320);

            int targetWidth = 720;
            int targetHeight = (int) (screenHeight * ((float) targetWidth / screenWidth));

            // 强制 8 字节对齐
            targetHeight = targetHeight - (targetHeight % 8);

            Log.i(TAG, "启动视频流编码: " + targetWidth + "x" + targetHeight);
            mStreamServer = new H264StreamServer(mediaProjection, targetWidth, targetHeight, screenDensity);
            // 只有 LAN 调试模式才允许局域网拉流
            boolean lan = com.wumin.debug.VSCodeDebugServer.getInstance().getCurrentMode()
                    == com.wumin.debug.VSCodeDebugServer.DebugMode.LAN;
            mStreamServer.setBindLoopback(!lan);

            // 🌟 捕获原始分辨率，用于通知 VS Code
            final int origWidth = screenWidth;
            final int origHeight = screenHeight;

            // 🌟 核心修改 3：在这里监听断线和就绪事件
            mStreamServer.setCallback(new H264StreamServer.Callback() {
                @Override
                public void onConnectionLost() {
                    Log.e(TAG, "底层 TCP 已断开（数据线被拔出），自动结束录屏服务...");
                    stopSelf();
                }

                @Override
                public void onServerReady() {
                    // 🌟 服务器已绑定端口后才通知 VS Code，消除竞态条件
                    Log.i(TAG, "H264 服务器已就绪，通知 VS Code");
                    com.wumin.debug.VSCodeDebugServer.getInstance().sendCommandToVSCode("screen_accepted");
                    try {
                        org.json.JSONObject screenInfo = new org.json.JSONObject();
                        screenInfo.put("action", "screen_info");
                        screenInfo.put("width", origWidth);
                        screenInfo.put("height", origHeight);
                        com.wumin.debug.VSCodeDebugServer.getInstance().sendCommandToVSCode(screenInfo);
                    } catch (Exception e) {
                        Log.e(TAG, "构建屏幕信息失败", e);
                    }
                }
            });
            mStreamServer.start();
        }

        // 使用 START_NOT_STICKY，如果服务被系统意外杀掉，不要自动重启（避免后台出没权限弹窗的幽灵进程）
        return START_NOT_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        Log.i(TAG, "录屏服务正在销毁，开始释放所有硬件资源...");

        // 1. 彻底停止推流，释放底层的 MediaCodec 和 VirtualDisplay
        if (mStreamServer != null) {
            mStreamServer.stop();
            mStreamServer = null;
        }

        // 2. 彻底移除前台服务通知
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } else {
            stopForeground(true);
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel("wuminpy_service", "WuminPy 服务", NotificationManager.IMPORTANCE_LOW);
            channel.setShowBadge(false);
            channel.setSound(null, null);
            channel.enableLights(false);
            channel.enableVibration(false);
            getSystemService(NotificationManager.class).createNotificationChannel(channel);
        }
    }
}