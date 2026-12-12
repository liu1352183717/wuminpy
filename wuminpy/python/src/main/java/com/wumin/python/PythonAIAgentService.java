package com.wumin.python;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.content.ContextCompat;

import com.wumin.ai.AIAgentBridge;
import com.wumin.logger.LogManager;
import com.wumin.logger.LogSource;
import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Collections;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 专用于运行 AI Agent 的独立进程（:ai_service）
 * 与普通脚本、UI脚本完全隔离
 */
public class PythonAIAgentService extends Service {
    private static final String TAG = "PythonAIAgentService";

    private String mScriptId;
    private BroadcastReceiver mStopReceiver;
    private BroadcastReceiver mTaskAvailableReceiver;
    private boolean mStopped = false;
    private final Set<String> mFinishedScriptIds =
            Collections.newSetFromMap(new ConcurrentHashMap<>());

    @Override
    public void onCreate() {
        super.onCreate();
        AIAgentBridge.setRuntimeContext(this);

        // ── 前台服务通知，防止被 LMK 杀掉 ──
        String channelId = "ai_agent_runtime_channel";
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    channelId, "AI Agent Runtime", NotificationManager.IMPORTANCE_LOW);
            channel.setDescription("AI 助手后台运行通知");
            channel.setShowBadge(false);
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(channel);
        }

        Intent mainIntent = getPackageManager()
                .getLaunchIntentForPackage(getPackageName());
        PendingIntent pendingIntent = PendingIntent.getActivity(
                this, 0, mainIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification notification = new NotificationCompat.Builder(this, channelId)
                .setContentTitle("🤖 AI Agent 运行中")
                .setContentText("AI 助手正在后台运行")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentIntent(pendingIntent)
                .setCategory(NotificationCompat.CATEGORY_SERVICE)
                .setPriority(NotificationCompat.PRIORITY_LOW)
                .setLocalOnly(true)
                .setOnlyAlertOnce(true)
                .setShowWhen(false)
                .setOngoing(true)
                .build();
        startForeground(1001, notification);

        mStopReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String targetId = intent.getStringExtra(PythonRunner.EXTRA_SCRIPT_ID);
                if (mScriptId != null && mScriptId.equals(targetId)) {
                    Log.i(TAG, "AI Agent 收到停止指令");
                    mStopped = true;
                    final String stoppingId = mScriptId;
                    PythonRunner.stopNativeScript(stoppingId);

                    new Handler(context.getMainLooper()).postDelayed(() -> {
                        if (!stoppingId.equals(mScriptId) || mFinishedScriptIds.contains(stoppingId)) {
                            return;
                        }
                        Log.e(TAG, "停止超时，触发看门狗，强制清理僵尸进程 id=" + stoppingId);
                        notifyFinished(stoppingId, "强制停止 (超时)");
                        android.os.Process.killProcess(android.os.Process.myPid());
                    }, 1000);
                }
            }
        };
        IntentFilter filter = new IntentFilter(PythonRunner.ACTION_STOP_SCRIPT);
        ContextCompat.registerReceiver(this, mStopReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);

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
        String filePath = intent.getStringExtra("script_path");
        final String scriptId = intent.getStringExtra(PythonRunner.EXTRA_SCRIPT_ID);
        mScriptId = scriptId;
        mStopped = false;
        boolean isDebug = intent.getBooleanExtra("is_debug", false);
        AIAgentBridge.setRuntimeContext(this);
        AIAgentBridge.notifyTaskAvailable();
        Log.i(TAG, "🚀 AI Agent 服务启动 id=" + scriptId + " path=" + filePath);

        HandlerThread handlerThread = new HandlerThread("AI-Agent-" + scriptId);
        handlerThread.start();
        new Handler(handlerThread.getLooper()).post(() -> {
            String error = null;
            try {
                LogManager.getInstance().init(this);
                LogManager.setThreadSource(LogSource.AI_AGENT);
                PythonRunner.ensureInitialized(this);
                File pythonHome = new File(getFilesDir(), "usr");
                PythonRunner.runModuleNative(
                        pythonHome.getAbsolutePath(),
                        "wumin_ai.ai_agent",
                        new String[]{scriptId},
                        this,
                        isDebug
                );
            } catch (Throwable t) {
                Log.e(TAG, "脚本执行异常 id=" + scriptId, t);
                LogManager.getInstance().addCrash("AI", "AI script crashed: " + t.getClass().getSimpleName(), stackTraceToString(t));
                LogManager.clearThreadSource();
                PythonRunner.stopNativeScript(scriptId);
                error = t.getMessage() != null ? t.getMessage() : "Python exception";
            } finally {
                LogManager.clearThreadSource();
                notifyFinished(scriptId, error);
                stopSelf(startId);
                handlerThread.quitSafely();

                if (mStopped && scriptId.equals(mScriptId)) {
                    new Handler(getMainLooper()).postDelayed(() -> {
                        Log.i(TAG, "清理独立进程与僵尸子线程");
                        android.os.Process.killProcess(android.os.Process.myPid());
                    }, 200);
                }
            }
        });

        return START_NOT_STICKY;
    }

    private static String stackTraceToString(Throwable t) {
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        t.printStackTrace(pw);
        pw.flush();
        return sw.toString();
    }

    private void notifyFinished(String scriptId, String error) {
        if (scriptId == null || !mFinishedScriptIds.add(scriptId)) return;

        Intent intent = new Intent(PythonRunner.ACTION_SCRIPT_FINISHED);
        intent.putExtra(PythonRunner.EXTRA_SCRIPT_ID, scriptId);
        if (error != null) intent.putExtra(PythonRunner.EXTRA_ERROR, error);
        intent.setPackage(getPackageName());
        sendBroadcast(intent);
        Log.i(TAG, "已发送脚本结束广播 id=" + scriptId);
    }

    @Override
    public void onDestroy() {
        if (mStopReceiver != null) unregisterReceiver(mStopReceiver);
        if (mTaskAvailableReceiver != null) unregisterReceiver(mTaskAvailableReceiver);
        AIAgentBridge.clearRuntimeContext(this);
        // 进程即将销毁，清理 Native 全局引用
        try {
            PythonRunner.cleanup();
        } catch (Exception e) {
            Log.e(TAG, "cleanup native failed", e);
        }
        if (!mStopped) {
            notifyFinished(mScriptId, null);
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
