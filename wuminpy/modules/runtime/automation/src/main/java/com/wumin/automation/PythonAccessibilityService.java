package com.wumin.automation;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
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
import java.util.ArrayList;
import java.util.List;

public class PythonAccessibilityService extends AccessibilityService implements AccessibilityBridge {
    private static final String TAG = "PythonAutoService";
    private static PythonAccessibilityService instance;

    // 最近无障碍事件环形缓冲（供 Python 侧轮询，实现 events.on 实时回调）
    private static final int MAX_EVENTS = 300;
    private static final ArrayDeque<EventRecord> EVENT_BUFFER = new ArrayDeque<>();
    private static long eventSeq = 0;
    // 受类锁保护：每次 wakeWaiters 递增，用于让长轮询醒来后立即返回而不是继续等到 deadline。
    private static long waitGeneration = 0;

    // 不可变轻量记录：主线程只提取字段并分配该对象，不构造 JSONObject；
    // 仅在实际返回事件时调用 toJson() 序列化。
    private static final class EventRecord {
        final long seq;
        final boolean keyEvent;
        final int type;
        final long ts;
        final String pkg;
        final String cls;
        final String text;
        final String desc;
        final int keycode;
        final int action;

        private EventRecord(long seq, boolean keyEvent, int type, long ts, String pkg, String cls,
                String text, String desc, int keycode, int action) {
            this.seq = seq;
            this.keyEvent = keyEvent;
            this.type = type;
            this.ts = ts;
            this.pkg = pkg;
            this.cls = cls;
            this.text = text;
            this.desc = desc;
            this.keycode = keycode;
            this.action = action;
        }

        // 字段名、取值类型与缺省规则必须与原 JSONObject 构造保持一致。
        JSONObject toJson() {
            JSONObject obj = new JSONObject();
            try {
                if (keyEvent) {
                    obj.put("k", "key");
                    obj.put("type", -1);
                    obj.put("keycode", keycode);
                    obj.put("action", action);
                    obj.put("ts", ts);
                } else {
                    obj.put("k", "a");
                    obj.put("type", type);
                    obj.put("ts", ts);
                    if (pkg != null) obj.put("pkg", pkg);
                    if (cls != null) obj.put("cls", cls);
                    if (text != null) obj.put("text", text);
                    if (desc != null) obj.put("desc", desc);
                }
                obj.put("seq", seq);
            } catch (Exception ignored) {
            }
            return obj;
        }
    }

    private static synchronized void recordAppEvent(int type, long ts, String pkg, String cls,
            String text, String desc) {
        long seq = ++eventSeq;
        try {
            appendLocked(new EventRecord(seq, false, type, ts, pkg, cls, text, desc, 0, 0));
        } catch (Exception ignored) {
        }
        // 仍持类锁：唤醒正在长轮询的事件读取线程；wait 期间它们不占用类锁。
        PythonAccessibilityService.class.notifyAll();
    }

    private static synchronized void recordKeyEvent(int keycode, int action, long ts) {
        long seq = ++eventSeq;
        try {
            appendLocked(new EventRecord(seq, true, -1, ts, null, null, null, null, keycode, action));
        } catch (Exception ignored) {
        }
        PythonAccessibilityService.class.notifyAll();
    }

    // 调用方需持有 PythonAccessibilityService 的类锁（synchronized static 方法）。
    private static void appendLocked(EventRecord record) {
        EVENT_BUFFER.addLast(record);
        while (EVENT_BUFFER.size() > MAX_EVENTS) {
            EVENT_BUFFER.pollFirst();
        }
    }

    public static synchronized JSONArray eventsSince(long sinceSeq, int limit) {
        return toJsonArray(selectLocked(sinceSeq, limit).records);
    }

    public static synchronized long lastEventSeq() {
        return eventSeq;
    }

    // 一次原子快照：events 与 last 取自同一时刻的缓冲状态。
    public static final class EventSnapshot {
        public final JSONArray events;
        public final long last;

        EventSnapshot(JSONArray events, long last) {
            this.events = events;
            this.last = last;
        }
    }

