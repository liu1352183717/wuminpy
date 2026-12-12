package com.wumin.ui;

import java.io.File;
import java.util.concurrent.ConcurrentHashMap;
import java.util.UUID;

import com.wumin.logger.AppLog;
import com.wumin.logger.LogManager;
import com.wumin.logger.LogSource;
import com.wumin.python.PythonRunner;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.LifecycleObserver;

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

    private static final String TAG = "PythonUIActivity";
    private static final ConcurrentHashMap<String, PythonUIActivity> ACTIVE_ACTIVITIES =
            new ConcurrentHashMap<>();
    private static final Handler PROCESS_HANDLER = new Handler(android.os.Looper.getMainLooper());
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

    private String scriptId;
    private String scriptPath;
    private boolean debug;
    private boolean finishedNotified;
    private OnBackPressedCallback backCallback;
    private BroadcastReceiver stopReceiver;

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
        createdUptime = android.os.SystemClock.uptimeMillis();
        super.onCreate(savedInstanceState);
        cancelPendingProcessKill();
        LogManager.getInstance().init(this);
        PythonRunner.ensureInitialized(this);

        readIntent();
        registerActivity();

        // 新界面启动时关闭上一次残留的界面，避免用户点到已失效的旧界面
        for (PythonUIActivity other : new java.util.ArrayList<>(ACTIVE_ACTIVITIES.values())) {
            if (other != this && !other.isFinishing()) {
                try {
                    other.finish();
                } catch (Throwable ignored) {
                }
            }
        }

        if (scriptPath == null || scriptPath.trim().isEmpty()) {
            AppLog.e(TAG, "Missing UI script path, finish activity id=" + scriptId);
            finish();
            return;
        }

        registerStopReceiver();
        runOnUiThread(this::runScript);
        reportFirstFrame();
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
    protected void onResume() {
        super.onResume();
        currentActivity = this;
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (currentActivity == this) {
            currentActivity = null;
        }
    }

    @Override
    protected void onDestroy() {
        AppLog.i(TAG, "onDestroy id=" + scriptId);
        unregisterStopReceiver();
        notifyFinished();
        unregisterActivity();
        super.onDestroy();
        PythonRunner.stopNativeScript(scriptId);
        PythonRunner.clearScriptObjects(scriptId);
        cleanupProcessIfIdle();
    }

    public void setBackHandler(boolean enabled, Object handler) {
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
    }

    public void setBackHandlerEnabled(boolean enabled) {
        if (backCallback != null) {
            backCallback.setEnabled(enabled);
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
        int status = -1;
        try {
            File pythonHome = new File(getFilesDir(), "usr");
            status = PythonRunner.runFileNative(
                    pythonHome.getAbsolutePath(),
                    new String[]{scriptPath, scriptId},
                    this,
                    debug,
                    true
            );
        } catch (Throwable t) {
            AppLog.e(TAG, "UI script crashed id=" + scriptId, t);
        } finally {
            LogManager.clearThreadTag();
            LogManager.clearThreadSource();
        }

        if (status != 0 && !isFinishing()) {
            finish();
        }
    }

    private void notifyFinished() {
        if (finishedNotified) {
            return;
        }
        finishedNotified = true;
        Intent intent = new Intent(PythonRunner.ACTION_SCRIPT_FINISHED);
        intent.putExtra(PythonRunner.EXTRA_SCRIPT_ID, scriptId);
        sendBroadcast(intent);
        AppLog.i(TAG, "Sent script finished broadcast id=" + scriptId);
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
