package com.wumin.automation.scheduler;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

/** Python 侧用的简单门面：入参出参都是字符串/基础类型，避免在 Python 里拼 JSON。 */
public final class TriggerFacade {

    private TriggerFacade() {}

    public static String listJson(Context context) {
        JSONObject o = new JSONObject();
        try {
            JSONArray arr = TriggerStore.load(context);
            o.put("ok", true);
            o.put("count", arr.length());
            o.put("triggers", arr);
        } catch (Exception e) {
            try {
                o.put("ok", false);
                o.put("error", e.toString());
            } catch (Exception ignored) {
            }
        }
        return o.toString();
    }

    public static String add(Context context, String script, String type, String value,
                             String id, boolean enabled, String eventFilter) {
        JSONObject o = new JSONObject();
        try {
            JSONObject t = new JSONObject();
            String realId = (id == null || id.isEmpty())
                    ? "t" + System.currentTimeMillis() : id;
            t.put("id", realId);
            t.put("script", script);
            t.put("type", type);
            t.put("value", value);
            t.put("enabled", enabled);
            t.put("event_filter", eventFilter == null ? "" : eventFilter);
            t.put("last_run", 0);
            t.put("next_run", "event".equals(type) ? 0
                    : TriggerScheduler.computeNext(t, System.currentTimeMillis()));
            TriggerStore.upsert(context, t);
            TriggerScheduler.reload(context);
            o.put("ok", true);
            o.put("trigger", t);
        } catch (Exception e) {
            try {
                o.put("ok", false);
                o.put("error", e.toString());
            } catch (Exception ignored) {
            }
        }
        return o.toString();
    }

    public static String remove(Context context, String id) {
        JSONObject o = new JSONObject();
        try {
            TriggerStore.remove(context, id);
            TriggerScheduler.reload(context);
            o.put("ok", true);
        } catch (Exception e) {
            try {
                o.put("ok", false);
                o.put("error", e.toString());
            } catch (Exception ignored) {
            }
        }
        return o.toString();
    }

    public static String clear(Context context) {
        JSONObject o = new JSONObject();
        try {
            TriggerStore.clear(context);
            TriggerScheduler.reload(context);
            o.put("ok", true);
        } catch (Exception e) {
            try {
                o.put("ok", false);
                o.put("error", e.toString());
            } catch (Exception ignored) {
            }
        }
        return o.toString();
    }

    public static String run(Context context, String id) {
        JSONObject o = new JSONObject();
        try {
            o = TriggerScheduler.runNow(context, id);
            o.put("ok", o.optBoolean("ok", true));
        } catch (Exception e) {
            try {
                o.put("ok", false);
                o.put("error", e.toString());
            } catch (Exception ignored) {
            }
        }
        return o.toString();
    }
}
