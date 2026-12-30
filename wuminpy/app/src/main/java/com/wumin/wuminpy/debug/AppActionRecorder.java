package com.wumin.wuminpy.debug;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

import org.json.JSONArray;
import org.json.JSONObject;

import com.wumin.core.debug.DebugActionProvider;
import com.wumin.merminal.ComposeDebugSupport;
import com.wumin.automation.tool.AgentServer;
import com.wumin.automation.tool.McpTaskManager;

import android.app.Activity;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityEvent;
import android.view.ActionMode;
import android.view.KeyboardShortcutGroup;
import android.view.KeyEvent;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.SearchEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.TextView;

/**
 * 基于进程内通用树的动作录制/回放。
 *
 * <p>与无障碍版 {@code com.wumin.automation.Recorder} 相互独立：本类工作在
 * {@link AppDebugHub} 的通用树上，不依赖无障碍服务；录制源包括：</p>
 * <ul>
 *   <li>MCP 调用的 {@code app_ui_action}（click/long_click/set_text/clear_text/scroll/tap/swipe/back）；</li>
 *   <li>MCP 调用的语义动作 {@code app_action}（如 compose.click / webview.eval）；</li>
 *   <li>用户在主 App 窗口里的真实触摸（tap / 长按 / swipe）与返回键，通过包装 Window.Callback 捕获。</li>
 * </ul>
 *
 * <p>录制文件为 JSONL，存放在 {@code /sdcard/PYScripts/recordings/<name>.app.jsonl}；
 * 回放由 {@code app_replay} 工具经 {@code app_action record.replay} 驱动，
 * 触摸步骤优先用记录的通用树选择器（含 Compose 语义节点）重放，匹配不到时回退到坐标。</p>
 */
final class AppActionRecorder implements DebugActionProvider {

    private static final String DIR = "/sdcard/PYScripts/recordings";
    private static final String SUFFIX = ".app.jsonl";

    private final AppDebugHub hub;
    private final Context appContext;
    private final Object lock = new Object();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Object windowLock = new Object();
    private final WeakHashMap<Window, RecordingCallback> attachedWindows = new WeakHashMap<>();

    private boolean recording;
    private String name = "";
    private String requestedName = "";
    private String filePath = "";
    private long startedAt;
    private int steps;
    private String lastError = "";
    private volatile boolean replaying;
    private volatile boolean debugEnabled;
    private volatile boolean replayCancelRequested;
    private volatile long recordGeneration;
    private long replayGeneration;
    private McpTaskManager.Task recordTask;
    private McpTaskManager.Task replayTask;

    AppActionRecorder(AppDebugHub hub, Context context) {
        this.hub = hub;
        this.appContext = context.getApplicationContext();
        this.debugEnabled = AgentServer.isAgentDebugEnabled(this.appContext);
    }

    // ================= DebugActionProvider =================

    @Override public String namespace() {
        return "record";
    }

    @Override public boolean handles(String action) {
        return action != null && action.startsWith("record.");
    }

    @Override public Map<String, Object> handle(Context context, String action, Map<String, Object> args) {
        JSONObject out;
        try {
            switch (action) {
                case "record.start":
                    out = start(strArg(args, "name", ""));
                    break;
                case "record.stop":
                    out = stop();
                    break;
                case "record.status":
                    out = status();
                    break;
                case "record.replay":
                    out = replay(context, args);
                    break;
                case "record.cancel":
                    out = cancelCurrent();
                    break;
                default:
                    out = error("未知录制动作: " + action
                            + "（支持 record.start/stop/status/replay/cancel）");
                    break;
            }
        } catch (Throwable t) {
            out = error("录制动作失败: " + t);
        }
        try {
            return AppDebugHub.jsonToMap(out);
        } catch (Throwable t) {
            return new java.util.LinkedHashMap<>();
        }
    }

    // ================= 录制控制 =================

