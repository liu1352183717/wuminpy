package com.wumin.wuminpy.debug;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.ref.WeakReference;
import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.TimeUnit;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONObject;

import com.wumin.core.debug.AppDebug;
import com.wumin.core.debug.DebugActionProvider;
import com.wumin.core.debug.DebugProviderRegistry;
import com.wumin.core.debug.DebugStateProvider;
import com.wumin.core.debug.DebugViewAdapter;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.Window;
import android.widget.TextView;
import androidx.activity.ComponentActivity;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * 主 App 进程内调试桥：Activity 感知、通用 View 树/动作、状态聚合和截图。
 *
 * <p>不依赖无障碍或具体页面类；所有标准界面自动进入感知范围。</p>
 */
public final class AppDebugHub implements AppDebug, DebugProviderRegistry {
    private static final int MAX_TEXT_CHARS = 500;
    private static final String SHOT_DIR = "/sdcard/Download/DSH-Go/shots";

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Object activityLock = new Object();
    private final LinkedList<WeakReference<Activity>> liveActivities = new LinkedList<>();
    private WeakReference<Activity> resumedRef = new WeakReference<>(null);
    private WeakReference<Activity> lastRef = new WeakReference<>(null);
    private final Object eventLock = new Object();
    private final ArrayDeque<JSONObject> lifecycleEvents = new ArrayDeque<>();
    private long eventSeq;
    private static final int MAX_LIFECYCLE_EVENTS = 200;

    private final CopyOnWriteArrayList<DebugStateProvider> stateProviders =
            new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<DebugActionProvider> actionProviders =
            new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<DebugViewAdapter> viewAdapters =
            new CopyOnWriteArrayList<>();
    private final AppActionRecorder recorder;

    public AppDebugHub(Context context) {
        this.appContext = context.getApplicationContext();
        this.recorder = new AppActionRecorder(this, appContext);
        registerActivityCallbacks();
        AppDebugProviders.registerBuiltins(this, appContext);
        registerActionProvider(recorder);
    }

    @Override
    public boolean isSupported(Context context) {
        return true;
    }

    @Override
    public void onDebugEnabledChanged(Context context, boolean enabled) {
        if (!enabled) {
            recorder.setDebugEnabled(false);
            return;
        }
        recorder.setDebugEnabled(true);
        Activity activity = currentActivity();
        if (activity != null) recorder.attachWindow(activity);
    }

    @Override
    public void registerStateProvider(DebugStateProvider provider) {
        if (provider != null) stateProviders.add(provider);
    }

    @Override
    public void registerActionProvider(DebugActionProvider provider) {
        if (provider != null) actionProviders.add(provider);
    }

    @Override
    public void registerViewAdapter(DebugViewAdapter adapter) {
        if (adapter != null) viewAdapters.add(adapter);
    }

    // ================= Activity 感知 =================

    private void registerActivityCallbacks() {
        if (!(appContext instanceof Application)) return;
        ((Application) appContext).registerActivityLifecycleCallbacks(
                new Application.ActivityLifecycleCallbacks() {
                    @Override public void onActivityCreated(@NonNull Activity activity,
                                                            @Nullable Bundle savedInstanceState) {
                        synchronized (activityLock) {
                            pruneLocked();
                            liveActivities.add(new WeakReference<>(activity));
                            trimLocked();
                        }
                        recordEvent("created", activity);
                    }

                    @Override public void onActivityStarted(@NonNull Activity activity) {
                        recordEvent("started", activity);
                    }

                    @Override public void onActivityResumed(@NonNull Activity activity) {
                        synchronized (activityLock) {
                            WeakReference<Activity> ref = new WeakReference<>(activity);
                            resumedRef = ref;
                            lastRef = ref;
                            pruneLocked();
                            boolean present = false;
                            for (WeakReference<Activity> item : liveActivities) {
                                if (item.get() == activity) {
                                    present = true;
                                    break;
                                }
                            }
                            if (!present) liveActivities.add(ref);
                        }
                        recorder.attachWindow(activity);
                        recordEvent("resumed", activity);
                    }

                    @Override public void onActivityPaused(@NonNull Activity activity) {
                        synchronized (activityLock) {
                            if (resumedRef.get() == activity) {
                                resumedRef = new WeakReference<>(null);
                            }
                            if (lastRef.get() == activity) {
                                lastRef = new WeakReference<>(activity);
                            }
                        }
                        recordEvent("paused", activity);
                    }

                    @Override public void onActivityStopped(@NonNull Activity activity) {
                        recordEvent("stopped", activity);
                    }

                    @Override public void onActivitySaveInstanceState(@NonNull Activity activity,
                                                                      @NonNull Bundle outState) {
                    }

                    @Override public void onActivityDestroyed(@NonNull Activity activity) {
                        synchronized (activityLock) {
                            if (resumedRef.get() == activity) resumedRef = new WeakReference<>(null);
                            if (lastRef.get() == activity) lastRef = new WeakReference<>(null);
                            pruneLocked();
                            for (int i = liveActivities.size() - 1; i >= 0; i--) {
                                Activity item = liveActivities.get(i).get();
                                if (item == null || item == activity) liveActivities.remove(i);
                            }
                        }
                        recordEvent("destroyed", activity);
                    }
                });
    }

