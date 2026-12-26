package com.wumin.automation.scheduler;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import com.wumin.logger.AppLog;

import com.wumin.automation.AutoLog;
import com.wumin.automation.EventCenter;
import com.wumin.core.AppServices;
import com.wumin.python.api.PythonExec;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.Calendar;
import java.util.HashSet;
import java.util.Set;

/**
 * 触发器调度：时间型走 AlarmManager，事件型挂 EventCenter。
 * 不依赖常驻轮询，进程被杀后由 Alarm 或开机广播拉回。
 */
public final class TriggerScheduler {

    private static final String TAG = "TriggerScheduler";
    private static final Object LOCK = new Object();
    private static boolean eventListenerRegistered = false;

    private TriggerScheduler() {}

    public static void reload(Context context) {
        JSONArray triggers = TriggerStore.load(context);
        scheduleAll(context, triggers);
        registerEventListener(context);
        TriggerService.sync(context, triggers);
        AutoLog.log("triggers reloaded: " + triggers.length()
                + " total, " + TriggerStore.enabledCount(triggers) + " enabled");
    }

    public static void scheduleAll(Context context, JSONArray triggers) {
        long now = System.currentTimeMillis();
        for (int i = 0; i < triggers.length(); i++) {
            JSONObject t = triggers.optJSONObject(i);
            if (t == null || !t.optBoolean("enabled", true)) continue;
            if (isEvent(t)) continue;
            if (t.optLong("next_run", 0) <= now) {
                t.optLong("next_run", 0);
                try {
                    t.put("next_run", computeNext(t, now));
                } catch (Exception ignored) {
                }
            }
            scheduleOne(context, t);
        }
        TriggerStore.save(context, triggers);
    }

    private static boolean isEvent(JSONObject t) {
        return "event".equals(t.optString("type", "interval"));
    }

    public static long computeNext(JSONObject t, long now) {
        String type = t.optString("type", "interval");
        try {
            if ("interval".equals(type)) {
                long seconds = Math.max(5, t.optLong("value", 60));
                long last = t.optLong("last_run", 0);
                // 首次：从现在起算一个间隔；之后按上次执行时间累加
                return last <= 0 ? now + seconds * 1000 : Math.max(now, last + seconds * 1000);
            }
            if ("daily".equals(type)) {
                String[] times = t.optString("value", "").split(",");
                long best = Long.MAX_VALUE;
                for (String item : times) {
                    String[] hm = item.trim().split(":");
                    if (hm.length != 2) continue;
                    int hour = Integer.parseInt(hm[0].trim());
                    int minute = Integer.parseInt(hm[1].trim());
                    Calendar candidate = Calendar.getInstance();
                    // 从传入的 now 出发，而不是墙钟时间：调用方都传
                    // System.currentTimeMillis()，所以行为不变；但这样 now
                    // 参数才真正生效，也让"明天同一时间"的判定与 now 一致。
                    candidate.setTimeInMillis(now);
                    candidate.set(Calendar.HOUR_OF_DAY, hour);
                    candidate.set(Calendar.MINUTE, minute);
                    candidate.set(Calendar.SECOND, 0);
                    candidate.set(Calendar.MILLISECOND, 0);
                    if (candidate.getTimeInMillis() <= now) {
                        candidate.add(Calendar.DAY_OF_YEAR, 1);
                    }
                    best = Math.min(best, candidate.getTimeInMillis());
                }
                return best == Long.MAX_VALUE ? 0 : best;
            }
        } catch (Exception e) {
            AppLog.w(TAG, "computeNext failed", e);
        }
        return 0;
    }