    private JSONObject start(String rawName) throws Exception {
        synchronized (lock) {
            if (!debugEnabled) return error("代理调试工具已关闭，不能开始录制");
            if (replaying) return error("正在回放，不能开始录制");
            if (recording) {
                JSONObject o = error("已在录制: " + filePath);
                o.put("recording", filePath);
                o.put("steps", steps);
                return o;
            }
            File dir = new File(DIR);
            if (!dir.isDirectory() && !dir.mkdirs()) return error("无法创建录制目录: " + DIR);
            String requested = rawName == null ? "" : rawName.trim();
            String real = sanitize(rawName);
            // 每次录制独占一个文件：同名自动编号，旧录制文件既不被覆盖也不被读取。
            File target = uniqueRecordingFile(dir, real);
            String path = target.getAbsolutePath();
            String actualName = target.getName();
            if (actualName.endsWith(SUFFIX)) {
                actualName = actualName.substring(0, actualName.length() - SUFFIX.length());
            }
            name = actualName;
            requestedName = requested;
            filePath = path;
            startedAt = System.currentTimeMillis();
            steps = 0;
            lastError = "";
            JSONObject begin = new JSONObject();
            begin.put("type", "start");
            begin.put("mode", "tree");
            begin.put("name", actualName);
            if (!requested.isEmpty()) begin.put("requested_name", requested);
            begin.put("ts", startedAt);
            try (FileOutputStream out = new FileOutputStream(target, false)) {
                out.write((begin.toString() + "\n").getBytes(StandardCharsets.UTF_8));
            }
            final long gen = ++recordGeneration;
            recording = true;
            recordTask = McpTaskManager.start("action_record", actualName, 0L,
                    (cause, reason) -> cancelRecordingFor(gen, reason),
                    path, null);
            JSONObject out = ok();
            out.put("requested_name", requested);
            out.put("name", actualName);
            out.put("recording", path);
            out.put("path", path);
            out.put("steps", 0);
            out.put("mode", "tree");
            out.put("task_id", recordTask.id());
            return out;
        }
    }

    private JSONObject stop() throws Exception {
        synchronized (lock) {
            if (!recording) return error("没有在录制");
            return finishRecordingLocked(false, "");
        }
    }