    private static final class EventSelection {
        final List<EventRecord> records;
        final long last;

        EventSelection(List<EventRecord> records, long last) {
            this.records = records;
            this.last = last;
        }
    }

    // 调用方需持有 PythonAccessibilityService 的类锁。
    private static EventSelection selectLocked(long sinceSeq, int limit) {
        int max = limit > 0 ? limit : MAX_EVENTS;
        List<EventRecord> selected = new ArrayList<>();
        for (EventRecord record : EVENT_BUFFER) {
            if (record.seq <= sinceSeq) continue;
            selected.add(record);
            if (selected.size() >= max) break;
        }
        return new EventSelection(selected, eventSeq);
    }

    private static JSONArray toJsonArray(List<EventRecord> records) {
        JSONArray out = new JSONArray();
        for (int i = 0, size = records.size(); i < size; i++) {
            out.put(records.get(i).toJson());
        }
        return out;
    }

    /**
     * 可选长轮询的原子快照：waitMs>0 且当前 eventSeq<=sinceSeq 时在类锁内等待，
     * 直到有新事件、wakeWaiters() 或 deadline；wait 会释放类锁，不阻塞主线程记录事件。
     * 被中断时恢复中断标志并立即返回当前快照。events 列表与 last 对应同一时刻状态。
     */
    public static EventSnapshot eventsSnapshot(long sinceSeq, int limit, long waitMs) {
        if (waitMs > 5000) waitMs = 5000; // 与 IPC 层上限一致，防止无界等待/纳秒换算溢出
        EventSelection selection;
        synchronized (PythonAccessibilityService.class) {
            if (waitMs > 0 && eventSeq <= sinceSeq) {
                long generation = waitGeneration;
                long deadlineNanos = System.nanoTime() + waitMs * 1_000_000L;
                while (eventSeq <= sinceSeq && waitGeneration == generation) {
                    long remainingNanos = deadlineNanos - System.nanoTime();
                    if (remainingNanos <= 0) break;
                    long remainingMillis = remainingNanos / 1_000_000L;
                    if (remainingMillis <= 0) break;
                    try {
                        PythonAccessibilityService.class.wait(remainingMillis);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
            selection = selectLocked(sinceSeq, limit);
        }
        // EventRecord 不可变；在锁外序列化，避免长时间占用类锁阻塞主线程记录事件。
        return new EventSnapshot(toJsonArray(selection.records), selection.last);
    }

    // 服务停止/解绑时唤醒所有长轮询线程，使其立刻返回当前快照而不是挂满 wait_ms。
    public static synchronized void wakeWaiters() {
        waitGeneration++;
        PythonAccessibilityService.class.notifyAll();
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
            long ts = System.currentTimeMillis();
            CharSequence pkgCs = event.getPackageName();
            String pkg = pkgCs != null ? pkgCs.toString() : null;
            CharSequence clsCs = event.getClassName();
            String cls = clsCs != null ? clsCs.toString() : null;
            StringBuilder text = new StringBuilder();
            for (CharSequence cs : event.getText()) {
                if (text.length() > 0) text.append(" | ");
                text.append(cs);
                if (text.length() > 200) break;
            }
            String textValue = text.length() > 0 ? text.toString() : null;
            CharSequence descCs = event.getContentDescription();
            String desc = descCs != null ? descCs.toString() : null;
            recordAppEvent(eventType, ts, pkg, cls, textValue, desc);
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
            int keycode = event.getKeyCode();
            int action = event.getAction();
            long ts = System.currentTimeMillis();
            recordKeyEvent(keycode, action, ts);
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
        IpcCommandHandlersB.releaseKeepScreenOn(); // 服务解绑/销毁时释放常亮 WakeLock
        wakeWaiters(); // 唤醒长轮询中的 get_events 线程，避免服务停止时继续等待
        notifyDisabled();
        instance = null;
        ServiceRegistry.INSTANCE.unregister(AccessibilityBridge.class);
        WaitTaskManager.cancelAll("无障碍服务已断开");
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
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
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
