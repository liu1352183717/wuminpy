package com.wumin.automation.scheduler;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.provider.Settings;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.TextView;
import android.widget.Toast;

import com.wumin.automation.Recorder;

/**
 * 悬浮录制按钮：一个可拖动的小圆点，点一下开始录制，再点一下停止并生成脚本。
 * 不再需要来回切到 App 页面。
 */
public class RecordFloatyService extends Service {

    private static final String CHANNEL_ID = "wumin_record";
    private static final int NOTIFY_ID = 2201;
    private static volatile boolean running = false;

    private WindowManager windowManager;
    private TextView button;
    private WindowManager.LayoutParams params;
    private final Handler handler = new Handler(Looper.getMainLooper());

    public static void start(Context context) {
        try {
            Intent intent = new Intent(context, RecordFloatyService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent);
            } else {
                context.startService(intent);
            }
        } catch (Exception ignored) {
        }
    }

    public static void stop(Context context) {
        try {
            context.stopService(new Intent(context, RecordFloatyService.class));
        } catch (Exception ignored) {
        }
    }

    public static boolean isRunning() {
        return running;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        createChannel();
        try {
            startForeground(NOTIFY_ID, buildNotification());
        } catch (Exception ignored) {
        }
        if (!Settings.canDrawOverlays(this)) {
            toast("请先授予悬浮窗权限");
            stopSelf();
            return;
        }
        showButton();
        handler.postDelayed(syncTask, 800);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        handler.removeCallbacksAndMessages(null);
        removeButton();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private final Runnable syncTask = new Runnable() {
        @Override
        public void run() {
            updateLook();
            handler.postDelayed(this, 800);
        }
    };

    private void showButton() {
        windowManager = (WindowManager) getSystemService(Context.WINDOW_SERVICE);
        if (windowManager == null) {
            stopSelf();
            return;
        }
        button = new TextView(this);
        button.setTextSize(17);
        button.setTextColor(Color.WHITE);
        button.setGravity(Gravity.CENTER);
        button.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        params = new WindowManager.LayoutParams(
                dp(58), dp(58),
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.START;
        params.x = dp(12);
        params.y = dp(320);
        button.setOnTouchListener(new DragTapListener());
        try {
            windowManager.addView(button, params);
        } catch (Exception e) {
            toast("悬浮按钮创建失败: " + e.getMessage());
            stopSelf();
            return;
        }
        updateLook();
    }

    private void removeButton() {
        try {
            if (button != null && windowManager != null) windowManager.removeView(button);
        } catch (Exception ignored) {
        }
        button = null;
    }

    private void updateLook() {
        if (button == null) return;
        boolean recording = Recorder.isRecording();
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(recording ? Color.parseColor("#E53935") : Color.parseColor("#2979FF"));
        bg.setStroke(dp(2), Color.WHITE);
        button.setBackground(bg);
        button.setText(recording ? "停" : "录");
    }

    private void toggleRecording() {
        if (Recorder.isRecording()) {
            String result = Recorder.stop(this);
            try {
                org.json.JSONObject o = new org.json.JSONObject(result);
                Toast.makeText(this,
                        o.optBoolean("ok") ? "已生成 " + o.optString("script")
                                : "停止失败: " + o.optString("error"),
                        Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                toast(result);
            }
        } else {
            Recorder.start(this, "");
            toast("开始录制，操作手机后点红色按钮停止");
        }
        updateLook();
    }

    private final class DragTapListener implements View.OnTouchListener {
        private int downX, downY, startX, startY;
        private boolean moved;

        @Override
        public boolean onTouch(View v, MotionEvent event) {
            switch (event.getAction()) {
                case MotionEvent.ACTION_DOWN:
                    downX = (int) event.getRawX();
                    downY = (int) event.getRawY();
                    startX = params.x;
                    startY = params.y;
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    int dx = (int) event.getRawX() - downX;
                    int dy = (int) event.getRawY() - downY;
                    if (Math.abs(dx) > dp(6) || Math.abs(dy) > dp(6)) moved = true;
                    params.x = startX + dx;
                    params.y = startY + dy;
                    try {
                        windowManager.updateViewLayout(button, params);
                    } catch (Exception ignored) {
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!moved) toggleRecording();
                    return true;
                default:
                    return false;
            }
        }
    }

    private void toast(String text) {
        try {
            Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
        } catch (Exception ignored) {
        }
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm =
                (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "录制控制", NotificationManager.IMPORTANCE_LOW);
        channel.setDescription("悬浮录制按钮运行中");
        nm.createNotificationChannel(channel);
    }

    private Notification buildNotification() {
        PendingIntent pending = null;
        try {
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            pending = PendingIntent.getActivity(this, 0,
                    new Intent().setClassName(this, "com.wumin.wuminpy.MainActivity"), flags);
        } catch (Exception ignored) {
        }
        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(this, CHANNEL_ID)
                : new Notification.Builder(this);
        builder.setSmallIcon(android.R.drawable.presence_video_online)
                .setContentTitle("悬浮录制")
                .setContentText("点悬浮按钮开始/停止录制")
                .setOngoing(true);
        if (pending != null) builder.setContentIntent(pending);
        return builder.build();
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }
}
