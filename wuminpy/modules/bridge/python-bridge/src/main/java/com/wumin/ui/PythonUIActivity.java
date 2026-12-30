package com.wumin.ui;

import java.io.File;
import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;
import java.util.List;
import java.util.UUID;

import com.wumin.logger.AppLog;
import com.wumin.logger.LogManager;
import com.wumin.logger.LogSource;
import com.wumin.python.DedicatedScript;
import com.wumin.python.PythonRunner;
import com.wumin.python.UiWarmupService;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.LifecycleObserver;

/**
 * 统一 UI 宿主 Activity（进程 :ui_script）。
 *
 * <p>脚本入口在独立 Python 线程运行；Android 生命周期通过 {@link UiEventSink} 投递到
 * 宿主事件线程，再进入 Python 事件队列。onDestroy 时先投递 destroy 事件并等待 Python
 * 清理（最多 {@link #UI_DESTROY_GRACE_MS}），清理完成后或超时后再结束脚本。</p>
 */
public class PythonUIActivity extends com.wumin.core.ui.BaseHostActivity {

    @Override
    protected boolean paintsPageBackground() {
        return false;
    }

    /** 界面由脚本自己画，不跟 App 配色走：不叠背景档与主色 overlay。 */
    @Override
    protected boolean followsAppPalette() {
        return false;
    }

    /**
     * 脚本内容在页面创建完成后才 setContentView（且根视图自带 padding）。
     * 由本 Activity 把系统栏 inset 加到 android.R.id.content 容器上，避免覆盖脚本根视图的 padding。
     */
    @Override
    protected boolean handlesOwnInsets() {
        return true;
    }

    private static final String TAG = "PythonUIActivity";
    private static final long UI_DESTROY_GRACE_MS = 500L;
    private static final long UI_DESTROY_FORCE_MS = 3000L;
    /**
     * 调试宿主（悬浮界面）接管 destroy 清理时限：为 true 时本 Activity 不启动其内部的
     * 500ms/3000ms 强制 stopNativeScript 定时器，由 UiDebugSessionManager 的统一清理时限
     * 决定何时强制结束进程——避免上层等 4s、底层 500ms 就提前打断 Python 的 on_destroy。
     */
    public static final String EXTRA_DEBUG_MANAGED_DESTROY = "ui_debug_managed_destroy";
    private boolean debugManagedDestroy;

    private static final ConcurrentHashMap<String, PythonUIActivity> ACTIVE_ACTIVITIES =
            new ConcurrentHashMap<>();
    private static final Handler PROCESS_HANDLER = new Handler(Looper.getMainLooper());
    private static final Runnable KILL_IDLE_PROCESS = () -> {
        if (!ACTIVE_ACTIVITIES.isEmpty()) {
            AppLog.i(TAG, "Skip UI process kill, activity reopened");
            return;
        }
        AppLog.i(TAG, "All UI scripts closed, kill UI process");
        try {
            PythonRunner.cleanup();
        } catch (Throwable ignored) {
        }
        android.os.Process.killProcess(android.os.Process.myPid());
    };

    private static volatile PythonUIActivity currentActivity;

    private DedicatedScript runtime;
    private String scriptId;

    /**
     * 当前 UI 脚本的 task id。旧的非 DedicatedScript 启动路径（如宿主悬浮 Activity 调试）
     * 没有 runtime，但 scriptId 同样有效——wumin.util.resources 的按任务清理依赖它。
     */
    public String getScriptTaskId() { return scriptId; }

    /** PythonRunner passes this Activity to the script. Check identity as
     * well as task ID because Android can recreate a window with the same ID. */
    public final boolean ownsScriptWindow(String taskId) {
        return !destroyStarted && getActivityForScript(taskId) == this;
    }

    // Activities are constructed on the main looper. A script starting in
    // parallel with onCreate must not queue a synchronous lookup behind layout.
    private final android.view.Choreographer scriptChoreographer =
            android.view.Choreographer.getInstance();

    public android.view.Choreographer getScriptChoreographer() {
        return scriptChoreographer;
    }
    private String scriptPath;
    private boolean debug;
    private boolean finishedNotified;
    /** 最近一次脚本执行的错误（成功/取消为 null）；供宿主调试（悬浮界面）展示真实错误。 */
    private volatile String lastScriptError;
    private OnBackPressedCallback backCallback;
    private BroadcastReceiver stopReceiver;
    private static final String SAVED_UI_STATE_KEY = "wumin.ui.saved_state";
    private volatile String savedUiState;
    private android.view.ViewGroup scriptContent;

