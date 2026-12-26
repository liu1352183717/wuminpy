package com.wumin.automation;

import com.wumin.logger.AppLog;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 轻量事件总线：把系统事件（亮屏/充电/网络/通知/前台应用）收进进程内环形缓冲，
 * 供脚本（wumin.util.events）与 MCP 工具等待/查询，也是定时触发器的触发源之一。
 *
 * <p>所有事件都是 JSON：{"seq":1,"type":"charging","ts":...,"data":{...}}。</p>
 */
public final class EventCenter {

    private static final String TAG = "EventCenter";
    private static final int MAX_EVENTS = 200;
    private static final Object LOCK = new Object();

    private static final List<JSONObject> BUFFER = new ArrayList<>();
    private static long sequence = 0;

    public interface Listener {
        void onEvent(JSONObject event);
    }

    private static final Map<String, List<Listener>> LISTENERS = new HashMap<>();

    private EventCenter() {}

    /** 发布事件；type 形如 screen_on / charging / network / notification / ui。 */
    public static void emit(String type, JSONObject data) {
        JSONObject event = new JSONObject();
        try {
            synchronized (LOCK) {
                sequence++;
                event.put("seq", sequence);
                event.put("type", type);
                event.put("ts", System.currentTimeMillis());
                if (data != null) event.put("data", data);
                BUFFER.add(event);
                while (BUFFER.size() > MAX_EVENTS) BUFFER.remove(0);
                LOCK.notifyAll();
            }
        } catch (Exception e) {
            AppLog.w(TAG, "emit failed", e);
        }
        if (!"ui".equals(type)) {  // ui 事件太频繁，只进缓冲不写盘
            AutoLog.log("event " + type + " " + (data == null ? "" : data.toString()));
        }
        List<Listener> snapshot = new ArrayList<>();
        synchronized (LISTENERS) {
            List<Listener> exact = LISTENERS.get(type);
            if (exact != null) snapshot.addAll(exact);
            List<Listener> all = LISTENERS.get("*");
            if (all != null) snapshot.addAll(all);
        }
        for (Listener listener : snapshot) {
            try {
                listener.onEvent(event);
            } catch (Exception e) {
                AppLog.w(TAG, "listener failed", e);
            }
        }
    }

    public static void addListener(String type, Listener listener) {
        synchronized (LISTENERS) {
            LISTENERS.computeIfAbsent(type, k -> new ArrayList<>()).add(listener);
        }
    }

    public static void removeListener(String type, Listener listener) {
        synchronized (LISTENERS) {
            List<Listener> list = LISTENERS.get(type);
            if (list != null) list.remove(listener);
        }
    }

    /** 最近事件，可按类型过滤。 */
    public static JSONArray recent(String type, int limit) {
        JSONArray out = new JSONArray();
        synchronized (LOCK) {
            for (int i = BUFFER.size() - 1; i >= 0 && out.length() < limit; i--) {
                JSONObject e = BUFFER.get(i);
                if (type == null || type.isEmpty() || type.equals(e.optString("type"))) {
                    out.put(e);
                }
            }
        }
        // 返回时间正序
        JSONArray ordered = new JSONArray();
        for (int i = out.length() - 1; i >= 0; i--) ordered.put(out.optJSONObject(i));
        return ordered;
    }

    /**
     * 等待事件：type 为空表示任意事件；超时返回 null。
     * sinceSeq<=0 时直接返回缓冲中最近一条匹配事件（测试/轮询友好），
     * 否则只返回 seq 更大的新事件。
     */
    public static JSONObject waitFor(String type, long timeoutMs, long sinceSeq) {
        long end = System.currentTimeMillis() + Math.max(0, timeoutMs);
        synchronized (LOCK) {
            while (true) {
                for (int i = BUFFER.size() - 1; i >= 0; i--) {
                    JSONObject e = BUFFER.get(i);
                    if (type != null && !type.isEmpty() && !type.equals(e.optString("type"))) {
                        continue;
                    }
                    if (sinceSeq <= 0 || e.optLong("seq") > sinceSeq) return e;
                }
                long remain = end - System.currentTimeMillis();
                if (remain <= 0) return null;
                try {
                    LOCK.wait(Math.min(remain, 500));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            }
        }
    }

    public static JSONObject waitFor(String type, long timeoutMs) {
        return waitFor(type, timeoutMs, 0);
    }

    public static long currentSeq() {
        synchronized (LOCK) {
            return sequence;
        }
    }
}
