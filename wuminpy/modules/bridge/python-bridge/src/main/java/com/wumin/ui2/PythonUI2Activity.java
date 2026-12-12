package com.wumin.ui2;

import java.io.File;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.json.JSONException;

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
import android.os.Looper;
import android.widget.FrameLayout;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

public class PythonUI2Activity extends com.wumin.core.ui.BaseHostActivity {

    @Override
    protected boolean paintsPageBackground() {
        return false;
    }

    /** 界面由脚本自己画，不跟 App 配色走：不叠背景档与主色 overlay。 */
    @Override
    protected boolean followsAppPalette() {
        return false;
    }

    private static final String TAG = "PythonUI2Activity";
    private static volatile PythonUI2Activity currentActivity;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private String scriptId;
    private String scriptPath;
    private boolean debug;
    private FrameLayout content;
    private PythonUI2Renderer renderer;
    private BroadcastReceiver stopReceiver;
    private volatile boolean destroyed;

    public static PythonUI2Activity getCurrentActivity() {
        return currentActivity;
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LogManager.getInstance().init(this);
        PythonRunner.ensureInitialized(this);
        scriptId = getIntent().getStringExtra(PythonRunner.EXTRA_SCRIPT_ID);
        scriptPath = getIntent().getStringExtra("script_path");
        debug = getIntent().getBooleanExtra("is_debug", false);
        if (scriptId == null || scriptPath == null || scriptPath.trim().isEmpty()) {
            finish();
            return;
        }

        content = new FrameLayout(this);
        setContentView(content);
        renderer = new PythonUI2Renderer(this);
        currentActivity = this;
        registerStopReceiver();
        Thread scriptThread = new Thread(this::runScript, "PythonUI2-" + scriptId);
        scriptThread.start();
    }

    @Override
    protected void onResume() {
        super.onResume();
        currentActivity = this;
    }

    @Override
    protected void onPause() {
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        if (currentActivity == this) currentActivity = null;
        if (stopReceiver != null) {
            unregisterReceiver(stopReceiver);
            stopReceiver = null;
        }
        Intent finished = new Intent(PythonRunner.ACTION_SCRIPT_FINISHED);
        finished.putExtra(PythonRunner.EXTRA_SCRIPT_ID, scriptId);
        sendBroadcast(finished);
        PythonRunner.stopNativeScript(scriptId);
        PythonRunner.clearScriptObjects(scriptId);
        super.onDestroy();
    }

    public void render(String json, PythonUI2EventSink sink) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            renderOnMain(json, sink);
            return;
        }
        CountDownLatch completed = new CountDownLatch(1);
        Throwable[] error = new Throwable[1];
        mainHandler.post(() -> {
            try {
                if (!destroyed) renderOnMain(json, sink);
            } catch (Throwable failure) {
                error[0] = failure;
            } finally {
                completed.countDown();
            }
        });
        try {
            if (!completed.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting for native UI render");
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while rendering native UI", interrupted);
        }
        if (error[0] != null) {
            throw new IllegalStateException("Native UI render failed", error[0]);
        }
        if (destroyed) throw new IllegalStateException("UI activity has been destroyed");
    }

    private void renderOnMain(String json, PythonUI2EventSink sink) {
        try {
            renderer.render(content, json, sink);
        } catch (JSONException | RuntimeException error) {
            throw new IllegalArgumentException("Invalid UI2 tree", error);
        }
    }

    private void runScript() {
        String name = scriptPath.substring(scriptPath.lastIndexOf('/') + 1);
        LogManager.setThreadSource(LogSource.SCRIPT);
        LogManager.setThreadTag(name);
        int status = 1;
        try {
            File pythonHome = new File(getFilesDir(), "usr");
            status = PythonRunner.runFileNative(
                    pythonHome.getAbsolutePath(),
                    new String[]{scriptPath, scriptId},
                    this,
                    debug,
                    true
            );
        } catch (Throwable error) {
            AppLog.e(TAG, "UI2 script crashed id=" + scriptId, error);
        } finally {
            LogManager.clearThreadTag();
            LogManager.clearThreadSource();
        }
        if (status != 0) mainHandler.post(this::finish);
    }

    private void registerStopReceiver() {
        stopReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (scriptId.equals(intent.getStringExtra(PythonRunner.EXTRA_SCRIPT_ID))) {
                    finish();
                }
            }
        };
        ContextCompat.registerReceiver(
                this,
                stopReceiver,
                new IntentFilter(PythonRunner.ACTION_STOP_SCRIPT),
                ContextCompat.RECEIVER_NOT_EXPORTED
        );
    }
}
