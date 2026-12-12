package com.wumin.automation;

import android.content.Context;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 操作录制：把无障碍事件（点击/输入/滚动/切应用）记成 JSON Lines，
 * 停止时生成可运行的 wumin_auto 脚本。
 */
public final class Recorder {

    private static final String DIR = "/sdcard/PYScripts/recordings";
    private static final Object LOCK = new Object();

    private static boolean recording = false;
    private static String name = "";
    private static long startedAt = 0;
    private static String filePath = "";
    private static long lastTs = 0;
    private static String lastKey = "";
    private static String lastApp = "";
    private static long lastStepTs = 0;
    private static android.os.Handler handler;

    private Recorder() {}

    public static synchronized String start(Context context, String rawName) {
        String real = sanitize(rawName);
        File dir = new File(DIR);
        if (!dir.isDirectory()) dir.mkdirs();
        name = real;
        filePath = new File(dir, real + ".jsonl").getAbsolutePath();
        startedAt = System.currentTimeMillis();
        lastTs = 0;
        lastKey = "";
        recording = true;
        try (FileOutputStream out = new FileOutputStream(filePath, false)) {
            out.write(("{\"a\":\"start\",\"ts\":" + startedAt + "}\n")
                    .getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {
        }
        AutoLog.log("recorder start: " + filePath);
        return filePath;
    }

    public static boolean isRecording() {
        return recording;
    }

    public static String status() {
        JSONObject o = new JSONObject();
        try {
            o.put("recording", recording);
            o.put("name", name);
            o.put("path", filePath);
            o.put("started_at", startedAt);
            o.put("steps", countLines());
        } catch (Exception ignored) {
        }
        return o.toString();
    }

    public static synchronized String stop(Context context) {
        if (!recording) return "{\"ok\":false,\"error\":\"没有在录制\"}";
        recording = false;
        AutoLog.log("recorder stop: " + filePath);
        try {
            List<JSONObject> steps = readSteps();
            String script = ScriptGenerator.generate(name, steps);
            File out = new File("/sdcard/PYScripts", name + ".py");
            try (FileOutputStream fos = new FileOutputStream(out, false)) {
                fos.write(script.getBytes(StandardCharsets.UTF_8));
            }
            JSONObject ret = new JSONObject();
            ret.put("ok", true);
            ret.put("steps", steps.size());
            ret.put("recording", filePath);
            ret.put("script", out.getAbsolutePath());
            return ret.toString();
        } catch (Exception e) {
            try {
                JSONObject ret = new JSONObject();
                ret.put("ok", false);
                ret.put("error", e.toString());
                return ret.toString();
            } catch (Exception ignored) {
                return "{\"ok\":false}";
            }
        }
    }

    /** 服务事件入口；只处理关心的类型，其它直接返回。 */
    public static void onEvent(Context context, AccessibilityEvent event) {
        if (!recording || event == null) return;
        try {
            int type = event.getEventType();
            if (type == AccessibilityEvent.TYPE_TOUCH_INTERACTION_START
                    || type == AccessibilityEvent.TYPE_TOUCH_INTERACTION_END) {
                return;
            }
            if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
                recordAppSwitch(event);
                return;
            }
            if (type != AccessibilityEvent.TYPE_VIEW_CLICKED
                    && type != AccessibilityEvent.TYPE_VIEW_LONG_CLICKED
                    && type != AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
                    && type != AccessibilityEvent.TYPE_VIEW_SCROLLED) {
                return;
            }
            long now = System.currentTimeMillis();
            JSONObject step = new JSONObject();
            step.put("ts", now);

            if (type == AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED) {
                String text = firstText(event);
                if (text == null || text.isEmpty()) return;
                step.put("a", "input");
                step.put("text", text);
            } else if (type == AccessibilityEvent.TYPE_VIEW_SCROLLED) {
                int dy = android.os.Build.VERSION.SDK_INT >= 28 ? event.getScrollDeltaY() : 0;
                int dx = android.os.Build.VERSION.SDK_INT >= 28 ? event.getScrollDeltaX() : 0;
                if (dy == 0 && dx == 0 && event.getScrollY() == 0) return;  // 布局刷新，不是用户滑动
                step.put("a", "scroll");
                step.put("dir", dy > 0 || event.getScrollY() > 0 ? "down" : "up");
            } else {
                step.put("a", type == AccessibilityEvent.TYPE_VIEW_LONG_CLICKED
                        ? "long" : "click");
                String text = firstText(event);
                if (text != null && !text.isEmpty()) step.put("text", text);
                CharSequence desc = event.getContentDescription();
                if (desc != null && desc.length() > 0) step.put("desc", desc.toString());
            }

            AccessibilityNodeInfo source = event.getSource();
            if (source != null) {
                try {
                    CharSequence viewId = source.getViewIdResourceName();
                    if (viewId != null) step.put("id", viewId.toString());
                    if (!step.has("text")) {
                        CharSequence text = source.getText();
                        if (text != null && text.length() > 0) step.put("text", text.toString());
                    }
                    if (!step.has("desc")) {
                        CharSequence desc = source.getContentDescription();
                        if (desc != null && desc.length() > 0) step.put("desc", desc.toString());
                    }
                    android.graphics.Rect rect = new android.graphics.Rect();
                    source.getBoundsInScreen(rect);
                    step.put("x", rect.centerX());
                    step.put("y", rect.centerY());
                    step.put("cls", String.valueOf(source.getClassName()));
                    if (source.isLongClickable()) step.put("lc", true);
                } finally {
                    source.recycle();
                }
            }
            String key = step.optString("a") + "|" + step.optString("text")
                    + "|" + step.optString("desc") + "|" + step.opt("x") + "|" + step.opt("y");
            if (key.equals(lastKey) && now - lastTs < 600) return;  // 同位置连点去重
            lastKey = key;
            lastTs = now;

            synchronized (LOCK) {
                try (FileOutputStream out = new FileOutputStream(filePath, true)) {
                    out.write((step.toString() + "\n").getBytes(StandardCharsets.UTF_8));
                }
            }
        } catch (Exception e) {
            AutoLog.log("recorder event error: " + e);
        }
    }

    /** 前台应用变化：记录一次启动步骤（忽略桌面/系统界面/自己）。 */
    private static void recordAppSwitch(AccessibilityEvent event) {
        try {
            CharSequence pkgCs = event.getPackageName();
            if (pkgCs == null) return;
            final String pkg = pkgCs.toString();
            if (pkg.isEmpty() || pkg.equals("com.android.systemui")
                    || pkg.equals("com.android.launcher") || pkg.contains("launcher")) return;
            if (pkg.equals(lastApp)) return;
            lastApp = pkg;
            if (handler == null) handler = new android.os.Handler(android.os.Looper.getMainLooper());
            // 停留 1.2 秒确认是真正的应用切换，过滤系统中转页/界面重建
            handler.postDelayed(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (!recording || !pkg.equals(lastApp)) return;
                        long now = System.currentTimeMillis();
                        if (now - lastStepTs < 1500) return;
                        lastStepTs = now;
                        JSONObject step = new JSONObject();
                        step.put("a", "app");
                        step.put("package", pkg);
                        step.put("ts", now);
                        synchronized (LOCK) {
                            try (FileOutputStream out = new FileOutputStream(filePath, true)) {
                                out.write((step.toString() + "\n").getBytes(StandardCharsets.UTF_8));
                            }
                        }
                    } catch (Exception ignored) {
                    }
                }
            }, 1200);
        } catch (Exception ignored) {
        }
    }

    private static String firstText(AccessibilityEvent event) {
        try {
            if (event.getText() != null && !event.getText().isEmpty()) {
                CharSequence cs = event.getText().get(0);
                return cs == null ? null : cs.toString();
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static String sanitize(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) {
            s = "record_" + new SimpleDateFormat("MMdd_HHmm", Locale.US).format(new Date());
        }
        return s.replaceAll("[^a-zA-Z0-9_\\-\\u4e00-\\u9fa5]", "_");
    }

    private static List<JSONObject> readSteps() throws Exception {
        List<JSONObject> steps = new ArrayList<>();
        File f = new File(filePath);
        if (!f.isFile()) return steps;
        byte[] data = new byte[(int) f.length()];
        try (java.io.FileInputStream in = new java.io.FileInputStream(f)) {
            int off = 0;
            while (off < data.length) {
                int n = in.read(data, off, data.length - off);
                if (n <= 0) break;
                off += n;
            }
        }
        for (String line : new String(data, StandardCharsets.UTF_8).split("\n")) {
            line = line.trim();
            if (line.isEmpty() || line.contains("\"start\"")) continue;
            try {
                steps.add(new JSONObject(line));
            } catch (Exception ignored) {
            }
        }
        return steps;
    }

    private static int countLines() {
        try {
            return readSteps().size();
        } catch (Exception e) {
            return 0;
        }
    }
}
