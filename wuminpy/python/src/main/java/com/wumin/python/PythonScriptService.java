package com.wumin.python;

import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.IBinder;
import android.os.Looper;
import android.os.RemoteException;
import android.util.Log;

import androidx.core.content.ContextCompat;

import com.wumin.plugin.sdk.IPluginCallback;
import com.wumin.plugin.sdk.IPluginHost;
import com.wumin.plugin.sdk.PluginInfo;
import com.wumin.logger.LogManager;
import com.wumin.logger.LogSource;

import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.UUID;

/**
 * Background script service running in an independent process (:script_1 .. :script_5).
 *
 * Communication:
 *   - startService → prepare script path/id
 *   - bindService   → returns IPluginHost.Stub
 *   - Host calls onActivate(config) → launches Python script
 *   - Host calls call(method, params) → enqueues RPC event → waits for result
 *   - Host calls onEvent(type, data)  → enqueues to PythonBridge event queue
 *   - Script sends events/status via PythonPluginBridge → IPluginCallback (AIDL)
 */
public class PythonScriptService extends Service {
    private static final String TAG = "PythonScriptService";

    private String mScriptId;
    private String mScriptPath;
    private boolean mIsDebug;
    private IPluginCallback mHostCallback;
    private volatile boolean mScriptRunning;
    // 进程池是先 bindService 再 startService 的：onActivate 偶尔比
    // onStartCommand 早 1ms 到达。那时 mScriptPath 还是 null，launchScript()
    // 会直接 return 且再也不会被调用 —— 脚本从此不执行（run_id 有值、
    // 池里 busy 一直挂着），这就是「脚本卡住」的真身。用这个标记接住。
    private volatile boolean mPendingLaunch;
    private volatile boolean mStopped;

    private BroadcastReceiver mStopReceiver;
    private HandlerThread mScriptThread;
    private Handler mScriptHandler;

    // ── IPluginHost.Stub ─────────────────────────────────────────────────────

