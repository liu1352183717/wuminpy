package com.wumin.automation;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.provider.Settings;
import android.accessibilityservice.AccessibilityService;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;
import com.wumin.logger.AppLog;

import com.wumin.core.NotificationFacade;
import com.wumin.core.ServiceRegistry;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayDeque;

public class PythonAccessibilityService extends AccessibilityService implements AccessibilityBridge {
    private static final String TAG = "PythonAutoService";
    private static PythonAccessibilityService instance;

    // 最近无障碍事件环形缓冲（供 Python 侧轮询，实现 events.on 实时回调）
    private static final int MAX_EVENTS = 300;
    private static final ArrayDeque<JSONObject> EVENT_BUFFER = new ArrayDeque<>();
    private static long eventSeq = 0;

    private static synchronized void recordEvent(JSONObject obj, long seq) {
        try {
            obj.put("seq", seq);
            EVENT_BUFFER.addLast(obj);
            while (EVENT_BUFFER.size() > MAX_EVENTS) {
                EVENT_BUFFER.pollFirst();
            }
        } catch (Exception ignored) {
        }
    }

    public static synchronized JSONArray eventsSince(long sinceSeq, int limit) {
        JSONArray out = new JSONArray();
        int max = limit > 0 ? limit : MAX_EVENTS;
        for (JSONObject obj : EVENT_BUFFER) {
            if (obj.optLong("seq", 0) <= sinceSeq) continue;
            out.put(obj);
            if (out.length() >= max) break;
        }
        return out;
    }

    public static synchronized long lastEventSeq() {
        return eventSeq;
    }

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        ServiceRegistry.INSTANCE.register(AccessibilityBridge.class, this);
        AutoLog.init(this);
        AutoLog.log("onServiceConnected pid=" + android.os.Process.myPid());
        AccessibilityHealth.cancelReconnect(this);
        AppLog.i(TAG, "无障碍服务已连接！正在启动本地 IPC 服务器...");

        // 【关键修复】：调用安全启动，这会先清理旧线程，再起新线程
        IpcServerThread.startServer();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        int eventType = event.getEventType();

        // 操作录制：优先采集，不阻塞原有事件缓冲
        try {
            if (Recorder.isRecording()) Recorder.onEvent(this, event);
        } catch (Throwable ignored) {
        }

        try {
            JSONObject obj = new JSONObject();
            obj.put("k", "a");
            obj.put("type", eventType);
            obj.put("ts", System.currentTimeMillis());
            if (event.getPackageName() != null) obj.put("pkg", event.getPackageName().toString());
            if (event.getClassName() != null) obj.put("cls", event.getClassName().toString());
            StringBuilder text = new StringBuilder();
            for (CharSequence cs : event.getText()) {
                if (text.length() > 0) text.append(" | ");
                text.append(cs);
                if (text.length() > 200) break;
            }
            if (text.length() > 0) obj.put("text", text.toString());
            if (event.getContentDescription() != null) {
                obj.put("desc", event.getContentDescription().toString());
            }
            recordEvent(obj, ++eventSeq);
        } catch (Exception ignored) {
        }

        if (eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            NodeCacheManager.clearCache();
        }

        WaitTaskManager.onScreenChanged();
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        AppLog.i(TAG, "onKeyEvent keycode=" + event.getKeyCode() + " action=" + event.getAction());
        try {
            JSONObject obj = new JSONObject();
            obj.put("k", "key");
            obj.put("type", -1);
            obj.put("keycode", event.getKeyCode());
            obj.put("action", event.getAction());
            obj.put("ts", System.currentTimeMillis());
            recordEvent(obj, ++eventSeq);
        } catch (Exception ignored) {
        }
        if (event.getAction() == KeyEvent.ACTION_UP) {
            if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                if (InspectorBridge.isInspecting()) {
                    InspectorBridge.stop();
                    return true;
                }
            }
        }
        return super.onKeyEvent(event);
    }

    // ================== 【新增生命周期管理】 ==================

    @Override
    public boolean onUnbind(Intent intent) {
        AppLog.i(TAG, "无障碍服务被系统解绑（可能被强杀或手动关闭）");
        AutoLog.log("onUnbind pid=" + android.os.Process.myPid());
        cleanup();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        AppLog.i(TAG, "无障碍服务进程被销毁");
        AutoLog.log("onDestroy pid=" + android.os.Process.myPid());
        cleanup();
        super.onDestroy();
    }

    private void cleanup() {
        notifyDisabled();
        instance = null;
        ServiceRegistry.INSTANCE.unregister(AccessibilityBridge.class);
        NodeCacheManager.clearCache();
        InspectorBridge.stop(); // 强制关闭可能残留的审查器
        IpcServerThread.stopServer(); // 强制断开并释放底层的 Socket 端口！
    }

    @Override
    public void onInterrupt() {
        AppLog.e(TAG, "无障碍服务被系统中断！");
        AutoLog.log("onInterrupt pid=" + android.os.Process.myPid());
        notifyDisabled();
    }

    /** 无障碍被关掉/强杀时提醒用户；设置里还开着说明是系统重绑，不打扰。 */
    private void notifyDisabled() {
        try {
            if (AccessibilityHealth.enabledInSettings(this)) {
                AutoLog.log("skip notifyDisabled: still enabled in settings");
                return;
            }
            NotificationManager nm =
                    (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm == null) return;
            String channelId = "wumin_auto_status";
            NotificationFacade.createChannel(this, channelId, "无障碍状态",
                    NotificationManager.IMPORTANCE_DEFAULT);
            Intent open = new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS);
            open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                flags |= PendingIntent.FLAG_IMMUTABLE;
            }
            PendingIntent pending = PendingIntent.getActivity(this, 0, open, flags);
            Notification.Builder builder = NotificationFacade.builder(this, channelId);
            builder.setSmallIcon(android.R.drawable.ic_dialog_alert)
                    .setContentTitle("WuminPy 无障碍已断开")
                    .setContentText("自动化脚本会失效，点此重新开启")
                    .setContentIntent(pending)
                    .setAutoCancel(true);
            nm.notify(1001, builder.build());
        } catch (Exception e) {
            AppLog.w(TAG, "无障碍断连通知发送失败", e);
        }
    }

    @Override
    public Context context() {
        return this;
    }

    public static PythonAccessibilityService getInstance() {
        return instance;
    }
}
