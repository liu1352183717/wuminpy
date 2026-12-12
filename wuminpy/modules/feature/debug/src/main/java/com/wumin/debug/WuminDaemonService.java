package com.wumin.debug;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.IBinder;
import android.os.PowerManager;
import android.util.Log;

import androidx.core.app.NotificationCompat;

import com.wumin.debug.R;

public class WuminDaemonService extends Service {
    private static final String TAG = "WuminDaemon";
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;

    @SuppressLint("WakelockTimeout")
    @Override
    public void onCreate() {
        super.onCreate();
        Log.i(TAG, "保活服务启动，准备申请系统锁...");

        // 1. 创建前台通知
        createNotificationChannel();
        Notification notification = new NotificationCompat.Builder(this, "wuminpy_service")
                .setContentTitle("WuminPy")
                .setContentText("保持与 VS Code 的网络通信...")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setOngoing(true)
                .setSilent(true)
                .setCategory(Notification.CATEGORY_SERVICE)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .build();
        // 启动为前台服务
        startForeground(10086, notification);

        // 2. 获取 CPU 唤醒锁 (保证息屏后线程继续跑)
        PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "WuminPy::CpuWakeLock");
            wakeLock.acquire();
        }

        // 3. 获取 Wi-Fi 锁 (保证息屏后局域网不断连)
        WifiManager wm = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wm != null) {
            wifiLock = wm.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "WuminPy::WifiLock");
            wifiLock.acquire();
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        // 返回 START_STICKY，万一被杀，系统内存空余时会自动把它拉活
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        Log.i(TAG, "保活服务退出，释放系统锁...");
        if (wakeLock != null && wakeLock.isHeld()) wakeLock.release();
        if (wifiLock != null && wifiLock.isHeld()) wifiLock.release();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    //    private void createNotificationChannel() {
//        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
//            NotificationChannel channel = new NotificationChannel(
//                    "wumin_daemon",
//                    "WuminPy 后台保活",
//                    NotificationManager.IMPORTANCE_LOW
//            );
//            channel.setDescription("用于保持 VS Code 电脑端网络连接不断开");
//            NotificationManager manager = getSystemService(NotificationManager.class);
//            if (manager != null) manager.createNotificationChannel(channel);
//        }
//    }
    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager == null) return;

            NotificationChannel channel = new NotificationChannel(
                    "wuminpy_service",
                    "WuminPy 服务",
                    NotificationManager.IMPORTANCE_LOW
            );
            channel.setDescription("WuminPy 后台服务通知");
            channel.setShowBadge(false);
            channel.setSound(null, null);
            channel.enableLights(false);
            channel.enableVibration(false);
            manager.createNotificationChannel(channel);
        }
    }
}