    private static void scheduleOne(Context context, JSONObject t) {
        try {
            long next = t.optLong("next_run", 0);
            if (next <= 0) return;
            AlarmManager am = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            if (am == null) return;
            PendingIntent pi = pendingIntent(context, t.optString("id"));
            if (pi == null) return;
            boolean exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S
                    || am.canScheduleExactAlarms();
            if (exact) {
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi);
            } else {
                am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi);
            }
        } catch (Exception e) {
            AppLog.w(TAG, "scheduleOne failed", e);
            AutoLog.log("trigger schedule failed: " + e);
        }
    }

    private static PendingIntent pendingIntent(Context context, String id) {
        try {
            Intent intent = new Intent(context, TriggerReceiver.class);
            intent.setAction(TriggerReceiver.ACTION_FIRE);
            intent.putExtra("trigger_id", id);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
            return PendingIntent.getBroadcast(context, id.hashCode(), intent, flags);
        } catch (Exception e) {
            return null;
        }
    }

    /** 立即执行一次（不影响下次计划）。 */
    public static JSONObject runNow(Context context, String id) throws Exception {
        JSONArray triggers = TriggerStore.load(context);
        JSONObject t = TriggerStore.find(triggers, id);
        if (t == null) throw new IllegalArgumentException("trigger not found: " + id);
        return fire(context, t, "manual");
    }

    /** 时钟到点：执行并安排下一次。 */
    public static void onAlarm(Context context, String id) {
        synchronized (LOCK) {
        JSONArray triggers = TriggerStore.load(context);
        JSONObject t = TriggerStore.find(triggers, id);
        if (t == null || !t.optBoolean("enabled", true)) return;
        if (t.optLong("next_run", 0) > System.currentTimeMillis() + 2000) return;  // 还没到点
        try {
            fire(context, t, "alarm");
            t.put("last_run", System.currentTimeMillis());
            t.put("next_run", computeNext(t, System.currentTimeMillis()));
            TriggerStore.save(context, triggers);
            scheduleOne(context, t);
        } catch (Exception e) {
            AutoLog.log("trigger fire failed: " + id + " " + e);
        }
        }
    }

    /** 事件型：匹配类型与过滤词。 */
    private static void registerEventListener(final Context context) {
        if (eventListenerRegistered) return;
        eventListenerRegistered = true;
        EventCenter.addListener("*", new EventCenter.Listener() {
            @Override
            public void onEvent(JSONObject event) {
                try {
                    String type = event.optString("type");
                    JSONArray triggers = TriggerStore.load(context);
                    long now = System.currentTimeMillis();
                    for (int i = 0; i < triggers.length(); i++) {
                        JSONObject t = triggers.optJSONObject(i);
                        if (t == null || !t.optBoolean("enabled", true) || !isEvent(t)) continue;
                        if (!type.equals(t.optString("value"))) continue;
                        String filter = t.optString("event_filter", "");
                        if (!filter.isEmpty()
                                && !event.toString().contains(filter)) continue;
                        t.put("last_run", now);
                        TriggerStore.save(context, triggers);
                        fire(context, t, "event:" + type);
                    }
                } catch (Exception e) {
                    AppLog.w(TAG, "event trigger failed", e);
                }
            }
        });
    }

    public static JSONObject fire(Context context, JSONObject trigger, String reason)
            throws Exception {
        String script = trigger.optString("script", "");
        JSONObject result = new JSONObject();
        result.put("trigger", trigger.optString("id"));
        result.put("script", script);
        result.put("reason", reason);
        if (script.isEmpty()) throw new IllegalArgumentException("script 为空");
        if (!new java.io.File(script).isFile()) {
            result.put("ok", false);
            result.put("error", "脚本不存在: " + script);
            AutoLog.log("trigger missing script: " + script);
            notifyFailure(context, trigger, "脚本不存在: " + script);
            return result;
        }
        final String scriptPath = script;
        final String[] runIdHolder = new String[1];
        final Throwable[] errorHolder = new Throwable[1];
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        Runnable task = () -> {
            try {
                runIdHolder[0] = AppServices.require(PythonExec.class)
                        .runScript(scriptPath, false, PythonExec.TYPE_TRIGGER);
            } catch (Throwable t) {
                errorHolder[0] = t;
            } finally {
                latch.countDown();
            }
        };
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            task.run();
        } else {
            new android.os.Handler(android.os.Looper.getMainLooper()).post(task);
            latch.await(5, java.util.concurrent.TimeUnit.SECONDS);
        }
        if (errorHolder[0] != null) throw new RuntimeException(errorHolder[0]);
        String runId = runIdHolder[0];
        if (runId == null || runId.isEmpty()) {
            result.put("ok", false);
            result.put("error", "进程池已满（BUSY）或任务被拒绝，触发器未能启动脚本");
            AutoLog.log("trigger rejected " + trigger.optString("id") + " -> " + script
                    + " (" + reason + ")");
            notifyFailure(context, trigger, "进程池已满（BUSY），脚本未启动: " + script);
            return result;
        }
        result.put("ok", true);
        result.put("run_id", runId);
        AutoLog.log("trigger fired " + trigger.optString("id") + " -> " + script
                + " (" + reason + ")");
        JSONObject data = new JSONObject();
        data.put("trigger", trigger.optString("id"));
        data.put("script", script);
        EventCenter.emit("trigger_fired", data);
        return result;
    }

    private static void notifyFailure(Context context, JSONObject trigger, String message) {
        try {
            com.wumin.automation.events.EventNotifier.notify(context,
                    "定时任务失败: " + trigger.optString("id"), message);
        } catch (Exception ignored) {
        }
    }

    public static Set<String> enabledIds(JSONArray triggers) {
        Set<String> ids = new HashSet<>();
        for (int i = 0; i < triggers.length(); i++) {
            JSONObject t = triggers.optJSONObject(i);
            if (t != null && t.optBoolean("enabled", true)) ids.add(t.optString("id"));
        }
        return ids;
    }
}
