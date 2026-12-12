package com.wumin.automation.scheduler;

import android.content.Context;
import com.wumin.logger.AppLog;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 定时/事件触发器存储：/sdcard/PYScripts/triggers.json
 *
 * <pre>{"triggers":[
 *   {"id":"t1","script":"/sdcard/PYScripts/a.py","type":"interval","value":3600,
 *    "enabled":true,"last_run":0,"next_run":0,"event_filter":""}
 * ]}</pre>
 *
 * type: interval（秒）| daily（"08:00,18:30"）| event（screen_on/charging/network/...）
 */
public final class TriggerStore {

    private static final String TAG = "TriggerStore";
    private static final String PATH = "/sdcard/PYScripts/triggers.json";
    private static final Object LOCK = new Object();

    private TriggerStore() {}

    public static File file() {
        return new File(PATH);
    }

    public static JSONArray load(Context context) {
        synchronized (LOCK) {
            try {
                File f = file();
                if (!f.isFile()) return new JSONArray();
                byte[] buf = new byte[(int) f.length()];
                try (FileInputStream in = new FileInputStream(f)) {
                    int off = 0;
                    while (off < buf.length) {
                        int n = in.read(buf, off, buf.length - off);
                        if (n <= 0) break;
                        off += n;
                    }
                }
                JSONObject root = new JSONObject(new String(buf, StandardCharsets.UTF_8));
                JSONArray arr = root.optJSONArray("triggers");
                return arr == null ? new JSONArray() : arr;
            } catch (Exception e) {
                AppLog.w(TAG, "load failed", e);
                return new JSONArray();
            }
        }
    }

    public static void save(Context context, JSONArray triggers) {
        synchronized (LOCK) {
            try {
                JSONObject root = new JSONObject();
                root.put("triggers", triggers == null ? new JSONArray() : triggers);
                File f = file();
                File parent = f.getParentFile();
                if (parent != null && !parent.isDirectory()) parent.mkdirs();
                try (FileOutputStream out = new FileOutputStream(f)) {
                    out.write(root.toString(2).getBytes(StandardCharsets.UTF_8));
                }
            } catch (Exception e) {
                AppLog.w(TAG, "save failed", e);
            }
        }
    }

    public static JSONObject find(JSONArray triggers, String id) {
        if (id == null) return null;
        for (int i = 0; i < triggers.length(); i++) {
            JSONObject t = triggers.optJSONObject(i);
            if (t != null && id.equals(t.optString("id"))) return t;
        }
        return null;
    }

    public static JSONArray upsert(Context context, JSONObject trigger) {
        synchronized (LOCK) {
            JSONArray arr = load(context);
            String id = trigger.optString("id");
            boolean replaced = false;
            JSONArray out = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject t = arr.optJSONObject(i);
                if (t == null) continue;
                if (id.equals(t.optString("id"))) {
                    out.put(trigger);
                    replaced = true;
                } else {
                    out.put(t);
                }
            }
            if (!replaced) out.put(trigger);
            save(context, out);
            return out;
        }
    }

    public static JSONArray remove(Context context, String id) {
        synchronized (LOCK) {
            JSONArray arr = load(context);
            JSONArray out = new JSONArray();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject t = arr.optJSONObject(i);
                if (t == null) continue;
                if (!id.equals(t.optString("id"))) out.put(t);
            }
            save(context, out);
            return out;
        }
    }

    public static JSONArray clear(Context context) {
        synchronized (LOCK) {
            JSONArray empty = new JSONArray();
            save(context, empty);
            return empty;
        }
    }

    public static int enabledCount(JSONArray triggers) {
        int n = 0;
        for (int i = 0; i < triggers.length(); i++) {
            JSONObject t = triggers.optJSONObject(i);
            if (t != null && t.optBoolean("enabled", true)) n++;
        }
        return n;
    }
}