    /** 在持有 lock 时结束当前录制并结算对应 generation 的任务。 */
    private JSONObject finishRecordingLocked(boolean cancelled, String reason) {
        McpTaskManager.Task task = recordTask;
        recordTask = null;
        pendingTouch = null;
        JSONObject out;
        boolean ok;
        try {
            JSONObject end = new JSONObject();
            end.put("type", "stop");
            end.put("ts", System.currentTimeMillis());
            writeLineLocked(end);
            recording = false;
            recordGeneration++;
            out = ok();
            out.put("name", name);
            out.put("requested_name", requestedName);
            out.put("path", filePath);
            out.put("recording", filePath);
            out.put("steps", steps);
            out.put("mode", "tree");
            if (!lastError.isEmpty()) out.put("last_error", lastError);
            ok = true;
        } catch (Throwable t) {
            recording = false;
            recordGeneration++;
            lastError = "写入录制结束标记失败: " + t;
            out = error(lastError);
            ok = false;
        }
        if (task != null) {
            boolean wasCancelled = cancelled || task.isCancelRequested();
            if (ok) {
                if (wasCancelled) {
                    task.stopped(reason == null || reason.isEmpty() ? "录制已取消" : reason);
                } else {
                    task.complete(filePath + " steps=" + steps);
                }
            } else if (wasCancelled) {
                task.stopped(lastError);
            } else {
                task.fail(out.optString("error", "停止录制失败"));
            }
            try {
                out.put("task_id", task.id());
            } catch (Throwable ignored) {
            }
        }
        if (cancelled) {
            try {
                out.put("cancelled", true);
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    /** 任务取消钩子：只停止与 gen 匹配的录制实例，旧任务不会误停新录制。 */
    private boolean cancelRecordingFor(long gen, String reason) {
        synchronized (lock) {
            if (!recording || recordGeneration != gen) return true;
            finishRecordingLocked(true, reason);
            return true;
        }
    }

    private JSONObject status() throws Exception {
        synchronized (lock) {
            JSONObject out = ok();
            out.put("recording", recording);
            out.put("replaying", replaying);
            out.put("mode", "tree");
            out.put("debug_enabled", debugEnabled);
            if (recording || !filePath.isEmpty()) {
                out.put("name", name);
                out.put("requested_name", requestedName);
                out.put("path", filePath);
                out.put("steps", steps);
                out.put("started_at", startedAt);
            }
            if (recording && recordTask != null && recordTask.isActive()) {
                out.put("task_id", recordTask.id());
            }
            if (replaying && replayTask != null && replayTask.isActive()) {
                out.put("task_id", replayTask.id());
            }
            if (!lastError.isEmpty()) out.put("last_error", lastError);
            return out;
        }
    }

    /** 供统一任务管理层取消：回放中则请求取消回放，录制中则停止录制。 */
    private JSONObject cancelCurrent() throws Exception {
        synchronized (lock) {
            if (replaying) {
                replayCancelRequested = true;
                JSONObject out = ok();
                out.put("cancelling", true);
                out.put("replaying", true);
                if (replayTask != null && replayTask.isActive()) {
                    out.put("task_id", replayTask.id());
                }
                return out;
            }
            if (recording) {
                return finishRecordingLocked(true, "record.cancel");
            }
            return error("没有正在进行的录制或回放");
        }
    }

    // ================= 录制入口（由 AppDebugHub 调用） =================

    boolean isRecording() {
        return recording;
    }

    boolean isReplaying() {
        return replaying;
    }

    /** 记录一次成功的 app_ui_action。 */
    void recordUiAction(JSONObject args, JSONObject result) {
        if (result == null || !result.optBoolean("ok", false)) return;
        if (!shouldRecord()) return;
        try {
            JSONObject step = new JSONObject();
            step.put("type", "ui");
            step.put("action", args.optString("action", ""));
            String[] keys = {"id", "text", "desc", "class", "path", "index", "contains",
                    "value", "direction", "amount", "x", "y", "x2", "y2", "duration_ms"};
            for (String key : keys) {
                if (args.has(key) && !args.isNull(key)) step.put(key, args.get(key));
            }
            appendStep(step);
        } catch (Throwable t) {
            lastError = "record ui action: " + t;
        }
    }

    /** 记录一次成功的 app_action（语义动作）。 */
    void recordProviderAction(String action, JSONObject rawArgs, JSONObject result) {
        if (result == null || !result.optBoolean("ok", false)) return;
        if (action == null || action.startsWith("record.")) return;
        if (!shouldRecord()) return;
        try {
            JSONObject step = new JSONObject();
            step.put("type", "provider");
            step.put("action", action);
            step.put("args", rawArgs == null ? new JSONObject() : rawArgs);
            appendStep(step);
        } catch (Throwable t) {
            lastError = "record provider action: " + t;
        }
    }

    private boolean shouldRecord() {
        return recording && !replaying && debugEnabled;
    }

    /** 由 AppDebugHub 在代理调试开关变化时调用。 */
    void setDebugEnabled(boolean enabled) {
        debugEnabled = enabled;
        if (enabled) {
            replayCancelRequested = false;
        } else {
            shutdownForDisabled();
        }
    }

    /**
     * 代理调试关闭：停止正在进行的录制（落盘 stop 标记）、取消回放并释放所有
     * Window.Callback 监听；停止操作本身仍可由 app_record_stop 调用。
     */
    void shutdownForDisabled() {
        debugEnabled = false;
        synchronized (lock) {
            replayCancelRequested = true;
            pendingTouch = null;
            if (recording) {
                try {
                    finishRecordingLocked(true, "代理调试工具已关闭");
                } catch (Throwable t) {
                    recording = false;
                    lastError = "停止录制失败: " + t;
                }
            }
        }
        releaseWindowListeners();
    }

    private void releaseWindowListeners() {
        Runnable release = () -> {
            synchronized (windowLock) {
                for (Map.Entry<Window, RecordingCallback> entry
                        : new ArrayList<>(attachedWindows.entrySet())) {
                    Window window = entry.getKey();
                    RecordingCallback callback = entry.getValue();
                    if (window == null) continue;
                    try {
                        if (window.getCallback() == callback) {
                            window.setCallback(callback.delegate);
                        }
                    } catch (Throwable ignored) {
                    }
                }
                attachedWindows.clear();
            }
        };
        mainHandler.post(release);
    }

    private void appendStep(JSONObject step) {
        appendStep(step, -1L);
    }

    /**
     * 写入录制步骤；expectedGeneration >= 0 时要求当前录制仍是该 generation，
     * 避免跨录制会话的迟到手势（如 A 会话按下、B 会话抬起）写入新录制。
     */
    private void appendStep(JSONObject step, long expectedGeneration) {
        synchronized (lock) {
            if (!recording) return;
            if (expectedGeneration >= 0 && recordGeneration != expectedGeneration) return;
            try {
                step.put("ts", System.currentTimeMillis());
                writeLineLocked(step);
                steps++;
            } catch (Throwable t) {
                lastError = "写入录制步骤失败: " + t;
            }
        }
    }

    private void writeLineLocked(JSONObject line) throws Exception {
        try (FileOutputStream out = new FileOutputStream(filePath, true)) {
            out.write((line.toString() + "\n").getBytes(StandardCharsets.UTF_8));
        }
    }

    // ================= 真实触摸 / 返回键捕获 =================

    /** 包装 Activity 的 Window.Callback，记录用户真实触摸与返回键；重复调用无副作用。 */
    void attachWindow(Activity activity) {
        if (activity == null) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post(() -> attachWindow(activity));
            return;
        }
        if (!debugEnabled || !AgentServer.isAgentDebugEnabled(appContext)) return;
        try {
            Window window = activity.getWindow();
            if (window == null) return;
            Window.Callback existing = window.getCallback();
            if (existing == null || existing instanceof RecordingCallback) return;
            RecordingCallback callback = new RecordingCallback(existing, activity);
            window.setCallback(callback);
            synchronized (windowLock) {
                attachedWindows.put(window, callback);
            }
        } catch (Throwable t) {
            lastError = "attach window: " + t;
        }
    }

    private static final class PendingTouch {
        long downTime;
        long downAt;
        float downX;
        float downY;
        long generation;
        JSONObject selector;
        JSONObject composeSelector;
    }

    private PendingTouch pendingTouch;

    private void observeTouch(Activity activity, MotionEvent event) {
        if (event == null || !shouldRecord()) return;
        try {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                if (event.getPointerCount() > 1) {
                    pendingTouch = null;
                    return;
                }
                PendingTouch p = new PendingTouch();
                p.downTime = event.getDownTime();
                p.downAt = SystemClock.uptimeMillis();
                p.downX = event.getRawX();
                p.downY = event.getRawY();
                p.generation = recordGeneration;
                View decor = activity.getWindow() == null ? null
                        : activity.getWindow().getDecorView();
                View hit = decor == null ? null : hitTest(decor, p.downX, p.downY);
                p.selector = selectorFor(hit);
                p.composeSelector = composeSelectorFor(hit, p.downX, p.downY);
                pendingTouch = p;
            } else if (action == MotionEvent.ACTION_UP) {
                PendingTouch p = pendingTouch;
                pendingTouch = null;
                if (p == null) return;
                float upX = event.getRawX();
                float upY = event.getRawY();
                long duration = Math.max(0, SystemClock.uptimeMillis() - p.downAt);
                int slop = ViewConfiguration.get(appContext).getScaledTouchSlop();
                float dx = upX - p.downX;
                float dy = upY - p.downY;
                boolean moved = Math.hypot(dx, dy) > Math.max(8, slop);
                int longTimeout = ViewConfiguration.getLongPressTimeout();
                JSONObject step = new JSONObject();
                step.put("type", "touch");
                step.put("x", Math.round(p.downX));
                step.put("y", Math.round(p.downY));
                if (moved) {
                    step.put("action", "swipe");
                    step.put("x2", Math.round(upX));
                    step.put("y2", Math.round(upY));
                    step.put("duration_ms", Math.max(50, Math.min(1500, (int) duration)));
                } else if (duration >= longTimeout) {
                    step.put("action", "long_click");
                    putSelector(step, p);
                } else {
                    step.put("action", "tap");
                    putSelector(step, p);
                }
                appendStep(step, p.generation);
            } else if (action == MotionEvent.ACTION_CANCEL) {
                pendingTouch = null;
            }
        } catch (Throwable t) {
            lastError = "observe touch: " + t;
        }
    }

    private static void putSelector(JSONObject step, PendingTouch p) throws Exception {
        if (p.selector != null && p.selector.length() > 0) step.put("selector", p.selector);
        if (p.composeSelector != null && p.composeSelector.length() > 0) {
            step.put("compose_selector", p.composeSelector);
        }
    }

    private void observeKey(KeyEvent event) {
        if (event == null || !shouldRecord()) return;
        try {
            if (event.getKeyCode() == KeyEvent.KEYCODE_BACK
                    && event.getAction() == KeyEvent.ACTION_UP) {
                JSONObject step = new JSONObject();
                step.put("type", "ui");
                step.put("action", "back");
                appendStep(step);
            }
        } catch (Throwable t) {
            lastError = "observe key: " + t;
        }
    }

    private static View hitTest(View view, float screenX, float screenY) {
        if (view == null || !view.isShown()) return null;
        int[] loc = new int[2];
        view.getLocationOnScreen(loc);
        float localX = screenX - loc[0];
        float localY = screenY - loc[1];
        if (localX < 0 || localY < 0 || localX >= view.getWidth() || localY >= view.getHeight()) {
            return null;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                View child = group.getChildAt(i);
                if (child.getVisibility() != View.VISIBLE) continue;
                View hit = hitTest(child, screenX, screenY);
                if (hit != null) return hit;
            }
        }
        return view;
    }

