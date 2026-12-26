package com.wumin.python;

import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.UUID;

import com.wumin.logger.LogManager;
import com.wumin.logger.LogSource;
import com.wumin.plugin.sdk.IPluginCallback;
import com.wumin.plugin.sdk.IPluginHost;
import com.wumin.plugin.sdk.PluginConstants;
import com.wumin.plugin.sdk.PluginInfo;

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
import android.os.Message;
import android.os.Messenger;
import android.util.Log;
import androidx.core.content.ContextCompat;

/**
 * Background script service running in an independent process (:script_1 .. :script_6).
 *
 * Communication:
 *   - startService → prepare script path/id/generation
 *   - bindService   → returns IPluginHost.Stub
 *   - Host calls onActivate(config) → launches Python script
 *   - Host calls call(method, params) → enqueues RPC event → waits for result
 *   - Host calls onEvent(type, data)  → enqueues to PythonBridge event queue
 *   - Script sends events/status via PythonPluginBridge → IPluginCallback (AIDL)
 *
 * 停止协议（三级）：
 *   L0 宿主 onDeactivate / 停止广播 → requestStop()：通知 Python 清理 + 原生中断（KeyboardInterrupt）
 *   L1 子进程协作窗口 3 秒：脚本正常收尾（写文件、释放对象）后自然退出
 *   L2 宿主看门狗（8s）与子进程兜底（3s）都超时 → 强杀进程并归还槽位
 */
public class PythonScriptService extends Service {
    private static final String TAG = "PythonScriptService";
    /** 协作停止窗口：给脚本 3 秒正常收尾，超时才强杀进程。 */
    private static final long STOP_COOPERATIVE_WINDOW_MS = 3000L;
    public static final String EXTRA_STARTED = "com.wumin.python.SCRIPT_STARTED_RECEIVER";
    private Messenger mStartedReceiver;

    private String mScriptId;
    private String mScriptPath;
    private boolean mIsDebug;
    private long mRunGeneration = -1L;
    /** onActivate 的 config 里带的 generation（可能早于 onStartCommand 到达）。 */
    private long mPendingConfigGeneration = -1L;
    private IPluginCallback mHostCallback;
    private volatile boolean mScriptRunning;
    // 进程池是先 startService 再 onActivate 的：onActivate 偶尔比
    // onStartCommand 早 1ms 到达。那时 mScriptPath 还是 null，launchScript()
    // 会直接 return 且再也不会被调用 —— 脚本从此不执行（run_id 有值、
    // 池里 busy 一直挂着），这就是「脚本卡住」的真身。用这个标记接住。
    private boolean mPendingLaunch;
    private volatile boolean mStopped;
    private volatile boolean mStopRequested;
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private Runnable mPendingKill;

    private BroadcastReceiver mStopReceiver;
    private HandlerThread mScriptThread;
    private Handler mScriptHandler;

    // ── IPluginHost.Stub ─────────────────────────────────────────────────────

    private final IPluginHost.Stub mBinder = new IPluginHost.Stub() {

        @Override
        public void onActivate(Bundle config) throws RemoteException {
            mMainHandler.post(() -> activateOnMain(config));
        }

        private void activateOnMain(Bundle config) {
            if (mStopped || mFinishedNotified || mScriptRunning || mPendingLaunch) return;
            IBinder started = config.getBinder(EXTRA_STARTED);
            if (started != null) mStartedReceiver = new Messenger(started);
            Log.i(TAG, "onActivate scriptId=" + mScriptId + " gen=" + mRunGeneration);

            // Extract host callback
            IBinder cbBinder = config.getBinder(PluginConstants.KEY_HOST_CALLBACK);
            if (cbBinder != null) {
                mHostCallback = IPluginCallback.Stub.asInterface(cbBinder);
                PythonPluginBridge.setHostCallback(mHostCallback);
            }
            if (config != null && config.containsKey(PythonRunner.EXTRA_RUN_GENERATION)) {
                mPendingConfigGeneration = config.getLong(PythonRunner.EXTRA_RUN_GENERATION, -1L);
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
            Log.i(TAG, "onDeactivate scriptId=" + mScriptId + " gen=" + mRunGeneration);
            mMainHandler.post(() -> requestStop("onDeactivate"));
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
                long targetGen = intent.getLongExtra(PythonRunner.EXTRA_RUN_GENERATION, -1L);
                if (mScriptId == null || !mScriptId.equals(targetId)) return;
                if (targetGen >= 0 && mRunGeneration >= 0 && targetGen != mRunGeneration) {
                    Log.w(TAG, "忽略陈旧停止广播 id=" + targetId + " gen=" + targetGen
                            + " current=" + mRunGeneration);
                    return;
                }
                if (mFinishedNotified) return;
                Log.i(TAG, "收到停止广播 id=" + targetId + " gen=" + targetGen);
                requestStop("stopBroadcast");
            }
        };
        IntentFilter filter = new IntentFilter(PythonRunner.ACTION_STOP_SCRIPT);
        ContextCompat.registerReceiver(this, mStopReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null) {
            String path = intent.getStringExtra("script_path");
            String id = intent.getStringExtra(PythonRunner.EXTRA_SCRIPT_ID);
            long gen = intent.getLongExtra(PythonRunner.EXTRA_RUN_GENERATION, -1L);
            if (mScriptRunning && !mFinishedNotified) {
                Log.w(TAG, "onStartCommand 到达时本进程已有脚本在跑，忽略新任务 id=" + id);
                return START_NOT_STICKY;
            }
            mScriptPath = path;
            mScriptId = id;
            mIsDebug = intent.getBooleanExtra("is_debug", false);
            mRunGeneration = gen;
            if (mStopped) {
                notifyFinished("启动前已取消");
                return START_NOT_STICKY;
            }
            Log.i(TAG, "onStartCommand id=" + mScriptId + " path=" + mScriptPath + " gen=" + gen);
            if (mPendingLaunch && !mScriptRunning) {
                mPendingLaunch = false;
                launchScript();
            }
        }
        return START_NOT_STICKY;
    }