    // ---- 生命周期事件投递 ----
    private final Object eventLock = new Object();
    private final ArrayList<String[]> pendingUiEvents = new ArrayList<>();
    private UiEventSink uiEventSink;
    private final UiConfigurationObserver configurationObserver =
            new UiConfigurationObserver(() -> deliverUiEvent("configuration", ""));
    private HandlerThread eventThread;
    private Handler eventHandler;

    // ---- 销毁清理 ----
    private volatile boolean destroyStarted;
    private volatile boolean destroyHandled;
    private volatile boolean scriptReturned;
    private boolean destroyCompleted;
    private final Runnable destroyTimeoutRunnable = () -> {
        if (!destroyCompleted) {
            AppLog.w(TAG, "UI destroy grace expired, force finish id=" + scriptId);
            destroyHandled = true;
            completeDestroyOnce();
        }
    };
    private final Runnable destroyForceRunnable = () -> {
        if (!destroyCompleted) {
            AppLog.w(TAG, "UI destroy still pending after extended grace, force finish id=" + scriptId);
            destroyHandled = true;
            completeDestroyOnce();
        }
    };

    public static PythonUIActivity getActivityForScript(String scriptId) {
        if (scriptId == null || scriptId.trim().isEmpty()) {
            return null;
        }
        return ACTIVE_ACTIVITIES.get(scriptId);
    }

    public static PythonUIActivity getCurrentActivity() {
        return currentActivity;
    }

    public static PythonUIActivity getOnlyActivity() {
        if (ACTIVE_ACTIVITIES.size() != 1) {
            return null;
        }
        return ACTIVE_ACTIVITIES.values().iterator().next();
    }

    public static int getActiveActivityCount() {
        return ACTIVE_ACTIVITIES.size();
    }

    private long createdUptime;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        boolean dedicated = getIntent().hasExtra(DedicatedScript.HOST);
        boolean prewarmed = UiWarmupService.claim(this, dedicated);
        createdUptime = android.os.SystemClock.uptimeMillis();
        super.onCreate(savedInstanceState);
        if (savedInstanceState != null) {
            String restored = savedInstanceState.getString(SAVED_UI_STATE_KEY);
            if (restored != null && !restored.isEmpty()) {
                savedUiState = restored;
            }
        }
        installScriptContentInsets();
        cancelPendingProcessKill();
        LogManager.getInstance().init(this);
        readIntent();
        registerActivity();
        recordUiEvent("create", "");

