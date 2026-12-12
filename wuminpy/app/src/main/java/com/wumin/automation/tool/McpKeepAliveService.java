package com.wumin.automation.tool;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import androidx.core.app.NotificationCompat;

import com.wumin.wuminpy.MainActivity;
import com.wumin.wuminpy.R;

/**
 * MCP 常驻：以前 MCP 只活在 App 进程里，进程被系统杀掉后端口就没了。
 * 这里用前台服务把进程保住，并保证 MCP 服务已启动。
 */
public class McpKeepAliveService extends Service {

    private static final String CHANNEL_ID = "mcp_keepalive";
    private static final int NOTIFY_ID = 2001;

    public static void start(Context context) {
        try {
            Intent intent = new Intent(context, McpKeepAliveService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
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
        createChannel();
        try {
            startForeground(NOTIFY_ID, buildNotification());
        } catch (Exception ignored) {
        }
        try {
            AgentServer.start(this);
        } catch (Exception ignored) {
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm =
                (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "MCP 服务", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("保持 MCP 服务在后台可用");
        nm.createNotificationChannel(channel);
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pending = PendingIntent.getActivity(this, 0, open, flags);
        return new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("MCP 服务运行中")
                .setContentText("外部工具可以连接本机 MCP")
                .setContentIntent(pending)
                .setOngoing(true)
                .setPriority(NotificationCompat.PRIORITY_MIN)
                .build();
    }
}