    /** 三级停止的 L0/L1 发起端：先协作（onDeactivate + 原生中断），3 秒后才强杀。 */
    private void requestStop(String source) {
        if (mFinishedNotified) return;
        if (mStopRequested) return;
        mStopRequested = true;
        mStopped = true;
        mPendingLaunch = false;
        PythonPluginBridge.setHostCallback(null);
        mHostCallback = null;

        if (!mScriptRunning) {
            if (mScriptId != null) notifyFinished("启动前已取消");
            return;
        }

        // Signal Python to clean up
        PythonPluginBridge.queueIncomingEvent("__deactivate__", "{}");
        if (mScriptRunning) {
            final String id = mScriptId;
            new Thread(() -> PythonRunner.stopNativeScript(id), "ScriptInterrupt").start();
        }

        // 协作窗口：3 秒内自然退出就由 finally → notifyFinished 收尾
        final long gen = mRunGeneration;
        mPendingKill = () -> {
            if (mRunGeneration != gen) return;
            if (mScriptRunning && !mFinishedNotified) {
                Log.e(TAG, "协作停止超时，强制结束脚本进程 id=" + mScriptId + " gen=" + gen);
                notifyFinished("强制停止 (超时)");
                android.os.Process.killProcess(android.os.Process.myPid());
            }
        };
        mMainHandler.postDelayed(mPendingKill, STOP_COOPERATIVE_WINDOW_MS);
        Log.i(TAG, "已请求停止 id=" + mScriptId + " source=" + source
                + " 协作窗口=" + STOP_COOPERATIVE_WINDOW_MS + "ms");
    }

    private void cancelPendingKill() {
        if (mPendingKill != null) {
            mMainHandler.removeCallbacks(mPendingKill);
            mPendingKill = null;
        }
    }

    // ── Script execution ─────────────────────────────────────────────────────

    private void launchScript() {
        if (mStopped || mFinishedNotified || mScriptRunning || mScriptPath == null) return;
        if (mPendingConfigGeneration >= 0 && mRunGeneration >= 0
                && mPendingConfigGeneration != mRunGeneration) {
            Log.w(TAG, "generation 不一致（config=" + mPendingConfigGeneration
                    + " intent=" + mRunGeneration + "），放弃启动脚本 " + mScriptId);
            mStopped = true;
            notifyFinished("generation mismatch");
            return;
        }
        mScriptRunning = true;
        final String scriptName = mScriptPath.substring(mScriptPath.lastIndexOf('/') + 1);

        PythonPluginBridge.setPluginId(mScriptId);

        mScriptThread = new HandlerThread("PyScript-" + mScriptId);
        mScriptThread.start();
        mScriptHandler = new Handler(mScriptThread.getLooper());

        ScriptContextWrapper scriptCtx = new ScriptContextWrapper(this, mScriptId);

        mScriptHandler.post(() -> {
            String error = null;
            try {
                LogManager.getInstance().init(this);
                LogManager.setThreadSource(LogSource.SCRIPT);
                LogManager.setThreadTag(scriptName);
                PythonRunner.ensureInitialized(this);
                if (mStopped) return;
                if (mStartedReceiver != null) {
                    Message ready = Message.obtain(null, 1);
                    ready.replyTo = new Messenger(new Handler(Looper.getMainLooper(), msg -> {
                        if (msg.what != TaskResources.REQUEST) return false;
                        TaskResources.sample(mScriptId, msg);
                        return true;
                    }));
                    mStartedReceiver.send(ready);
                }
                PythonRunner.Result result = PythonRunner.execute(scriptCtx,
                        PythonRunner.Request.file(mScriptPath, mScriptId, mIsDebug));
                if (!mStopped) error = result.error();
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
                notifyFinished(error, TaskResources.finished(mScriptId));
                stopSelf();
                mScriptThread.quitSafely();
                mScriptRunning = false;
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
        cancelPendingKill();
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

    private volatile boolean mFinishedNotified = false;

    private void notifyFinished(String error) {
        notifyFinished(error, null);
    }

    private synchronized void notifyFinished(String error, int[] counts) {
        if (mFinishedNotified) return;
        mFinishedNotified = true;
        cancelPendingKill();

        Intent intent = new Intent(PythonRunner.ACTION_SCRIPT_FINISHED);
        intent.setPackage(getPackageName());
        intent.putExtra(PythonRunner.EXTRA_SCRIPT_ID, mScriptId);
        intent.putExtra(PythonRunner.EXTRA_RUN_GENERATION, mRunGeneration);
        if (counts != null) intent.putExtra(TaskResources.COUNTS, counts);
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