    private void recordEvent(String type, Activity activity) {
        try {
            JSONObject event = new JSONObject();
            synchronized (eventLock) {
                eventSeq++;
                event.put("seq", eventSeq);
                event.put("ts", System.currentTimeMillis());
                event.put("type", type);
                event.put("activity", activity == null ? "" : activity.getClass().getName());
                lifecycleEvents.addLast(event);
                while (lifecycleEvents.size() > MAX_LIFECYCLE_EVENTS) {
                    lifecycleEvents.removeFirst();
                }
                eventLock.notifyAll();
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public String events(Context context, String optionsJson) throws Exception {
        JSONObject args = parseObject(optionsJson);
        long since = Math.max(0L, args.optLong("since_seq", 0L));
        long waitMs = Math.max(0L, Math.min(30_000L, args.optLong("wait_ms", 0L)));
        int limit = clamp(args.optInt("limit", 100), 1, 200);
        Set<String> types = parseSections(args.opt("types"));
        long started = System.currentTimeMillis();
        synchronized (eventLock) {
            long deadline = started + waitMs;
            while (true) {
                List<JSONObject> matched = new ArrayList<>();
                for (JSONObject event : lifecycleEvents) {
                    long seq = event.optLong("seq", 0L);
                    if (seq <= since) continue;
                    if (!types.isEmpty() && !types.contains(event.optString("type", ""))) continue;
                    matched.add(event);
                    if (matched.size() >= limit) break;
                }
                if (!matched.isEmpty() || waitMs <= 0) {
                    return eventsPayload(matched, since, started, false).toString();
                }
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) {
                    return eventsPayload(matched, since, started, true).toString();
                }
                try {
                    eventLock.wait(Math.min(remaining, 1000L));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return eventsPayload(matched, since, started, true).toString();
                }
            }
        }
    }

    private JSONObject eventsPayload(List<JSONObject> matched, long since,
                                     long startedMs, boolean timedOut) throws Exception {
        JSONObject out = new JSONObject();
        JSONArray array = new JSONArray();
        long lastSeq = since;
        for (JSONObject event : matched) {
            array.put(event);
            lastSeq = Math.max(lastSeq, event.optLong("seq", since));
        }
        synchronized (eventLock) {
            out.put("ok", true);
            out.put("events", array);
            out.put("count", array.length());
            out.put("latest_seq", eventSeq);
            out.put("next_seq", matched.isEmpty() ? Math.max(since, eventSeq) : lastSeq);
            out.put("has_more", eventSeq > (matched.isEmpty() ? since : lastSeq));
        }
        out.put("timed_out", timedOut);
        out.put("elapsed_ms", System.currentTimeMillis() - startedMs);
        return out;
    }

    private void pruneLocked() {
        for (int i = liveActivities.size() - 1; i >= 0; i--) {
            Activity activity = liveActivities.get(i).get();
            if (activity == null || activity.isDestroyed()) liveActivities.remove(i);
        }
    }

    private void trimLocked() {
        while (liveActivities.size() > 32) liveActivities.removeFirst();
    }

    private Activity currentActivityLocked() {
        pruneLocked();
        Activity resumed = resumedRef.get();
        if (valid(resumed)) return resumed;
        Activity last = lastRef.get();
        if (valid(last)) return last;
        for (int i = liveActivities.size() - 1; i >= 0; i--) {
            Activity activity = liveActivities.get(i).get();
            if (valid(activity)) return activity;
        }
        return null;
    }

    private static boolean valid(Activity activity) {
        return activity != null && !activity.isFinishing() && !activity.isDestroyed();
    }

    Activity currentActivity() {
        synchronized (activityLock) {
            return currentActivityLocked();
        }
    }

    /** 给 activity state provider 用的快照；不访问任何具体 Activity 类。 */
    public Map<String, Object> activitySnapshot() {
        Map<String, Object> out = new LinkedHashMap<>();
        List<Map<String, Object>> items = new ArrayList<>();
        synchronized (activityLock) {
            pruneLocked();
            Activity resumed = resumedRef.get();
            Activity current = currentActivityLocked();
            for (WeakReference<Activity> ref : liveActivities) {
                Activity activity = ref.get();
                if (activity == null) continue;
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("class", activity.getClass().getName());
                item.put("resumed", activity == resumed);
                item.put("finishing", activity.isFinishing());
                item.put("destroyed", activity.isDestroyed());
                items.add(item);
            }
            out.put("current", current == null ? null : current.getClass().getName());
            out.put("resumed", resumed != null && valid(resumed));
            out.put("count", items.size());
            out.put("activities", items);
        }
        return out;
    }

    // ================= app_state =================

    @Override
    public String state(Context context, String optionsJson) throws Exception {
        JSONObject args = parseObject(optionsJson);
        Set<String> filter = parseSections(args.opt("sections"));
        JSONObject out = new JSONObject();
        out.put("ok", true);
        out.put("timestamp_ms", System.currentTimeMillis());
        JSONObject sections = new JSONObject();
        for (DebugStateProvider provider : stateProviders) {
            String section = provider.section();
            if (section == null || section.isEmpty()) continue;
            if (!filter.isEmpty() && !filter.contains(section)) continue;
            try {
                Map<String, Object> snapshot = provider.snapshot(context);
                sections.put(section, toJsonObject(snapshot));
            } catch (Throwable t) {
                JSONObject error = new JSONObject();
                error.put("error", message(t));
                sections.put(section, error);
            }
        }
        out.put("sections", sections);
        return out.toString();
    }

    private static Set<String> parseSections(Object value) {
        Set<String> out = new HashSet<>();
        if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            for (int i = 0; i < array.length(); i++) {
                String item = array.optString(i, "").trim();
                if (!item.isEmpty()) out.add(item);
            }
        } else if (value instanceof String) {
            for (String item : ((String) value).split(",")) {
                String trimmed = item.trim();
                if (!trimmed.isEmpty()) out.add(trimmed);
            }
        }
        return out;
    }

    // ================= app_ui_tree =================

    private static final class TreeBudget {
        final int maxDepth;
        final int maxNodes;
        final boolean includeInvisible;
        int nodes;
        boolean truncated;

        TreeBudget(int maxDepth, int maxNodes, boolean includeInvisible) {
            this.maxDepth = maxDepth;
            this.maxNodes = maxNodes;
            this.includeInvisible = includeInvisible;
        }
    }

    @Override
    public String tree(Context context, String optionsJson) throws Exception {
        JSONObject args = parseObject(optionsJson);
        final int maxDepth = clamp(args.optInt("max_depth", 12), 0, 80);
        final int maxNodes = clamp(args.optInt("max_nodes", 600), 1, 5000);
        final boolean includeInvisible = args.optBoolean("include_invisible", false);
        final Activity activity = currentActivity();
        if (activity == null) return error("no active app Activity").toString();
        JSONObject result = onMain(() -> {
            JSONObject out = new JSONObject();
            out.put("ok", true);
            out.put("activity", activity.getClass().getName());
            View rootView = activity.getWindow().getDecorView();
            TreeBudget budget = new TreeBudget(maxDepth, maxNodes, includeInvisible);
            JSONObject root = describeView(rootView, "0", 0, budget);
            out.put("root", root == null ? JSONObject.NULL : root);
            out.put("nodes", budget.nodes);
            out.put("truncated", budget.truncated);
            out.put("max_depth", maxDepth);
            out.put("max_nodes", maxNodes);
            return out;
        }, 6000);
        return result.toString();
    }

    private JSONObject describeView(View view, String path, int depth, TreeBudget budget)
            throws Exception {
        if (budget.nodes >= budget.maxNodes) {
            budget.truncated = true;
            return null;
        }
        if (depth > 0 && !budget.includeInvisible && !view.isShown()) return null;
        if (depth > budget.maxDepth) {
            budget.truncated = true;
            return null;
        }
        budget.nodes++;
        JSONObject node = new JSONObject();
        node.put("path", path);
        node.put("cls", view.getClass().getName());
        node.put("id", viewId(view));
        String text = viewText(view);
        node.put("text", text);
        node.put("hint", hint(view));
        node.put("desc", desc(view));
        int[] loc = new int[2];
        view.getLocationOnScreen(loc);
        JSONObject bounds = new JSONObject();
        bounds.put("left", loc[0]);
        bounds.put("top", loc[1]);
        bounds.put("right", loc[0] + view.getWidth());
        bounds.put("bottom", loc[1] + view.getHeight());
        node.put("bounds", bounds);
        node.put("clickable", view.isClickable());
        node.put("long_clickable", view.isLongClickable());
        node.put("checkable", view instanceof android.widget.Checkable);
        node.put("checked", view instanceof android.widget.Checkable
                && ((android.widget.Checkable) view).isChecked());
        node.put("selected", view.isSelected());
        node.put("enabled", view.isEnabled());
        node.put("visible", view.isShown());
        node.put("focused", view.isFocused());
        node.put("scrollable", view.canScrollVertically(1)
                || view.canScrollVertically(-1)
                || view.canScrollHorizontally(1)
                || view.canScrollHorizontally(-1));
        JSONObject meta = new JSONObject();
        for (DebugViewAdapter adapter : viewAdapters) {
            try {
                if (!adapter.supports(view)) continue;
                Map<String, Object> extra = adapter.describe(view);
                if (extra != null && !extra.isEmpty()) {
                    JSONObject fields = toJsonObject(extra);
                    java.util.Iterator<String> keys = fields.keys();
                    while (keys.hasNext()) {
                        String key = keys.next();
                        meta.put(key, fields.get(key));
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        if (meta.length() > 0) node.put("meta", meta);
        if (depth < budget.maxDepth && view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            JSONArray children = new JSONArray();
            for (int i = 0; i < group.getChildCount(); i++) {
                if (budget.nodes >= budget.maxNodes) {
                    budget.truncated = true;
                    break;
                }
                View child = group.getChildAt(i);
                JSONObject childNode = describeView(child, path + "/" + i, depth + 1, budget);
                if (childNode != null) children.put(childNode);
            }
            if (children.length() > 0) node.put("children", children);
        } else if (view instanceof ViewGroup && ((ViewGroup) view).getChildCount() > 0) {
            budget.truncated = true;
        }
        return node;
    }

    private static String viewId(View view) {
        int id = view.getId();
        if (id == View.NO_ID) return "";
        try {
            return view.getResources().getResourceEntryName(id);
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String viewText(View view) {
        if (view instanceof TextView) {
            CharSequence text = ((TextView) view).getText();
            if (text != null) return truncate(text.toString());
        }
        return "";
    }

    private static String hint(View view) {
        if (view instanceof TextView) {
            CharSequence hint = ((TextView) view).getHint();
            if (hint != null) return truncate(hint.toString());
        }
        return "";
    }

    private static String desc(View view) {
        CharSequence desc = view.getContentDescription();
        return desc == null ? "" : truncate(desc.toString());
    }

    // ================= app_ui_action =================

    private static final class FoundView {
        final View view;
        final String path;

        FoundView(View view, String path) {
            this.view = view;
            this.path = path;
        }
    }

    @Override
    public String action(Context context, String actionJson) throws Exception {
        final JSONObject args = parseObject(actionJson);
        final String action = args.optString("action", "").trim();
        if (action.isEmpty()) return error("缺少 action").toString();
        final Activity activity = currentActivity();
        if (activity == null) return error("no active app Activity").toString();
        final String path = args.optString("path", "").trim();
        final String id = args.optString("id", "").trim();
        final String text = args.optString("text", "").trim();
        final String desc = args.optString("desc", "").trim();
        final String cls = args.optString("class", "").trim();
        final boolean contains = args.optBoolean("contains", false);
        final int index = Math.max(0, args.optInt("index", 0));
        final String value = args.optString("value", "");
        final String direction = args.optString("direction", "down").trim();
        final int amount = Math.max(1, args.optInt("amount", 600));
        final boolean selectorEmpty = path.isEmpty() && id.isEmpty() && text.isEmpty()
                && desc.isEmpty() && cls.isEmpty();
        final boolean coordinateLongClick = "long_click".equals(action) && selectorEmpty
                && args.has("x") && args.has("y");
        final boolean coordinateAction = "tap".equals(action) || "swipe".equals(action)
                || coordinateLongClick;
        if (!coordinateAction && !"back".equals(action) && !"scroll".equals(action)
                && path.isEmpty() && id.isEmpty()
                && text.isEmpty() && desc.isEmpty() && cls.isEmpty()) {
            return error("缺少选择器：请提供 path/id/text/desc/class 之一").toString();
        }
        JSONObject result = onMain(() -> {
            View root = activity.getWindow().getDecorView();
            if (coordinateAction) {
                if (!args.has("x") || !args.has("y")
                        || (!"tap".equals(action) && (!args.has("x2") || !args.has("y2")))) {
                    JSONObject out = error("tap 需要 x/y；swipe 需要 x/y/x2/y2");
                    out.put("action", action);
                    return out;
                }
                float x = (float) args.optDouble("x", 0);
                float y = (float) args.optDouble("y", 0);
                if (!Float.isFinite(x) || !Float.isFinite(y)) {
                    JSONObject out = error("坐标必须是数字");
                    out.put("action", action);
                    return out;
                }
                if ("tap".equals(action)) {
                    dispatchTap(root, x, y);
                    JSONObject out = ok();
                    out.put("action", action);
                    out.put("x", x);
                    out.put("y", y);
                    return out;
                }
                if (coordinateLongClick) {
                    dispatchSwipe(root, x, y, x, y, 650);
                    JSONObject out = ok();
                    out.put("action", action);
                    out.put("x", x);
                    out.put("y", y);
                    out.put("duration_ms", 650);
                    return out;
                }
                float x2 = (float) args.optDouble("x2", 0);
                float y2 = (float) args.optDouble("y2", 0);
                int duration = clamp(args.optInt("duration_ms", 250), 50, 1500);
                dispatchSwipe(root, x, y, x2, y2, duration);
                JSONObject out = ok();
                out.put("action", action);
                out.put("x", x);
                out.put("y", y);
                out.put("x2", x2);
                out.put("y2", y2);
                out.put("duration_ms", duration);
                return out;
            }
            if ("back".equals(action)) {
                JSONObject out = ok();
                out.put("action", action);
                if (activity instanceof ComponentActivity) {
                    ((ComponentActivity) activity).getOnBackPressedDispatcher().onBackPressed();
                } else {
                    activity.onBackPressed();
                }
                return out;
            }
            FoundView target = findTarget(root, path, id, text, desc, cls, contains, index);
            if ("scroll".equals(action) && target == null && path.isEmpty()
                    && id.isEmpty() && text.isEmpty() && desc.isEmpty() && cls.isEmpty()) {
                target = findScrollable(root, "0");
            }
            if (target == null) {
                JSONObject out = error("找不到匹配的控件");
                out.put("action", action);
                putSelector(out, path, id, text, desc, cls, contains, index);
                return out;
            }
            switch (action) {
                case "click":
                case "long_click": {
                    boolean longClick = "long_click".equals(action);
                    View actor = target.view;
                    String relation = "self";
                    if (!clickable(actor, longClick)) {
                        ViewParent parent = actor.getParent();
                        int steps = 0;
                        while (parent instanceof View && steps < 8) {
                            View pv = (View) parent;
                            if (clickable(pv, longClick)) {
                                actor = pv;
                                relation = "ancestor";
                                break;
                            }
                            parent = pv.getParent();
                            steps++;
                        }
                    }
                    if (!clickable(actor, longClick)) {
                        View descendant = findClickableDescendant(target.view, longClick, 5);
                        if (descendant != null) {
                            actor = descendant;
                            relation = "descendant";
                        }
                    }
                    if (!clickable(actor, longClick)) {
                        JSONObject out = error("目标不可点击");
                        out.put("action", action);
                        out.put("target", viewSummary(target.view, target.path));
                        return out;
                    }
                    if (longClick) {
                        actor.performLongClick();
                    } else {
                        actor.performClick();
                    }
                    JSONObject out = ok();
                    out.put("action", action);
                    out.put("relation", relation);
                    out.put("target", viewSummary(target.view, target.path));
                    out.put("actor", viewSummary(actor, null));
                    return out;
                }
                case "set_text":
                case "clear_text": {
                    View view = target.view;
                    if (!(view instanceof TextView)) {
                        JSONObject out = error("目标不是文本控件");
                        out.put("action", action);
                        out.put("target", viewSummary(view, target.path));
                        return out;
                    }
                    String next = "clear_text".equals(action) ? "" : value;
                    ((TextView) view).setText(next);
                    JSONObject out = ok();
                    out.put("action", action);
                    out.put("target", viewSummary(view, target.path));
                    out.put("text", truncate(next));
                    return out;
                }
                case "scroll": {
                    View scrollView = target.view;
                    if (!scrollable(scrollView)) {
                        ViewParent parent = scrollView.getParent();
                        int steps = 0;
                        while (parent instanceof View && steps < 6) {
                            View pv = (View) parent;
                            if (scrollable(pv)) {
                                scrollView = pv;
                                break;
                            }
                            parent = pv.getParent();
                            steps++;
                        }
                    }
                    int dx = 0;
                    int dy = 0;
                    switch (direction) {
                        case "up": dy = amount; break;
                        case "down": dy = -amount; break;
                        case "left": dx = amount; break;
                        case "right": dx = -amount; break;
                        default:
                            JSONObject out = error("direction 需为 up/down/left/right");
                            out.put("action", action);
                            return out;
                    }
                    scrollView.scrollBy(dx, dy);
                    JSONObject out = ok();
                    out.put("action", action);
                    out.put("direction", direction);
                    out.put("amount", amount);
                    out.put("target", viewSummary(scrollView, target.path));
                    return out;
                }
                default: {
                    JSONObject out = error("未知 action: " + action
                            + "（支持 click/long_click/set_text/clear_text/scroll/tap/swipe/back）");
                    out.put("action", action);
                    return out;
                }
            }
        }, 6000);
        recorder.recordUiAction(args, result);
        return result.toString();
    }

    private static void dispatchTap(View root, float x, float y) {
        long downTime = SystemClock.uptimeMillis();
        MotionEvent down = MotionEvent.obtain(downTime, downTime,
                MotionEvent.ACTION_DOWN, x, y, 0);
        try {
            root.dispatchTouchEvent(down);
        } finally {
            down.recycle();
        }
        try {
            Thread.sleep(40L);
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        long upTime = SystemClock.uptimeMillis();
        MotionEvent up = MotionEvent.obtain(downTime, upTime,
                MotionEvent.ACTION_UP, x, y, 0);
        try {
            root.dispatchTouchEvent(up);
        } finally {
            up.recycle();
        }
    }

    private static void dispatchSwipe(View root, float x1, float y1, float x2, float y2,
                                      int durationMs) {
        long downTime = SystemClock.uptimeMillis();
        int steps = Math.max(4, Math.min(40, durationMs / 16));
        long moveDuration = durationMs - 40L;
        MotionEvent down = MotionEvent.obtain(downTime, downTime,
                MotionEvent.ACTION_DOWN, x1, y1, 0);
        try {
            root.dispatchTouchEvent(down);
        } finally {
            down.recycle();
        }
        for (int i = 1; i <= steps; i++) {
            long target = downTime + (long) (moveDuration * i / (double) steps);
            long now = SystemClock.uptimeMillis();
            if (target > now) {
                try {
                    Thread.sleep(Math.min(50L, target - now));
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            float t = i / (float) steps;
            float x = x1 + (x2 - x1) * t;
            float y = y1 + (y2 - y1) * t;
            MotionEvent move = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(),
                    MotionEvent.ACTION_MOVE, x, y, 0);
            try {
                root.dispatchTouchEvent(move);
            } finally {
                move.recycle();
            }
        }
        long upTime = Math.max(downTime + durationMs, SystemClock.uptimeMillis());
        MotionEvent up = MotionEvent.obtain(downTime, upTime,
                MotionEvent.ACTION_UP, x2, y2, 0);
        try {
            root.dispatchTouchEvent(up);
        } finally {
            up.recycle();
        }
    }

    private static void putSelector(JSONObject out, String path, String id, String text,
                                    String desc, String cls, boolean contains, int index)
            throws Exception {
        if (!path.isEmpty()) out.put("path", path);
        if (!id.isEmpty()) out.put("id", id);
        if (!text.isEmpty()) out.put("text", text);
        if (!desc.isEmpty()) out.put("desc", desc);
        if (!cls.isEmpty()) out.put("class", cls);
        out.put("contains", contains);
        out.put("index", index);
    }

    private static boolean clickable(View view, boolean longClick) {
        return longClick ? view.isLongClickable() : view.isClickable();
    }

    private static boolean scrollable(View view) {
        return view.canScrollVertically(1) || view.canScrollVertically(-1)
                || view.canScrollHorizontally(1) || view.canScrollHorizontally(-1);
    }

    private static View findClickableDescendant(View view, boolean longClick, int depth) {
        if (depth < 0 || !(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (!child.isShown()) continue;
            if (clickable(child, longClick)) return child;
            View nested = findClickableDescendant(child, longClick, depth - 1);
            if (nested != null) return nested;
        }
        return null;
    }

    private FoundView findScrollable(View view, String path) {
        if (scrollable(view)) return new FoundView(view, path);
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (!child.isShown()) continue;
                FoundView found = findScrollable(child, path + "/" + i);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static FoundView findTarget(View root, String targetPath, String id, String text,
                                        String desc, String cls, boolean contains, int index) {
        if (!targetPath.isEmpty()) {
            View view = viewAtPath(root, targetPath);
            return view == null ? null : new FoundView(view, targetPath);
        }
        List<FoundView> matches = new ArrayList<>();
        collectMatches(root, "0", id, text, desc, cls, contains, matches);
        if (index < 0 || index >= matches.size()) return null;
        return matches.get(index);
    }

    private static View viewAtPath(View root, String path) {
        String trimmed = path.trim();
        String[] parts = trimmed.split("/");
        int start = 0;
        if (parts.length > 0 && "0".equals(parts[0])) start = 1;
        View current = root;
        for (int i = start; i < parts.length; i++) {
            int childIndex;
            try {
                childIndex = Integer.parseInt(parts[i]);
            } catch (NumberFormatException e) {
                return null;
            }
            if (!(current instanceof ViewGroup)) return null;
            ViewGroup group = (ViewGroup) current;
            if (childIndex < 0 || childIndex >= group.getChildCount()) return null;
            current = group.getChildAt(childIndex);
        }
        return current;
    }

    private static void collectMatches(View view, String path, String id, String text,
                                       String desc, String cls, boolean contains,
                                       List<FoundView> matches) {
        if (!view.isShown()) return;
        boolean ok = true;
        if (!id.isEmpty()) ok = AppDebugMatcher.matchesId(viewId(view), id);
        if (ok && !text.isEmpty()) {
            ok = AppDebugMatcher.matchesText(viewText(view), text, contains);
        }
        if (ok && !desc.isEmpty()) {
            ok = AppDebugMatcher.matchesText(desc(view), desc, contains);
        }
        if (ok && !cls.isEmpty()) {
            ok = AppDebugMatcher.matchesClass(view.getClass().getName(), cls);
        }
        if (ok) matches.add(new FoundView(view, path));
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                collectMatches(group.getChildAt(i), path + "/" + i, id, text, desc, cls,
                        contains, matches);
            }
        }
    }

    private static JSONObject viewSummary(View view, String path) throws Exception {
        JSONObject o = new JSONObject();
        if (path != null) o.put("path", path);
        o.put("cls", view.getClass().getName());
        o.put("id", viewId(view));
        String text = viewText(view);
        if (!text.isEmpty()) o.put("text", text);
        String desc = desc(view);
        if (!desc.isEmpty()) o.put("desc", desc);
        o.put("clickable", view.isClickable());
        o.put("checkable", view instanceof android.widget.Checkable);
        o.put("checked", view instanceof android.widget.Checkable
                && ((android.widget.Checkable) view).isChecked());
        o.put("enabled", view.isEnabled());
        return o;
    }

    // ================= app_action =================

    @Override
    public String callAction(Context context, String actionJson) throws Exception {
        JSONObject args = parseObject(actionJson);
        String action = args.optString("action", "").trim();
        if (action.isEmpty()) return error("缺少 action").toString();
        JSONObject rawArgs = args.optJSONObject("args");
        Map<String, Object> providerArgs = rawArgs == null
                ? new LinkedHashMap<>() : jsonToMap(rawArgs);
        List<String> namespaces = new ArrayList<>();
        for (DebugActionProvider provider : actionProviders) {
            String ns = provider.namespace();
            if (ns != null) namespaces.add(ns);
            boolean handles;
            try {
                handles = provider.handles(action);
            } catch (Throwable t) {
                continue;
            }
            if (!handles) continue;
            try {
                Map<String, Object> result = provider.handle(context, action, providerArgs);
                JSONObject out = result == null ? new JSONObject() : toJsonObject(result);
                if (!out.has("ok")) out.put("ok", true);
                out.put("action", action);
                out.put("provider", ns == null ? "" : ns);
                recorder.recordProviderAction(action, rawArgs, out);
                return out.toString();
            } catch (Throwable t) {
                JSONObject out = error("action failed: " + message(t));
                out.put("action", action);
                out.put("provider", ns == null ? "" : ns);
                return out.toString();
            }
        }
        JSONObject out = error("未知 action: " + action);
        out.put("providers", new JSONArray(namespaces));
        return out.toString();
    }

    // ================= app_screenshot =================

    private static final class ShotRequest {
        final Bitmap bitmap;
        final CountDownLatch latch;
        final int[] status;

        ShotRequest(Bitmap bitmap, CountDownLatch latch, int[] status) {
            this.bitmap = bitmap;
            this.latch = latch;
            this.status = status;
        }
    }

    @Override
    public String screenshot(Context context, String optionsJson) throws Exception {
        JSONObject args = parseObject(optionsJson);
        String name = sanitizeName(args.optString("name", ""));
        float scale = (float) args.optDouble("scale", 1.0);
        if (!Float.isFinite(scale) || scale <= 0f) scale = 1.0f;
        scale = Math.max(0.1f, Math.min(1.0f, scale));
        boolean asImage = args.optBoolean("as_image", false);
        final Activity activity = currentActivity();
        if (activity == null) return error("no active app Activity").toString();
        Bitmap bitmap = null;
        String source = null;
        try {
            ShotRequest request = onMain(() -> preparePixelCopy(activity), 4000);
            boolean done = request != null
                    && request.latch.await(2500, TimeUnit.MILLISECONDS);
            if (done && request.status[0] == PixelCopy.SUCCESS) {
                bitmap = request.bitmap;
                source = "pixelcopy";
            } else if (done && request != null) {
                request.bitmap.recycle();
            }
        } catch (Throwable ignored) {
        }
        if (bitmap == null) {
            try {
                bitmap = onMain(() -> drawWindow(activity), 4000);
                source = "view_draw";
            } catch (Throwable ignored) {
            }
        }
        if (bitmap == null) return error("截图失败：窗口尚未布局或主线程超时").toString();
        int sourceWidth = bitmap.getWidth();
        int sourceHeight = bitmap.getHeight();
        if (scale < 0.999f) {
            int w = Math.max(1, Math.round(sourceWidth * scale));
            int h = Math.max(1, Math.round(sourceHeight * scale));
            Bitmap scaled = Bitmap.createScaledBitmap(bitmap, w, h, true);
            bitmap.recycle();
            bitmap = scaled;
        }
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, buffer);
        int width = bitmap.getWidth();
        int height = bitmap.getHeight();
        bitmap.recycle();
        byte[] bytes = buffer.toByteArray();
        File dir = new File(SHOT_DIR);
        if (!dir.isDirectory() && !dir.mkdirs()) {
            dir = new File(context.getExternalFilesDir(null), "shots");
            if (!dir.isDirectory() && !dir.mkdirs()) {
                dir = new File(context.getFilesDir(), "shots");
                if (!dir.isDirectory()) dir.mkdirs();
            }
        }
        String fileName = name.isEmpty() ? "app_" + System.currentTimeMillis() : name;
        if (!fileName.toLowerCase(Locale.ROOT).endsWith(".png")) fileName += ".png";
        File target = new File(dir, fileName);
        try (FileOutputStream out = new FileOutputStream(target)) {
            out.write(bytes);
        }
        JSONObject out = ok();
        out.put("path", target.getAbsolutePath());
        out.put("bytes", bytes.length);
        out.put("width", width);
        out.put("height", height);
        out.put("source_width", sourceWidth);
        out.put("source_height", sourceHeight);
        out.put("scale", scale);
        out.put("source", source == null ? "unknown" : source);
        out.put("format", "png");
        out.put("activity", activity.getClass().getName());
        if (asImage) {
            out.put("image_base64",
                    android.util.Base64.encodeToString(bytes, android.util.Base64.NO_WRAP));
            out.put("mime", "image/png");
        }
        return out.toString();
    }

    private static ShotRequest preparePixelCopy(Activity activity) throws Exception {
        Window window = activity.getWindow();
        View decor = window.getDecorView();
        int width = decor.getWidth();
        int height = decor.getHeight();
        if (width <= 0 || height <= 0) {
            throw new IllegalStateException("activity window not laid out");
        }
        final Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        final CountDownLatch latch = new CountDownLatch(1);
        final int[] status = {PixelCopy.ERROR_UNKNOWN};
        PixelCopy.request(window, bitmap, copyResult -> {
            status[0] = copyResult;
            latch.countDown();
        }, new Handler(Looper.getMainLooper()));
        return new ShotRequest(bitmap, latch, status);
    }

    private static Bitmap drawWindow(Activity activity) throws Exception {
        View decor = activity.getWindow().getDecorView();
        int width = decor.getWidth();
        int height = decor.getHeight();
        if (width <= 0 || height <= 0) return null;
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
        decor.draw(new Canvas(bitmap));
        return bitmap;
    }

    private static String sanitizeName(String raw) {
        if (raw == null) return "";
        String cleaned = raw.replaceAll("[^A-Za-z0-9._-]", "_");
        while (cleaned.startsWith(".")) cleaned = cleaned.substring(1);
        return cleaned;
    }

    // ================= 主线程与 JSON 工具 =================

    private interface MainTask<T> {
        T run() throws Exception;
    }

    private <T> T onMain(MainTask<T> task, long timeoutMs) throws Exception {
        if (Looper.myLooper() == Looper.getMainLooper()) return task.run();
        FutureTask<T> future = new FutureTask<>(task::run);
        mainHandler.post(future);
        try {
            return future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            // 任务可能已经在 Android 主线程上运行：不中断主线程，只丢弃迟到结果；
            // 尚未执行时通过 removeCallbacks 移出主线程消息队列。
            mainHandler.removeCallbacks(future);
            future.cancel(false);
            throw new IllegalStateException("main thread timeout after " + timeoutMs + "ms");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Exception) throw (Exception) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw new RuntimeException(cause);
        }
    }

    private static JSONObject parseObject(String json) throws Exception {
        if (json == null || json.trim().isEmpty()) return new JSONObject();
        return new JSONObject(json);
    }

    private static JSONObject ok() throws Exception {
        JSONObject o = new JSONObject();
        o.put("ok", true);
        return o;
    }

    private static JSONObject error(String message) {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", false);
            o.put("error", message == null ? "" : message);
        } catch (Exception ignored) {
        }
        return o;
    }

    private static String message(Throwable t) {
        if (t == null) return "";
        String m = t.getMessage();
        return m == null || m.isEmpty() ? t.getClass().getSimpleName() : m;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static String truncate(String value) {
        if (value == null) return "";
        if (value.length() <= MAX_TEXT_CHARS) return value;
        return value.substring(0, MAX_TEXT_CHARS) + "…";
    }

    static JSONObject toJsonObject(Map<?, ?> map) throws Exception {
        JSONObject out = new JSONObject();
        if (map == null) return out;
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            out.put(String.valueOf(entry.getKey()), jsonValue(entry.getValue()));
        }
        return out;
    }

    private static Object jsonValue(Object value) throws Exception {
        if (value == null) return JSONObject.NULL;
        if (value instanceof JSONObject || value instanceof JSONArray) return value;
        if (value instanceof Map) return toJsonObject((Map<?, ?>) value);
        if (value instanceof Iterable) {
            JSONArray array = new JSONArray();
            for (Object item : (Iterable<?>) value) array.put(jsonValue(item));
            return array;
        }
        if (value.getClass().isArray()) {
            JSONArray array = new JSONArray();
            int length = Array.getLength(value);
            for (int i = 0; i < length; i++) array.put(jsonValue(Array.get(value, i)));
            return array;
        }
        if (value instanceof Boolean || value instanceof Number || value instanceof String) {
            return value;
        }
        return String.valueOf(value);
    }

    static Map<String, Object> jsonToMap(JSONObject object) throws Exception {
        Map<String, Object> out = new LinkedHashMap<>();
        if (object == null) return out;
        java.util.Iterator<String> keys = object.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            out.put(key, jsonToValue(object.get(key)));
        }
        return out;
    }

    private static Object jsonToValue(Object value) throws Exception {
        if (value == null || value == JSONObject.NULL) return null;
        if (value instanceof JSONObject) return jsonToMap((JSONObject) value);
        if (value instanceof JSONArray) {
            List<Object> list = new ArrayList<>();
            JSONArray array = (JSONArray) value;
            for (int i = 0; i < array.length(); i++) list.add(jsonToValue(array.get(i)));
            return list;
        }
        return value;
    }
}