        // Dedicated tasks are serialized by the host. A restored, stale Intent
        // must not close a newer Activity before the host checks its identity.
        if (!dedicated) {
            for (PythonUIActivity other : new java.util.ArrayList<>(ACTIVE_ACTIVITIES.values())) {
                if (other != this && !other.isFinishing()) {
                    try {
                        other.finish();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }

        if (scriptPath == null || scriptPath.trim().isEmpty()) {
            AppLog.e(TAG, "Missing UI script path, finish activity id=" + scriptId);
            finish();
            return;
        }

        if (dedicated) {
            runtime = new DedicatedScript(getIntent(), true, this::startScriptThread, this::finish, null);
            runtime.connect(prewarmed, savedUiState != null);
        } else {
            registerStopReceiver();
            startScriptThread();
        }
        ensureScriptContentContainer();
        reportFirstFrame();
    }

    /**
     * Install an empty content container synchronously in onCreate so AppCompat's
     * first setContentView inflation overlaps with Python script startup on the
     * script thread.  The script later only adds its root view to this container.
     */
    private void ensureScriptContentContainer() {
        if (scriptContent != null) return;
        try {
            android.widget.FrameLayout container = new android.widget.FrameLayout(this);
            container.setLayoutParams(new android.view.ViewGroup.LayoutParams(
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.MATCH_PARENT));
            setContentView(container);
            scriptContent = container;
        } catch (Throwable t) {
            AppLog.w(TAG, "ensureScriptContentContainer failed: " + t);
        }
    }

    /** Attach the script root view to the pre-created container (main thread only). */
    public void setScriptContentView(android.view.View view,
                                     android.view.ViewGroup.LayoutParams lp) {
        long startedAt = System.nanoTime();
        if (scriptContent != null) {
            android.view.ViewParent parent = view.getParent();
            if (parent instanceof android.view.ViewGroup) {
                ((android.view.ViewGroup) parent).removeView(view);
            }
            if (lp != null) {
                scriptContent.addView(view, lp);
            } else {
                scriptContent.addView(view);
            }
        } else {
            setContentView(view, lp);
        }
        android.util.Log.i("WuminUIStartup", "setScriptContentView body="
                + ((System.nanoTime() - startedAt) / 1000000.0) + "ms container="
                + (scriptContent != null));
    }

    private void installScriptContentInsets() {
        try {
            ViewCompat.setOnApplyWindowInsetsListener(getWindow().getDecorView(), (v, insets) -> {
                android.view.ViewGroup content = findViewById(android.R.id.content);
                if (content != null) {
                    Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
                    content.setPadding(bars.left, bars.top, bars.right, bars.bottom);
                }
                return insets;
            });
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onContentChanged() {
        super.onContentChanged();
        // 脚本是异步 setContentView 的，首轮 inset 分发发生在内容设置之前，需要重新请求一次。
        try {
            getWindow().getDecorView().requestApplyInsets();
        } catch (Throwable ignored) {
        }
    }

    /** 脚本在独立线程运行，不占用 Android 主线程。 */
    private void startScriptThread() {
        UiWarmupService.startScript("PythonUI-" + scriptId, this::runScript);
    }

    /** 记录「Activity 创建 → 首帧绘制」耗时，便于没有 adb 时看启动性能。 */
    private void reportFirstFrame() {
        try {
            final android.view.View decor = getWindow().getDecorView();
            decor.getViewTreeObserver().addOnPreDrawListener(
                    new android.view.ViewTreeObserver.OnPreDrawListener() {
                        @Override
                        public boolean onPreDraw() {
                            try {
                                decor.getViewTreeObserver().removeOnPreDrawListener(this);
                                long cost = android.os.SystemClock.uptimeMillis() - createdUptime;
                                LogManager.getInstance().addLog(
                                        "UI 首帧 " + cost + "ms script=" + scriptId,
                                        false, com.wumin.logger.LogSource.SCRIPT);
                            } catch (Throwable ignored) {
                            }
                            return true;
                        }
                    });
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        recordUiEvent("start", "");
    }

    @Override
    protected void onResume() {
        super.onResume();
        currentActivity = this;
        recordUiEvent("resume", "");
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (currentActivity == this) {
            currentActivity = null;
        }
        recordUiEvent("pause", "");
    }

    @Override
    protected void onStop() {
        super.onStop();
        recordUiEvent("stop", "");
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        String state = savedUiState;
        if (state != null && !state.isEmpty()) {
            outState.putString(SAVED_UI_STATE_KEY, state);
        }
    }

    /** Python 侧写入的跨进程界面状态快照（JSON）。在主线程调用。 */
    public void setUiSavedState(String json) {
        savedUiState = json == null ? null : json;
    }

    /** Python 侧进程重建后取走一次状态快照。在主线程调用。 */
    public String takeUiSavedState() {
        String state = savedUiState;
        savedUiState = null;
        return state;
    }

    @Override
    protected void onDestroy() {
        AppLog.i(TAG, "onDestroy id=" + scriptId);
        synchronized (eventLock) {
            destroyStarted = true;
            configurationObserver.detach();
        }
        recordUiEvent("destroy", "");
        PROCESS_HANDLER.removeCallbacks(destroyTimeoutRunnable);
        PROCESS_HANDLER.removeCallbacks(destroyForceRunnable);
        if (runtime != null && runtime.rejected()) {
            unregisterActivity();
            if (ACTIVE_ACTIVITIES.isEmpty()) UiWarmupService.releaseUnusedClaim(this);
            super.onDestroy();
            return;
        }
        if (!debugManagedDestroy) {
            PROCESS_HANDLER.postDelayed(destroyTimeoutRunnable, UI_DESTROY_GRACE_MS);
            PROCESS_HANDLER.postDelayed(destroyForceRunnable, UI_DESTROY_FORCE_MS);
        }
        if (runtime != null) {
            unregisterActivity();
            super.onDestroy();
            return;
        }
        unregisterStopReceiver();
        unregisterActivity();
        super.onDestroy();
    }

    /**
     * Python 框架在 on_destroy 清理完成、准备退出脚本时调用。
     * 若脚本线程已返回则立即完成宿主清理，否则等脚本返回后完成；超时由宿主强制完成。
     */
    public void notifyUiDestroyHandled() {
        PROCESS_HANDLER.post(() -> {
            if (!destroyStarted || destroyCompleted) {
                return;
            }
            destroyHandled = true;
            if (scriptReturned) {
                completeDestroyOnce();
            }
        });
    }

    private void completeDestroyOnce() {
        if (destroyCompleted) {
            return;
        }
        destroyCompleted = true;
        PROCESS_HANDLER.removeCallbacks(destroyTimeoutRunnable);
        PROCESS_HANDLER.removeCallbacks(destroyForceRunnable);
        if (runtime != null) {
            runtime.destroyed();
            return;
        }
        finishNonRuntimeDestroy();
    }

    private void finishNonRuntimeDestroy() {
        notifyFinished();
        PythonRunner.stopNativeScript(scriptId);
        PythonRunner.clearScriptObjects(scriptId);
        cleanupProcessIfIdle();
    }

    /**
     * 注册 Python 侧事件接收器。之前产生的生命周期事件会按顺序补发。
     * 传入的实现应为 {@link UiEventSink} 的 Java 代理对象。
     */
    public void setUiEventSink(Object sink) {
        if (!(sink instanceof UiEventSink)) {
            AppLog.e(TAG, "setUiEventSink: sink does not implement UiEventSink: " + sink);
            return;
        }
        List<String[]> pending;
        synchronized (eventLock) {
            uiEventSink = (UiEventSink) sink;
            if (!destroyStarted) configurationObserver.attach(this);
            ensureEventThreadLocked();
            pending = new ArrayList<>(pendingUiEvents);
            pendingUiEvents.clear();
        }
        for (String[] event : pending) {
            deliverUiEvent(event[0], event[1]);
        }
    }

    public void clearUiEventSink() {
        synchronized (eventLock) {
            uiEventSink = null;
            configurationObserver.detach();
        }
    }

    private void recordUiEvent(String name, String payload) {
        String data = payload == null ? "" : payload;
        synchronized (eventLock) {
            if (uiEventSink == null || eventHandler == null) {
                pendingUiEvents.add(new String[]{name, data});
                return;
            }
        }
        deliverUiEvent(name, data);
    }

    private void deliverUiEvent(String name, String payload) {
        Handler handler;
        synchronized (eventLock) {
            if (uiEventSink == null || eventHandler == null) {
                pendingUiEvents.add(new String[]{name, payload == null ? "" : payload});
                return;
            }
            handler = eventHandler;
        }
        handler.post(() -> {
            UiEventSink sink;
            synchronized (eventLock) {
                sink = uiEventSink;
            }
            if (sink == null) {
                return;
            }
            try {
                sink.onEvent(name, payload == null ? "" : payload);
            } catch (Throwable t) {
                AppLog.e(TAG, "UI event sink failed for " + name + " id=" + scriptId, t);
            }
        });
    }

    private void ensureEventThreadLocked() {
        if (eventHandler != null) {
            return;
        }
        eventThread = new HandlerThread("UiEvent-" + scriptId);
        eventThread.start();
        eventHandler = new Handler(eventThread.getLooper());
    }

    public void setBackHandler(boolean enabled, Object handler) {
        Runnable apply = () -> {
            if (backCallback != null) {
                backCallback.remove();
            }
            backCallback = new OnBackPressedCallback(enabled) {
                @Override
                public void handleOnBackPressed() {
                    if (handler instanceof Runnable) {
                        ((Runnable) handler).run();
                    }
                }
            };
            getOnBackPressedDispatcher().addCallback(this, backCallback);
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            apply.run();
        } else {
            runOnUiThread(apply);
        }
    }

    public void setBackHandlerEnabled(boolean enabled) {
        Runnable apply = () -> {
            if (backCallback != null) {
                backCallback.setEnabled(enabled);
            }
        };
        if (Looper.myLooper() == Looper.getMainLooper()) {
            apply.run();
        } else {
            runOnUiThread(apply);
        }
    }

    public void addObserver(Object observer) {
        if (observer instanceof LifecycleObserver) {
            getLifecycle().addObserver((LifecycleObserver) observer);
        } else {
            AppLog.e(TAG, "Observer does not implement LifecycleObserver: " + observer);
        }
    }

    private void readIntent() {
        Intent intent = getIntent();
        scriptId = intent.getStringExtra(PythonRunner.EXTRA_SCRIPT_ID);
        if (scriptId == null || scriptId.trim().isEmpty()) {
            scriptId = "ui_" + UUID.randomUUID().toString().replace("-", "");
        }
        scriptPath = intent.getStringExtra("script_path");
        debug = intent.getBooleanExtra("is_debug", false);
        debugManagedDestroy = intent.getBooleanExtra(EXTRA_DEBUG_MANAGED_DESTROY, false);
    }

    private void registerActivity() {
        ACTIVE_ACTIVITIES.put(scriptId, this);
        currentActivity = this;
        AppLog.i(TAG, "onCreate id=" + scriptId + " path=" + scriptPath);
    }

    private void unregisterActivity() {
        ACTIVE_ACTIVITIES.remove(scriptId, this);
        if (currentActivity == this) {
            currentActivity = null;
        }
    }

    private void registerStopReceiver() {
        stopReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String targetId = intent.getStringExtra(PythonRunner.EXTRA_SCRIPT_ID);
                if (scriptId.equals(targetId)) {
                    AppLog.i(TAG, "Stop UI script id=" + scriptId);
                    finish();
                }
            }
        };
        IntentFilter filter = new IntentFilter(PythonRunner.ACTION_STOP_SCRIPT);
        ContextCompat.registerReceiver(
                this,
                stopReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
        );
    }

    private void unregisterStopReceiver() {
        if (stopReceiver != null) {
            unregisterReceiver(stopReceiver);
            stopReceiver = null;
        }
    }

    private void runScript() {
        LogManager.setThreadSource(LogSource.SCRIPT);
        String scriptName = scriptPath != null && !scriptPath.trim().isEmpty()
                ? scriptPath.substring(scriptPath.lastIndexOf('/') + 1)
                : scriptId;
        LogManager.setThreadTag(scriptName);
        String error = "UI script did not start";
        boolean cancelled = runtime != null && runtime.cancelled();
        try {
            if (!cancelled) {
                PythonRunner.Result result = PythonRunner.execute(this,
                        PythonRunner.Request.ui(scriptPath, scriptId, debug));
                error = result.error();
                lastScriptError = error;
            }
        } catch (Throwable t) {
            AppLog.e(TAG, "UI script crashed id=" + scriptId, t);
            lastScriptError = "UI script crashed: " + t;
        } finally {
            LogManager.clearThreadTag();
            LogManager.clearThreadSource();
        }

        scriptReturned = true;
        if (runtime != null) {
            runtime.returned(error);
        } else if (error != null && !isFinishing()) {
            finish();
        }
        if (destroyStarted && destroyHandled) {
            PROCESS_HANDLER.post(this::completeDestroyOnce);
        }
    }

    private void notifyFinished() {
        if (finishedNotified) {
            return;
        }
        finishedNotified = true;
        Intent intent = new Intent(PythonRunner.ACTION_SCRIPT_FINISHED);
        intent.setPackage(getPackageName());
        intent.putExtra(PythonRunner.EXTRA_SCRIPT_ID, scriptId);
        sendBroadcast(intent);
        AppLog.i(TAG, "Sent script finished broadcast id=" + scriptId);
    }

    /** 最近一次脚本错误（供 VirtualUi debug 的 host 读取）；成功/取消返回 null。 */
    public String getLastScriptError() {
        return lastScriptError;
    }

    /** runScript 是否已经返回（脚本退出/清理完成的信号；调试宿主据此结束进程）。 */
    public boolean isScriptReturned() {
        return scriptReturned;
    }

    private void cleanupProcessIfIdle() {
        if (!ACTIVE_ACTIVITIES.isEmpty()) {
            return;
        }
        // 保活 60 秒：重复运行界面时复用已预热的进程（类已加载、解释器已初始化）。
        // 真正清理与退出放到 KILL_IDLE_PROCESS 里延迟执行。
        PROCESS_HANDLER.removeCallbacks(KILL_IDLE_PROCESS);
        PROCESS_HANDLER.postDelayed(KILL_IDLE_PROCESS, 60_000);
    }

    private static void cancelPendingProcessKill() {
        PROCESS_HANDLER.removeCallbacks(KILL_IDLE_PROCESS);
    }
}
