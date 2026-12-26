package com.wumin.python;

import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.ConcurrentHashMap;
import java.util.List;
import java.util.UUID;

import org.json.JSONArray;
import org.json.JSONObject;

import com.wumin.ai.api.AITaskPusher;
import com.wumin.core.ai.ChatEvent;
import com.wumin.core.AIAgentRuntime;
import com.wumin.core.AppConfig;
import com.wumin.core.PythonNavigation;
import com.wumin.core.script.ScriptInfo;
import com.wumin.core.ScriptRuntime;
import com.wumin.core.ServiceRegistry;
import com.wumin.logger.LogManager;
import com.wumin.logger.LogSource;
import com.wumin.plugin.sdk.IPluginCallback;
import com.wumin.plugin.sdk.IPluginHost;
import com.wumin.python.api.PythonExec;

import android.annotation.SuppressLint;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Build;
import android.os.Bundle;
import android.os.RemoteException;
import android.util.Log;
import androidx.lifecycle.LiveData;
import androidx.lifecycle.MutableLiveData;

public class ScriptManager implements ScriptRuntime, AIAgentRuntime, PythonExec {
    private static final String TAG = "ScriptManager";

    public static final String ACTION_STOP_SCRIPT = "com.wumin.STOP_SCRIPT";
    public static final String ACTION_SCRIPT_FINISHED = "com.wumin.SCRIPT_FINISHED";
    public static final String ACTION_AI_RESULT = "com.wumin.AI_RESULT";
    public static final String ACTION_AI_STATUS = "com.wumin.AI_STATUS";
    public static final String ACTION_AI_RUN_SCRIPT = "com.wumin.AI_RUN_SCRIPT";
    public static final String ACTION_AI_CHUNK = "com.wumin.AI_CHUNK";
    public static final String ACTION_AI_EXTRA = "com.wumin.AI_EXTRA";

    public static final String EXTRA_SCRIPT_ID = "script_id";
    public static final String EXTRA_ERROR = "error";
    public static final String EXTRA_TASK_ID = "task_id";
    public static final String EXTRA_RESULT = "result";
    public static final String EXTRA_TOOLS_USED = "tools_used";
    public static final String EXTRA_STATUS = "status";

    private static final boolean ENABLE_LEGACY_VSCODE_BROADCAST = false;

    private static volatile ScriptManager sInstance;

    public static ScriptManager getInstance() {
        if (sInstance == null) {
            synchronized (ScriptManager.class) {
                if (sInstance == null) sInstance = new ScriptManager();
            }
        }
        return sInstance;
    }

    private ScriptManager() {}

    private final ConcurrentHashMap<String, ScriptInfo> mScripts = new ConcurrentHashMap<>();
    private final MutableLiveData<List<ScriptInfo>> mScriptListLive =
            new MutableLiveData<>(Collections.emptyList());
    private final MutableLiveData<ChatEvent> mChatEventLive = new MutableLiveData<>();

    private Context mAppContext;
    private boolean mInitialized = false;
    private volatile String mAIAgentScriptId = null;

