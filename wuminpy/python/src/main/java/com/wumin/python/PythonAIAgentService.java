package com.wumin.python;

import android.app.Notification;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.IBinder;
import android.util.Log;

import androidx.core.content.ContextCompat;

import com.wumin.ai.AIAgentBridge;
import com.wumin.logger.LogManager;
import com.wumin.logger.LogSource;
import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;

/**
 * 专用于运行 AI Agent 的独立进程（:ai_service）
 * 与普通脚本、UI脚本完全隔离
 */
public class PythonAIAgentService extends Service {
    private static final String TAG = "PythonAIAgentService";

    private String mScriptId;
    private BroadcastReceiver mTaskAvailableReceiver;
    private DedicatedScript runtime;

    public String getScriptTaskId() { return mScriptId; }

    @Override
    public void onCreate() {
        super.onCreate();
        AIAgentBridge.setRuntimeContext(this);

        // 跨进程（:ai_service），无法共享主进程的聚合通知，保留独立一条，
        // 但渠道/图标/分组与主 App 保持一致。
        com.wumin.core.NotificationChannels.ensureAll(this);
        Notification notification = com.wumin.core.NotificationFacade
                .ongoing(this, com.wumin.core.NotificationChannels.AI_AGENT,
                        "🤖 AI Agent 运行中", "AI 助手正在后台运行",
                        com.wumin.core.NotificationFacade.openApp(this, null))
                .setLocalOnly(true)
                .build();
        startForeground(1004, notification);

        mTaskAvailableReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                AIAgentBridge.notifyTaskAvailable();
            }
        };
        IntentFilter taskFilter = new IntentFilter(AIAgentBridge.ACTION_AI_TASK_AVAILABLE);
        ContextCompat.registerReceiver(this, mTaskAvailableReceiver, taskFilter, ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (runtime != null) {
            AIAgentBridge.notifyTaskAvailable();
            return START_NOT_STICKY;
        }
        if (intent == null || !intent.hasExtra(DedicatedScript.HOST)
                || intent.getStringExtra(PythonRunner.EXTRA_SCRIPT_ID) == null) {
            stopSelf(startId);
            return START_NOT_STICKY;
        }
        mScriptId = intent.getStringExtra(PythonRunner.EXTRA_SCRIPT_ID);
        boolean debug = intent.getBooleanExtra("is_debug", false);
        runtime = new DedicatedScript(intent, false, () ->
                new Thread(() -> runAgent(debug), "AI-Agent-" + mScriptId).start(), this::stopSelf,
                AIAgentBridge::stopWaitingForTasks);
        runtime.connect(false);
        return START_NOT_STICKY;
    }

    private void runAgent(boolean debug) {
        String error = "AI script did not start";
        try {
            LogManager.getInstance().init(this);
            LogManager.setThreadSource(LogSource.AI_AGENT);
            AIAgentBridge.notifyTaskAvailable();
            PythonRunner.ensureInitialized(this);
            if (runtime.cancelled()) return;
            error = PythonRunner.execute(this,
                    PythonRunner.Request.module("wumin.ai.ai_agent", mScriptId, debug)).error();
        } catch (Throwable failure) {
            Log.e(TAG, "AI Agent 执行异常 id=" + mScriptId, failure);
            LogManager.getInstance().addCrash("AI", failure.toString(), stackTraceToString(failure));
        } finally {
            LogManager.clearThreadSource();
            runtime.returned(error);
        }
    }

    private static String stackTraceToString(Throwable t) {
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        t.printStackTrace(pw);
        pw.flush();
        return sw.toString();
    }

    @Override
    public void onDestroy() {
        if (mTaskAvailableReceiver != null) unregisterReceiver(mTaskAvailableReceiver);
        AIAgentBridge.clearRuntimeContext(this);
        if (runtime != null) runtime.destroyed();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