    private static JSONObject selectorFor(View hit) {
        if (hit == null) return null;
        try {
            View current = hit;
            for (int depth = 0; depth < 7 && current != null; depth++) {
                String text = current instanceof TextView
                        ? safeText(((TextView) current).getText()) : "";
                CharSequence cd = current.getContentDescription();
                String desc = cd == null ? "" : safeText(cd);
                String id = viewId(current);
                if (!id.isEmpty()) {
                    JSONObject sel = new JSONObject();
                    sel.put("id", id);
                    if (!text.isEmpty()) sel.put("text", text);
                    if (!desc.isEmpty()) sel.put("desc", desc);
                    return sel;
                }
                if (!desc.isEmpty()) {
                    JSONObject sel = new JSONObject();
                    sel.put("desc", desc);
                    if (!text.isEmpty()) sel.put("text", text);
                    return sel;
                }
                if (!text.isEmpty()) {
                    JSONObject sel = new JSONObject();
                    sel.put("text", text);
                    return sel;
                }
                current = current.getParent() instanceof View
                        ? (View) current.getParent() : null;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static JSONObject composeSelectorFor(View hit, float screenX, float screenY) {
        if (hit == null) return null;
        try {
            View current = hit;
            for (int depth = 0; depth < 4 && current != null; depth++) {
                if (ComposeDebugSupport.isComposeView(current)) {
                    Map<String, Object> described = ComposeDebugSupport.describe(current);
                    if (described == null) return null;
                    Object nodesObj = described.get("nodes");
                    if (!(nodesObj instanceof List)) return null;
                    JSONObject best = null;
                    double bestArea = Double.MAX_VALUE;
                    for (Object item : (List<Object>) nodesObj) {
                        if (!(item instanceof Map)) continue;
                        Map<String, Object> node = (Map<String, Object>) item;
                        Object boundsObj = node.get("bounds");
                        if (!(boundsObj instanceof Map)) continue;
                        Map<String, Object> bounds = (Map<String, Object>) boundsObj;
                        float left = num(bounds.get("left"));
                        float top = num(bounds.get("top"));
                        float right = num(bounds.get("right"));
                        float bottom = num(bounds.get("bottom"));
                        if (screenX < left || screenX > right || screenY < top || screenY > bottom) {
                            continue;
                        }
                        String text = str(node.get("text"));
                        String desc = str(node.get("desc"));
                        String tag = str(node.get("test_tag"));
                        boolean clickable = Boolean.TRUE.equals(node.get("clickable"));
                        if (text.isEmpty() && desc.isEmpty() && tag.isEmpty() && !clickable) continue;
                        double area = (double) Math.max(1, right - left)
                                * Math.max(1, bottom - top);
                        if (area < bestArea) {
                            bestArea = area;
                            JSONObject sel = new JSONObject();
                            if (!text.isEmpty()) sel.put("text", text);
                            if (!desc.isEmpty()) sel.put("desc", desc);
                            if (!tag.isEmpty()) sel.put("test_tag", tag);
                            if (text.isEmpty() && desc.isEmpty() && tag.isEmpty()) {
                                Object nodeId = node.get("node_id");
                                if (nodeId != null) sel.put("node_id", nodeId);
                            }
                            best = sel;
                        }
                    }
                    return best;
                }
                current = current.getParent() instanceof View
                        ? (View) current.getParent() : null;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private static float num(Object o) {
        return o instanceof Number ? ((Number) o).floatValue() : 0f;
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o);
    }

    private static String safeText(CharSequence cs) {
        if (cs == null) return "";
        String s = cs.toString().trim();
        return s.length() > 500 ? s.substring(0, 500) : s;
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

    private final class RecordingCallback implements Window.Callback {
        private final Window.Callback delegate;
        private final Activity activity;

        RecordingCallback(Window.Callback delegate, Activity activity) {
            this.delegate = delegate;
            this.activity = activity;
        }

        @Override public boolean dispatchTouchEvent(MotionEvent event) {
            boolean handled = delegate.dispatchTouchEvent(event);
            observeTouch(activity, event);
            return handled;
        }

        @Override public boolean dispatchKeyEvent(KeyEvent event) {
            boolean handled = delegate.dispatchKeyEvent(event);
            observeKey(event);
            return handled;
        }

        @Override public boolean dispatchKeyShortcutEvent(KeyEvent event) {
            return delegate.dispatchKeyShortcutEvent(event);
        }

        @Override public boolean dispatchPopulateAccessibilityEvent(AccessibilityEvent event) {
            return delegate.dispatchPopulateAccessibilityEvent(event);
        }

        @Override public boolean dispatchTrackballEvent(MotionEvent event) {
            return delegate.dispatchTrackballEvent(event);
        }

        @Override public boolean dispatchGenericMotionEvent(MotionEvent event) {
            return delegate.dispatchGenericMotionEvent(event);
        }

        @Override public View onCreatePanelView(int featureId) {
            return delegate.onCreatePanelView(featureId);
        }

        @Override public boolean onCreatePanelMenu(int featureId, Menu menu) {
            return delegate.onCreatePanelMenu(featureId, menu);
        }

        @Override public boolean onPreparePanel(int featureId, View view, Menu menu) {
            return delegate.onPreparePanel(featureId, view, menu);
        }

        @Override public boolean onMenuOpened(int featureId, Menu menu) {
            return delegate.onMenuOpened(featureId, menu);
        }

        @Override public boolean onMenuItemSelected(int featureId, MenuItem item) {
            return delegate.onMenuItemSelected(featureId, item);
        }

        @Override public void onWindowAttributesChanged(WindowManager.LayoutParams attrs) {
            delegate.onWindowAttributesChanged(attrs);
        }

        @Override public void onContentChanged() {
            delegate.onContentChanged();
        }

        @Override public void onWindowFocusChanged(boolean hasFocus) {
            delegate.onWindowFocusChanged(hasFocus);
        }

        @Override public void onAttachedToWindow() {
            delegate.onAttachedToWindow();
        }

        @Override public void onDetachedFromWindow() {
            delegate.onDetachedFromWindow();
        }

        @Override public void onPanelClosed(int featureId, Menu menu) {
            delegate.onPanelClosed(featureId, menu);
        }

        @Override public boolean onSearchRequested() {
            return delegate.onSearchRequested();
        }

        @Override public boolean onSearchRequested(SearchEvent searchEvent) {
            return delegate.onSearchRequested(searchEvent);
        }

        @Override public ActionMode onWindowStartingActionMode(ActionMode.Callback callback) {
            return delegate.onWindowStartingActionMode(callback);
        }

        @Override public ActionMode onWindowStartingActionMode(ActionMode.Callback callback, int type) {
            return delegate.onWindowStartingActionMode(callback, type);
        }

        @Override public void onActionModeStarted(ActionMode mode) {
            delegate.onActionModeStarted(mode);
        }

        @Override public void onActionModeFinished(ActionMode mode) {
            delegate.onActionModeFinished(mode);
        }

        @Override public void onProvideKeyboardShortcuts(List<KeyboardShortcutGroup> data,
                                                         Menu menu, int deviceId) {
            delegate.onProvideKeyboardShortcuts(data, menu, deviceId);
        }

        @Override public void onPointerCaptureChanged(boolean hasCapture) {
            delegate.onPointerCaptureChanged(hasCapture);
        }
    }

    // ================= 回放 =================

    private JSONObject replay(Context context, Map<String, Object> args) throws Exception {
        String path = strArg(args, "path", "").trim();
        if (path.isEmpty()) return error("record.replay 需要 path");
        File file = new File(path);
        if (!file.isAbsolute()) file = new File(DIR, path);
        if (!file.isFile()) {
            if (!file.getName().endsWith(SUFFIX)) {
                File alt = new File(file.getPath() + SUFFIX);
                if (alt.isFile()) file = alt;
            }
        }
        if (!file.isFile()) return error("录制文件不存在: " + file.getAbsolutePath());

        List<JSONObject> stepsList = readSteps(file);
        if (stepsList.isEmpty()) return error("录制文件没有可回放步骤: " + file.getAbsolutePath());

        McpTaskManager.Task task;
        long gen;
        synchronized (lock) {
            if (!debugEnabled) return error("代理调试工具已关闭，不能回放");
            if (recording) return error("正在录制，不能回放");
            if (replaying) return error("已有回放在进行");
            replayCancelRequested = false;
            replaying = true;
            lastError = "";
            gen = ++replayGeneration;
            final long taskGen = gen;
            task = McpTaskManager.start("action_replay", file.getAbsolutePath(), 0L,
                    (cause, reason) -> cancelReplayFor(taskGen, reason),
                    file.getAbsolutePath(), null);
            replayTask = task;
        }
        long startAt = System.currentTimeMillis();
        int executed = 0;
        int failed = 0;
        int maxResults = Math.max(1, Math.min(500, intArg(args, "max_results", 100)));
        JSONArray results = new JSONArray();
        try {
            double speed = numArg(args, "speed", 1.0);
            if (!(speed > 0.05) || speed > 20) speed = 1.0;
            boolean hasFixedDelay = args.containsKey("delay_ms") && args.get("delay_ms") != null;
            long fixedDelay = hasFixedDelay
                    ? Math.max(0, Math.min(30000, longArg(args, "delay_ms", 0))) : -1;
            boolean stopOnError = boolArg(args, "stop_on_error", true);
            long prevTs = -1;
            for (int i = 0; i < stepsList.size(); i++) {
                if (replayCancelRequested) {
                    return cancelledReplay(file, stepsList.size(), executed, failed, results,
                            startAt, task);
                }
                JSONObject step = stepsList.get(i);
                long ts = step.optLong("ts", 0);
                long delay = 0;
                if (fixedDelay >= 0) {
                    delay = i == 0 ? 0 : fixedDelay;
                } else if (prevTs > 0 && ts > prevTs) {
                    delay = (long) Math.min(3000, Math.max(0, (ts - prevTs) / speed));
                }
                if (ts > 0) prevTs = ts;
                if (delay > 0) {
                    boolean slept = sleepCancellable(delay);
                    if (!slept && replayCancelRequested) {
                        return cancelledReplay(file, stepsList.size(), executed, failed,
                                results, startAt, task);
                    }
                    if (!slept) {
                        failed++;
                        JSONObject stopped = error("回放被中断");
                        stopped.put("path", file.getAbsolutePath());
                        stopped.put("total", stepsList.size());
                        stopped.put("executed", executed);
                        stopped.put("failed", failed);
                        stopped.put("step_index", i);
                        task.fail("回放被中断");
                        stopped.put("task_id", task.id());
                        return stopped;
                    }
                }
                JSONObject res;
                long stepStart = System.currentTimeMillis();
                try {
                    res = executeStep(context, step);
                } catch (Throwable t) {
                    res = error("回放步骤异常: " + t);
                }
                executed++;
                boolean ok = res != null && res.optBoolean("ok", false);
                if (results.length() < maxResults) {
                    JSONObject summary = new JSONObject();
                    summary.put("index", i);
                    summary.put("type", step.optString("type", ""));
                    summary.put("action", step.optString("action", ""));
                    summary.put("ok", ok);
                    summary.put("elapsed_ms", System.currentTimeMillis() - stepStart);
                    if (!ok && res != null && res.has("error")) {
                        summary.put("error", res.optString("error"));
                    }
                    results.put(summary);
                }
                if (!ok) {
                    failed++;
                    if (stopOnError) {
                        JSONObject out = error("回放失败（第 " + (i + 1) + " 步）: "
                                + (res == null ? "无结果" : res.optString("error", "ok=false")));
                        out.put("path", file.getAbsolutePath());
                        out.put("total", stepsList.size());
                        out.put("executed", executed);
                        out.put("failed", failed);
                        out.put("step_index", i);
                        out.put("last_result", res == null ? JSONObject.NULL : res);
                        out.put("results", results);
                        out.put("elapsed_ms", System.currentTimeMillis() - startAt);
                        task.fail(out.optString("error", "回放失败"));
                        out.put("task_id", task.id());
                        return out;
                    }
                }
            }
            if (replayCancelRequested) {
                return cancelledReplay(file, stepsList.size(), executed, failed, results,
                        startAt, task);
            }
            JSONObject out = ok();
            out.put("path", file.getAbsolutePath());
            out.put("total", stepsList.size());
            out.put("executed", executed);
            out.put("failed", failed);
            out.put("results", results);
            out.put("elapsed_ms", System.currentTimeMillis() - startAt);
            task.complete(file.getAbsolutePath() + " executed=" + executed);
            out.put("task_id", task.id());
            return out;
        } finally {
            synchronized (lock) {
                if (task.isActive()) {
                    task.fail("回放结束但未上报最终状态");
                }
                replaying = false;
                if (replayTask == task) replayTask = null;
                replayGeneration++;
            }
        }
    }

    /** 任务取消钩子：只作用于对应回放 generation，旧任务不会取消新回放。 */
    private boolean cancelReplayFor(long gen, String reason) {
        synchronized (lock) {
            if (!replaying || replayGeneration != gen) return true;
            replayCancelRequested = true;
            return false;
        }
    }

    private boolean sleepCancellable(long delayMs) {
        long end = SystemClock.uptimeMillis() + delayMs;
        while (true) {
            if (replayCancelRequested) return false;
            long remain = end - SystemClock.uptimeMillis();
            if (remain <= 0) return true;
            try {
                Thread.sleep(Math.min(50L, remain));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
    }

    private static JSONObject cancelledReplay(File file, int total, int executed, int failed,
                                              JSONArray results, long startAt,
                                              McpTaskManager.Task task) throws Exception {
        JSONObject out = error("回放已取消（代理调试工具已关闭或收到停止请求）");
        out.put("cancelled", true);
        out.put("path", file.getAbsolutePath());
        out.put("total", total);
        out.put("executed", executed);
        out.put("failed", failed);
        out.put("results", results);
        out.put("elapsed_ms", System.currentTimeMillis() - startAt);
        if (task != null) {
            task.cancelled(out.optString("error"));
            out.put("task_id", task.id());
        }
        return out;
    }

    private JSONObject executeStep(Context context, JSONObject step) throws Exception {
        String type = step.optString("type", "ui");
        if ("provider".equals(type)) {
            JSONObject call = new JSONObject();
            call.put("action", step.optString("action", ""));
            JSONObject stepArgs = step.optJSONObject("args");
            call.put("args", stepArgs == null ? new JSONObject() : stepArgs);
            return new JSONObject(hub.callAction(context, call.toString()));
        }
        if ("touch".equals(type)) {
            String action = step.optString("action", "tap");
            if ("swipe".equals(action)) {
                JSONObject args = new JSONObject();
                args.put("action", "swipe");
                args.put("x", step.optInt("x", 0));
                args.put("y", step.optInt("y", 0));
                args.put("x2", step.optInt("x2", 0));
                args.put("y2", step.optInt("y2", 0));
                args.put("duration_ms", step.optInt("duration_ms", 250));
                return new JSONObject(hub.action(context, args.toString()));
            }
            JSONObject composeSel = step.optJSONObject("compose_selector");
            if (composeSel != null && composeSel.length() > 0) {
                JSONObject call = new JSONObject();
                call.put("action", "long_click".equals(action)
                        ? "compose.long_click" : "compose.click");
                call.put("args", composeSel);
                JSONObject res = new JSONObject(hub.callAction(context, call.toString()));
                if (res.optBoolean("ok", false)) return res;
            }
            JSONObject selector = step.optJSONObject("selector");
            if (selector != null && selector.length() > 0) {
                JSONObject args = new JSONObject(selector.toString());
                args.put("action", "long_click".equals(action) ? "long_click" : "click");
                JSONObject res = new JSONObject(hub.action(context, args.toString()));
                if (res.optBoolean("ok", false)) return res;
            }
            JSONObject coord = new JSONObject();
            coord.put("action", "long_click".equals(action) ? "long_click" : "tap");
            coord.put("x", step.optInt("x", 0));
            coord.put("y", step.optInt("y", 0));
            return new JSONObject(hub.action(context, coord.toString()));
        }
        JSONObject args = new JSONObject(step.toString());
        args.remove("type");
        args.remove("ts");
        return new JSONObject(hub.action(context, args.toString()));
    }

    private static List<JSONObject> readSteps(File file) {
        List<JSONObject> steps = new ArrayList<>();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                new FileInputStream(file), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                line = line.trim();
                if (line.isEmpty()) continue;
                try {
                    JSONObject obj = new JSONObject(line);
                    String type = obj.optString("type", "");
                    if ("start".equals(type) || "stop".equals(type)) continue;
                    if (obj.optString("action", "").isEmpty()) continue;
                    steps.add(obj);
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return steps;
    }

    // ================= 工具函数 =================

    private static JSONObject ok() {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", true);
        } catch (Throwable ignored) {
        }
        return o;
    }

    private static JSONObject error(String message) {
        JSONObject o = new JSONObject();
        try {
            o.put("ok", false);
            o.put("error", message);
        } catch (Throwable ignored) {
        }
        return o;
    }

    private static String sanitize(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) {
            s = "app_record_" + new SimpleDateFormat("MMdd_HHmm", Locale.US).format(new Date());
        }
        s = s.replaceAll("[^a-zA-Z0-9_\\-\\u4e00-\\u9fa5]", "_");
        if (s.length() > 60) s = s.substring(0, 60);
        return s;
    }

    /** 同名录制自动编号：name.app.jsonl → name_2.app.jsonl → ...（不覆盖已有录制）。 */
    private static File uniqueRecordingFile(File dir, String real) {
        File candidate = new File(dir, real + SUFFIX);
        int n = 2;
        while (candidate.exists()) {
            candidate = new File(dir, real + "_" + n + SUFFIX);
            n++;
        }
        return candidate;
    }

    private static String strArg(Map<String, Object> args, String key, String fallback) {
        if (args == null) return fallback;
        Object v = args.get(key);
        return v == null ? fallback : String.valueOf(v);
    }

    private static long longArg(Map<String, Object> args, String key, long fallback) {
        if (args == null) return fallback;
        Object v = args.get(key);
        if (v instanceof Number) return ((Number) v).longValue();
        if (v instanceof String) {
            try {
                return Long.parseLong(((String) v).trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }

    private static int intArg(Map<String, Object> args, String key, int fallback) {
        return (int) longArg(args, key, fallback);
    }

    private static double numArg(Map<String, Object> args, String key, double fallback) {
        if (args == null) return fallback;
        Object v = args.get(key);
        if (v instanceof Number) return ((Number) v).doubleValue();
        if (v instanceof String) {
            try {
                return Double.parseDouble(((String) v).trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }

    private static boolean boolArg(Map<String, Object> args, String key, boolean fallback) {
        if (args == null) return fallback;
        Object v = args.get(key);
        if (v instanceof Boolean) return (Boolean) v;
        if (v instanceof String) return Boolean.parseBoolean(((String) v).trim());
        return fallback;
    }
}