    // ── Initialization ───────────────────────────────────────────────────────

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    public void init(Context context) {
        if (mInitialized) return;
        mInitialized = true;
        mAppContext = context.getApplicationContext();

        registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                String id = intent.getStringExtra(EXTRA_SCRIPT_ID);
                String error = intent.getStringExtra(EXTRA_ERROR);
                if (id != null) onScriptFinished(id, error);
            }
        }, ACTION_SCRIPT_FINISHED);

        registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                String taskId = intent.getStringExtra(EXTRA_TASK_ID);
                String result = intent.getStringExtra(EXTRA_RESULT);
                String toolsUsed = intent.getStringExtra(EXTRA_TOOLS_USED);
                if (taskId != null && result != null)
                    mChatEventLive.setValue(ChatEvent.result(taskId, result, toolsUsed));
            }
        }, ACTION_AI_RESULT);

        registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                String taskId = intent.getStringExtra(EXTRA_TASK_ID);
                String status = intent.getStringExtra(EXTRA_STATUS);
                String extra = intent.getStringExtra("extra");
                if (taskId != null && status != null)
                    mChatEventLive.setValue(ChatEvent.status(taskId, status, extra));
            }
        }, ACTION_AI_STATUS);

        registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                String filePath = intent.getStringExtra("file_path");
                Log.e("registerReceiver", filePath);
                if (filePath != null)
                    mChatEventLive.setValue(ChatEvent.runScript(filePath));
            }
        }, ACTION_AI_RUN_SCRIPT);

        registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String taskId = intent.getStringExtra("task_id");
                String chunk = intent.getStringExtra("chunk");
                if (taskId != null && chunk != null) {
                    mChatEventLive.setValue(ChatEvent.chunk(taskId, chunk));
                }
            }
        }, ACTION_AI_CHUNK);

        registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String taskId = intent.getStringExtra("task_id");
                String extraType = intent.getStringExtra("extra_type");
                String text = intent.getStringExtra("text");
                String extra = intent.getStringExtra("extra");

                if (taskId == null || extraType == null) return;

                switch (extraType) {
                    case "image":
                        mChatEventLive.setValue(ChatEvent.image(taskId, text, extra));
                        break;
                    case "code":
                        mChatEventLive.setValue(ChatEvent.code(taskId, text, extra));
                        break;
                    case "error":
                        mChatEventLive.setValue(ChatEvent.error(taskId, text, extra));
                        break;
                    case "tool_confirm":
                        mChatEventLive.setValue(ChatEvent.toolConfirm(taskId, text, extra));
                        break;
                    case "tool_history":
                        mChatEventLive.setValue(ChatEvent.toolHistory(taskId, extra));
                        break;
                    default:
                        Log.w(TAG, "未知扩展事件类型: " + extraType);
                }
            }
        }, ACTION_AI_EXTRA);

        // ── Plan 审批接收器 ──────────────────────────────────
        registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String taskId = intent.getStringExtra("task_id");
                String planType = intent.getStringExtra("plan_type");
                String text = intent.getStringExtra("text");
                String extra = intent.getStringExtra("extra");

                if (taskId == null || planType == null) return;

                switch (planType) {
                    case "plan_approval":
                        mChatEventLive.setValue(ChatEvent.plan(taskId, text, extra));
                        break;
                    case "plan_status":
                        mChatEventLive.setValue(ChatEvent.status(taskId, text));
                        break;
                    default:
                        Log.w(TAG, "未知 Plan 事件类型: " + planType);
                }
            }
        }, "com.wumin.AI_PLAN");

        // ── Todo 更新接收器 ──────────────────────────────────
        registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String taskId = intent.getStringExtra("task_id");
                String text = intent.getStringExtra("text");
                String extra = intent.getStringExtra("extra");
                if (taskId != null && text != null) {
                    mChatEventLive.setValue(ChatEvent.todo(taskId, text, extra));
                }
            }
        }, "com.wumin.AI_TODO");

        // ── Choice 选择接收器 ────────────────────────────────
        registerReceiver(new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String taskId = intent.getStringExtra("task_id");
                String text = intent.getStringExtra("text");
                String extra = intent.getStringExtra("extra");
                if (taskId != null && text != null) {
                    mChatEventLive.setValue(ChatEvent.choice(taskId, text, extra));
                }
            }
        }, "com.wumin.AI_CHOICE");

        // VS Code script execution receiver
        BroadcastReceiver vsCodeReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                String scriptName = intent.getStringExtra("script_name");
                boolean isDebug = intent.getBooleanExtra("is_debug", false);
                if (scriptName != null) {
                    String fullPath = new java.io.File(AppConfig.ensureScriptDir(), scriptName).getAbsolutePath();
                    for (ScriptInfo info : mScripts.values()) {
                        if (info.filePath.equals(fullPath) && info.state == ScriptInfo.State.RUNNING) {
                            Log.i(TAG, "发现旧脚本正在运行，先停止它...");
                            stopScript(info.id);
                        }
                    }
                    Log.i(TAG, "收到 VSCode 运行指令, 准备执行: " + fullPath);
                    PythonNavigation nav = ServiceRegistry.INSTANCE.get(PythonNavigation.class);
                    runScript(nav, fullPath, isDebug);
                }
            }
        };

        if (ENABLE_LEGACY_VSCODE_BROADCAST) {
            IntentFilter vsCodeFilter = new IntentFilter("com.wumin.action.RUN_SCRIPT");
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                mAppContext.registerReceiver(vsCodeReceiver, vsCodeFilter, Context.RECEIVER_EXPORTED);
            } else {
                mAppContext.registerReceiver(vsCodeReceiver, vsCodeFilter);
            }
        } else {
            Log.i(TAG, "Legacy VSCode broadcast runner disabled");
        }

        PythonNavigation pythonNavigation = ServiceRegistry.INSTANCE.get(PythonNavigation.class);
        pythonNavigation.registerFinishedReceiver(context);
        Log.i(TAG, "ScriptManager 初始化完成");
    }

    // ── Script execution ─────────────────────────────────────────────────────

    @Override
    public void hintUiWarmup(android.content.Context context) {
        com.wumin.python.runtime.PythonRuntimeManager.getInstance().hintUiWarmup(context);
    }

    @Override
    public String runScript(String filePath, boolean isDebug) {
        return runScript(filePath, isDebug, PythonExec.TYPE_USER);
    }

    @Override
    public String runScript(String filePath, boolean isDebug, String taskType) {
        PythonNavigation nav = ServiceRegistry.INSTANCE.get(PythonNavigation.class);
        return runScript(nav, filePath, isDebug, taskType);
    }

    public String runScript(PythonNavigation nav, String filePath, boolean isDebug) {
        return runScript(nav, filePath, isDebug, PythonExec.TYPE_USER);
    }

    public String runScript(PythonNavigation nav, String filePath, boolean isDebug, String taskType) {
        ensureInit();
        final String type = taskType != null ? taskType : PythonExec.TYPE_USER;
        boolean isUI = filePath.endsWith(".ui.py");
        // UI 脚本不进进程池，不存在「池满被拒」，沿用旧行为：先停上一个 UI 脚本再开。
        // 非 UI 脚本反过来：先把新任务交给运行时，被受理后才停同路径的旧任务。
        // 旧写法先 stopConflictingScripts 再提交，池满被拒时会把正在跑的任务一起停掉。
        if (isUI) stopConflictingScripts(filePath, true);
        List<String> conflicts = isUI ? null : conflictingScriptIds(filePath);
        String id = UUID.randomUUID().toString();
        ScriptInfo info = new ScriptInfo(id, filePath, isUI);
        mScripts.put(id, info);
        LogManager.getInstance().addLog(
                "▶ 开始运行: " + info.displayName + " (" + info.filePath + ") [" + type + "]",
                false,
                LogSource.SCRIPT
        );
        notifyListChanged();

        if (isUI) {
            nav.startPythonUIActivity(mAppContext, filePath, id, isDebug);
            return id;
        }

        String reject = null;
        if (nav instanceof PythonNavigationImpl) {
            reject = ((PythonNavigationImpl) nav).startPythonScriptServiceTyped(
                    mAppContext, filePath, id, isDebug, createScriptCallback(id), type);
        } else {
            nav.startPythonScriptService(mAppContext, filePath, id, isDebug);
        }
        if (reject != null) {
            // 任务被调度器拒绝：回滚账目并通知 UI，不留半截任务。
            mScripts.remove(id);
            Log.w(TAG, "脚本任务被拒绝 id=" + id + " type=" + type + " reason=" + reject);
            LogManager.getInstance().addLog(
                    "✕ 无法运行: " + info.displayName + "（" + reject + "）",
                    true,
                    LogSource.SCRIPT
            );
            notifyListChanged();
            return null;
        }
        // 新任务已被受理，才停同路径的旧任务（被拒时旧任务保持运行）。
        for (String oldId : conflicts) {
            ScriptInfo old = mScripts.get(oldId);
            if (old != null && old.state == ScriptInfo.State.RUNNING) {
                Log.i(TAG, "Stop existing script before rerun: " + old.displayName);
                stopScript(oldId);
            }
        }
        return id;
    }

    /** 收集会被本次提交顶掉的旧任务 id（只收集，不停止）。停不停要等新任务被受理之后。 */
    private List<String> conflictingScriptIds(String filePath) {
        List<String> ids = new ArrayList<>();
        for (ScriptInfo info : new ArrayList<>(mScripts.values())) {
            if (info.state != ScriptInfo.State.RUNNING) continue;
            if (info.filePath.equals(filePath)) ids.add(info.id);
        }
        return ids;
    }

    private void stopConflictingScripts(String filePath, boolean isUI) {
        List<ScriptInfo> snapshot = new ArrayList<>(mScripts.values());
        for (ScriptInfo info : snapshot) {
            if (info.state != ScriptInfo.State.RUNNING) {
                continue;
            }
            if (isUI && info.isUI) {
                Log.i(TAG, "Stop previous UI script before launching another: " + info.displayName);
                stopScript(info.id);
                continue;
            }
            if (info.filePath.equals(filePath)) {
                Log.i(TAG, "Stop existing script before rerun: " + info.displayName);
                stopScript(info.id);
            }
        }
    }

    /** Create an IPluginCallback for a script. */
    private IPluginCallback createScriptCallback(String scriptId) {
        return new IPluginCallback.Stub() {
            @Override
            public void sendEvent(String eventType, Bundle data) throws RemoteException {
                // Forward script events to PluginManager for broadcast to APK plugins
                data.putString("_scriptId", scriptId);
                com.wumin.core.plugin.IPluginManager pm =
                        ServiceRegistry.INSTANCE.get(com.wumin.core.plugin.IPluginManager.class);
                if (pm != null) {
                    pm.broadcastEvent(eventType, data);
                }
            }

            @Override
            public Bundle requestHostService(String serviceName, Bundle params) throws RemoteException {
                com.wumin.core.plugin.IPluginManager pm =
                        ServiceRegistry.INSTANCE.get(com.wumin.core.plugin.IPluginManager.class);
                if (pm == null) return new Bundle();

                // Cross-process proxy: Python script calls call_plugin() for an APK plugin.
                // Since script runs in a separate process, PluginManager is unreachable directly.
                // We proxy through this AIDL callback: _cross_call → PluginManager.callPlugin()
                if ("_cross_call".equals(serviceName)) {
                    String target = params.getString("target");
                    String method = params.getString("method");
                    Bundle callParams = params.getBundle("params");
                    if (callParams == null) callParams = new Bundle();
                    long timeoutMs = params.getLong("timeoutMs", 0);
                    return pm.callPlugin(target, method, callParams, timeoutMs);
                }

                return pm.requestHostService(serviceName, params);
            }

            @Override
            public void log(String tag, String message, boolean isError) throws RemoteException {
                com.wumin.logger.LogManager.getInstance()
                        .addLog("[" + tag + "] " + message, isError,
                                com.wumin.logger.LogSource.PLUGIN);
            }

            @Override
            public void onStatusChanged(int statusCode, String message) throws RemoteException {
                ScriptInfo info = mScripts.get(scriptId);
                if (info != null) {
                    Log.i(TAG, "Script status: " + scriptId + " code=" + statusCode + " msg=" + message);
                }
            }
        };
    }

    // ── RPC / Events for scripts ─────────────────────────────────────────────

    /** Call an RPC method on a running script. */
    public Bundle callScript(String scriptId, String method, Bundle params) {
        return ScriptProcessPool.callScript(scriptId, method, params);
    }

    /** Send an event to a running script. */
    public void sendEventToScript(String scriptId, String eventType, Bundle data) {
        ScriptProcessPool.sendEventToScript(scriptId, eventType, data);
    }

    // ── Lifecycle ────────────────────────────────────────────────────────────

    @Override
    public void stopScript(String id) {
        ScriptInfo info = mScripts.get(id);
        if (info == null) return;
        if (info.state == ScriptInfo.State.STOPPING ||
                info.state == ScriptInfo.State.FINISHED) return;
        info.state = ScriptInfo.State.STOPPING;
        notifyListChanged();

        // 运行时统一处理脚本池和专用进程。
        if (com.wumin.python.runtime.PythonRuntimeManager.getInstance().requestStop(id)) {
            return;
        }

        // 兼容未接入运行时的旧启动入口。
        IPluginHost host = ScriptProcessPool.getHost(id);
        if (host != null) {
            try {
                host.onDeactivate();
            } catch (RemoteException ignored) {}
        }

        Intent intent = new Intent(ACTION_STOP_SCRIPT);
        intent.putExtra(EXTRA_SCRIPT_ID, id);
        intent.setPackage(mAppContext.getPackageName());
        mAppContext.sendBroadcast(intent);
    }

    public void stopAll() {
        for (String id : mScripts.keySet()) stopScript(id);
    }

    @Override
    public boolean isRunning(String id) {
        ScriptInfo info = mScripts.get(id);
        return info != null && info.state == ScriptInfo.State.RUNNING;
    }

    @Override
    public LiveData<List<ScriptInfo>> getScriptListLive() {
        return mScriptListLive;
    }

    @Override
    public int getRunningScriptCount() {
        int n = 0;
        for (ScriptInfo i : mScripts.values())
            if (i.state == ScriptInfo.State.RUNNING) n++;
        return n;
    }

    @Override
    public void refreshScriptList() {
        notifyListChanged();
    }

    // ── Test helpers ─────────────────────────────────────────────────────────

    /**
     * Run the built-in plugin integration test script.
     * The test script must exist in the configured script directory.
     * Copy it from the app assets on first run, or push it via adb:
     * <pre>adb push test_plugin_host.py /sdcard/pyscripts/</pre>
     */
    public String runTestScript() {
        // Ensure the test directory exists and copy script if needed
        java.io.File testDir = AppConfig.ensureScriptDir();

        java.io.File testScript = new java.io.File(testDir, "test_plugin_host.py");
        if (!testScript.exists()) {
            // Copy from assets/wumin/plugin/test_plugin_host.py
            try {
                String assetPath = "example/test_plugin_host.py";
                java.io.InputStream in = mAppContext.getAssets().open(assetPath);
                java.io.FileOutputStream out = new java.io.FileOutputStream(testScript);
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                in.close();
                out.close();
                Log.i(TAG, "Copied test script to " + testScript.getAbsolutePath());
            } catch (Exception e) {
                Log.e(TAG, "Failed to copy test script", e);
            }
        }

        return runScript(testScript.getAbsolutePath(), false);
    }

    /** Run the integrated test suite with PluginTester. */
    public void runPluginTests(PluginTester.Callback<PluginTester.TestSuite> callback) {
        PluginTester tester = new PluginTester(mAppContext);
        tester.runAllTests(callback);
    }

    // ── AI Agent ─────────────────────────────────────────────────────────────

    @Override
    public synchronized String ensureAIAgent(PythonNavigation nav, String agentScriptPath) {
        ensureInit();
        if (mAIAgentScriptId != null) {
            ScriptInfo current = mScripts.get(mAIAgentScriptId);
            if (current != null && current.state == ScriptInfo.State.RUNNING) {
                return mAIAgentScriptId;
            }
            if (current != null) {
                current.state = ScriptInfo.State.FINISHED;
                mScripts.remove(mAIAgentScriptId);
            }
            mAIAgentScriptId = null;
            notifyListChanged();
        }
        String id = UUID.randomUUID().toString();
        mAIAgentScriptId = id;
        mScripts.put(id, new ScriptInfo(id, agentScriptPath, false));
        notifyListChanged();
        nav.startAIAgent(mAppContext, agentScriptPath, id);
        Log.i(TAG, "AI Agent 已启动 id=" + id);
        return id;
    }

    @Override
    public boolean isAIAgentRunning() {
        return mAIAgentScriptId != null && isRunning(mAIAgentScriptId);
    }

    @Override
    public String getAIAgentScriptId() {
        return mAIAgentScriptId;
    }

    @Override
    public void sendTaskToAI(String taskId, String userText, String historyJson) {
        ensureInit();
        try {
            JSONObject task = new JSONObject();
            task.put("id", taskId);
            task.put("task", userText);
            task.put("history", historyJson != null
                    ? new JSONArray(historyJson) : new JSONArray());
            task.put("timestamp", System.currentTimeMillis());
            AITaskPusher taskPusher = ServiceRegistry.INSTANCE.get(AITaskPusher.class);
            taskPusher.pushTask(task.toString());
            Log.i(TAG, "任务已入队 taskId=" + taskId);
        } catch (Exception e) {
            Log.e(TAG, "sendTaskToAI error", e);
        }
    }

    @Override
    public LiveData<ChatEvent> getChatEventLive() {
        return mChatEventLive;
    }

    public void registerAIResultListener(BroadcastReceiver receiver) {
        registerReceiver(receiver, ACTION_AI_RESULT);
    }

    // ── Internal ─────────────────────────────────────────────────────────────

    private synchronized void onScriptFinished(String id, String error) {
        ScriptInfo info = mScripts.remove(id);
        if (info != null) {
            info.state = ScriptInfo.State.FINISHED;
            LogManager.getInstance().addLog(
                    "■ 运行结束: " + info.displayName + "，用时 " + info.elapsedSeconds() + " 秒"
                            + (error != null ? "，错误: " + error : ""),
                    error != null,
                    LogSource.SCRIPT
            );
            Log.i(TAG, "脚本结束 id=" + id + " " + info.elapsedSeconds() + "s"
                    + (error != null ? " err=" + error : ""));
        }
        if (id.equals(mAIAgentScriptId)) {
            mAIAgentScriptId = null;
            Log.w(TAG, "AI Agent 已退出");
        }
        notifyListChanged();
    }

    private void notifyListChanged() {
        cleanupStaleScripts();
        List<ScriptInfo> s = new ArrayList<>();
        for (ScriptInfo i : mScripts.values())
            if (i.state != ScriptInfo.State.FINISHED) s.add(i);
        mScriptListLive.postValue(Collections.unmodifiableList(s));
    }

    private synchronized void cleanupStaleScripts() {
        long now = System.currentTimeMillis();
        for (ScriptInfo info : new ArrayList<>(mScripts.values())) {
            if (info.state == ScriptInfo.State.FINISHED) continue;

            long ageMs = now - info.startTimeMs;
            if (ageMs < 5000) continue;

            // 排队中 / 启动中 / 停止中的任务由 PythonRuntimeManager 管理，不能被这里误杀。
            if (com.wumin.python.runtime.PythonRuntimeManager.getInstance().isTrackedActive(info.id)) {
                continue;
            }
            boolean stillBound = ScriptProcessPool.getHost(info.id) != null;
            if (stillBound) continue;

            info.state = ScriptInfo.State.FINISHED;
            mScripts.remove(info.id, info);
            if (info.id.equals(mAIAgentScriptId)) {
                mAIAgentScriptId = null;
            }
            Log.w(TAG, "清理未收到结束广播的残留脚本: " + info.displayName);
        }
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag")
    private void registerReceiver(BroadcastReceiver r, String action) {
        IntentFilter f = new IntentFilter(action);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            mAppContext.registerReceiver(r, f, Context.RECEIVER_NOT_EXPORTED);
        else
            mAppContext.registerReceiver(r, f);
    }

    private void ensureInit() {
        if (!mInitialized || mAppContext == null)
            throw new IllegalStateException("ScriptManager.getInstance().init(context) 未调用");
    }
}