    private final IPluginHost.Stub mBinder = new IPluginHost.Stub() {

        @Override
        public void onActivate(Bundle config) throws RemoteException {
            Log.i(TAG, "onActivate scriptId=" + mScriptId);

            // Extract host callback
            IBinder cbBinder = config.getBinder(com.wumin.plugin.sdk.PluginConstants.KEY_HOST_CALLBACK);
            if (cbBinder != null) {
                mHostCallback = IPluginCallback.Stub.asInterface(cbBinder);
                PythonPluginBridge.setHostCallback(mHostCallback);
            }

            // Extract optional config
            if (config.containsKey("config_json")) {
                PythonPluginBridge.setActivationConfig(config.getString("config_json"));
            }

            // Launch the Python script
            if (mScriptPath == null) {
                Log.w(TAG, "onActivate 早于 onStartCommand，先挂起，等路径到位再启动");
                mPendingLaunch = true;
                return;
            }
            launchScript();
        }

        @Override
        public void onDeactivate() throws RemoteException {
            Log.i(TAG, "onDeactivate scriptId=" + mScriptId);
            mStopped = true;
            PythonPluginBridge.setHostCallback(null);
            mHostCallback = null;

            // Signal Python to clean up
            PythonPluginBridge.queueIncomingEvent("__deactivate__", "{}");
            PythonRunner.stopNativeScript(mScriptId);

            // Delayed cleanup
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                if (mScriptRunning) {
                    // 放宽到 5 秒：脚本在收尾写文件时被强杀会丢数据，宁可多等一会儿
                    Log.e(TAG, "Deactivate timeout, force-killing process id=" + mScriptId);
                    notifyFinished("强制停止 (超时)");
                    android.os.Process.killProcess(android.os.Process.myPid());
                }
            }, 5000);
        }

        @Override
        public Bundle call(String method, Bundle params) throws RemoteException {
            if (mStopped || !mScriptRunning) {
                Bundle error = new Bundle();
                error.putString("error", "Script not running");
                return error;
            }

            String callId = UUID.randomUUID().toString();

            // Build _python_plugin_call event
            try {
                org.json.JSONObject evt = new org.json.JSONObject();
                org.json.JSONObject data = new org.json.JSONObject();
                data.put("callId", callId);
                data.put("method", method);

                // Convert Bundle params to JSON
                org.json.JSONObject paramsJson = new org.json.JSONObject();
                if (params != null) {
                    for (String key : params.keySet()) {
                        paramsJson.put(key, params.get(key));
                    }
                }
                data.put("params", paramsJson);
                evt.put("type", "_python_plugin_call");
                evt.put("data", data);

                PythonPluginBridge.queueIncomingEvent("_python_plugin_call", data.toString());
            } catch (Exception e) {
                Log.e(TAG, "call: failed to build event", e);
                Bundle error = new Bundle();
                error.putString("error", "Internal error: " + e.getMessage());
                return error;
            }

            // Wait for Python SDK to handle via @export / @on_call
            Bundle result = PythonPluginBridge.waitForCallResult(callId, 5000);
            if (result.containsKey("error") && "Call timeout".equals(result.getString("error"))) {
                Log.w(TAG, "call timeout: method=" + method + " scriptId=" + mScriptId);
            }
            return result;
        }

        @Override
        public void onEvent(String eventType, Bundle data) throws RemoteException {
            if (mStopped) return;
            try {
                String jsonData;
                if (data != null && data.containsKey("json")) {
                    jsonData = data.getString("json");
                } else {
                    jsonData = bundleToJson(data);
                }
                PythonPluginBridge.queueIncomingEvent(eventType, jsonData);
            } catch (Exception e) {
                Log.e(TAG, "onEvent error", e);
            }
        }

        @Override
        public PluginInfo getPluginInfo() throws RemoteException {
            PluginInfo info = new PluginInfo();
            info.pluginId = mScriptId != null ? mScriptId : "unknown";
            info.pluginName = mScriptPath != null
                    ? mScriptPath.substring(mScriptPath.lastIndexOf('/') + 1) : "script";
            info.pluginType = "python";
            info.entryPoint = mScriptPath;
            return info;
        }
    };

    // ── Service lifecycle ────────────────────────────────────────────────────

    @Override
    public IBinder onBind(Intent intent) {
        return mBinder;
    }

    @Override
    public void onCreate() {
        super.onCreate();

        // Broadcast receiver for legacy stop signal
        mStopReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String targetId = intent.getStringExtra(PythonRunner.EXTRA_SCRIPT_ID);
                if (mScriptId != null && mScriptId.equals(targetId)) {
                    Log.i(TAG, "收到停止广播 id=" + targetId);
                    mStopped = true;
                    PythonRunner.stopNativeScript(mScriptId);
                    new Handler(Looper.getMainLooper()).postDelayed(() -> {
                        notifyFinished("强制停止 (超时)");
                        android.os.Process.killProcess(android.os.Process.myPid());
                    }, 2000);
                }
            }
        };
        IntentFilter filter = new IntentFilter(PythonRunner.ACTION_STOP_SCRIPT);
        ContextCompat.registerReceiver(this, mStopReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null) {
            mScriptPath = intent.getStringExtra("script_path");
            mScriptId = intent.getStringExtra(PythonRunner.EXTRA_SCRIPT_ID);
            mIsDebug = intent.getBooleanExtra("is_debug", false);
            Log.i(TAG, "onStartCommand id=" + mScriptId + " path=" + mScriptPath);
            if (mPendingLaunch && !mScriptRunning) {
                mPendingLaunch = false;
                launchScript();
            }
        }
        return START_NOT_STICKY;
    }

    // ── Script execution ─────────────────────────────────────────────────────

    private void launchScript() {
        if (mScriptRunning || mScriptPath == null) return;
        mScriptRunning = true;
        final String scriptName = mScriptPath.substring(mScriptPath.lastIndexOf('/') + 1);

        PythonPluginBridge.setPluginId(mScriptId);

        mScriptThread = new HandlerThread("PyScript-" + mScriptId);
        mScriptThread.start();
        mScriptHandler = new Handler(mScriptThread.getLooper());

        ScriptContextWrapper scriptCtx = new ScriptContextWrapper(this);

        mScriptHandler.post(() -> {
            String error = null;
            try {
                LogManager.getInstance().init(this);
                LogManager.setThreadSource(LogSource.SCRIPT);
                LogManager.setThreadTag(scriptName);
                PythonRunner.ensureInitialized(this);
                File pythonHome = new File(getFilesDir(), "usr");
                PythonRunner.runFileNative(
                        pythonHome.getAbsolutePath(),
                        new String[]{mScriptPath, mScriptId},
                        scriptCtx,
                        mIsDebug
                );
            } catch (Throwable t) {
                Log.e(TAG, "脚本执行异常 id=" + mScriptId, t);
                LogManager.getInstance().addCrash("Script", "Script crashed: " + t.getClass().getSimpleName(), stackTraceToString(t));
                LogManager.clearThreadSource();
                PythonRunner.stopNativeScript(mScriptId);
                error = t.getMessage() != null ? t.getMessage() : "Python exception";
            } finally {
                LogManager.clearThreadTag();
                LogManager.clearThreadSource();
                new Handler(mScriptThread.getLooper()).post(scriptCtx::cleanupZombies);
                notifyFinished(error);
                stopSelf();
                mScriptThread.quitSafely();
                mScriptRunning = false;

                if (mStopped) {
                    new Handler(Looper.getMainLooper()).postDelayed(() -> {
                        Log.i(TAG, "脚本已退出，清理独立进程");
                        android.os.Process.killProcess(android.os.Process.myPid());
                    }, 200);
                }
            }
        });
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
        if (mStopReceiver != null) {
            unregisterReceiver(mStopReceiver);
        }
        try {
            PythonRunner.cleanup();
        } catch (Exception e) {
            Log.e(TAG, "cleanup native failed", e);
        }
        if (!mStopped) {
            notifyFinished(null);
        }
        super.onDestroy();
    }

    // ── Internal ─────────────────────────────────────────────────────────────

    private boolean mFinishedNotified = false;

    private void notifyFinished(String error) {
        if (mFinishedNotified) return;
        mFinishedNotified = true;

        Intent intent = new Intent(PythonRunner.ACTION_SCRIPT_FINISHED);
        intent.setPackage(getPackageName());
        intent.putExtra(PythonRunner.EXTRA_SCRIPT_ID, mScriptId);
        if (error != null) {
            intent.putExtra(PythonRunner.EXTRA_ERROR, error);
        }
        sendBroadcast(intent);

        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            stopSelf();
            android.os.Process.killProcess(android.os.Process.myPid());
        }, 500);
    }

    private static String bundleToJson(Bundle bundle) {
        if (bundle == null) return "{}";
        try {
            org.json.JSONObject json = new org.json.JSONObject();
            for (String key : bundle.keySet()) {
                json.put(key, bundle.get(key));
            }
            return json.toString();
        } catch (Exception e) {
            return "{}";
        }
    }
}
