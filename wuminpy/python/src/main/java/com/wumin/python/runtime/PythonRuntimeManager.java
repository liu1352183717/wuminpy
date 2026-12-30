package com.wumin.python.runtime;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

import org.json.JSONArray;
import org.json.JSONObject;

import com.wumin.plugin.sdk.IPluginCallback;
import com.wumin.plugin.sdk.IPluginHost;
import com.wumin.plugin.sdk.PluginConstants;
import com.wumin.python.api.PythonExec;
import com.wumin.python.pool.ScriptService1;
import com.wumin.python.pool.ScriptService2;
import com.wumin.python.pool.ScriptService3;
import com.wumin.python.pool.ScriptService4;
import com.wumin.python.pool.ScriptService5;
import com.wumin.python.pool.ScriptService6;
import com.wumin.python.PythonRunner;
import com.wumin.python.TaskResources;
import com.wumin.python.DedicatedScript;
import com.wumin.python.UiWarmupService;
import com.wumin.python.PythonScriptService;

import android.app.ActivityManager;
import android.content.BroadcastReceiver;
import com.wumin.core.DebugEndpoint;
import com.wumin.core.debug.DebugSessionManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Handler;
import android.os.Looper;
import android.os.Messenger;
import android.os.RemoteException;
import android.util.Log;
import androidx.core.content.ContextCompat;

/**
 * Python 脚本多进程运行时管理器。
 *
 * <p>职责：</p>
 * <ul>
 *   <li>进程池槽位（:script_1 .. :script_5 通用 + :script_6 保留给常驻会话）；</li>
 *   <li>任务生命周期（排队/启动/运行/停止/结束/崩溃）与 generation 归属令牌；</li>
 *   <li>三级停止：L0 onDeactivate + broadcast → L1 协作中断（3s）→ L2 宿主强制 kill；</li>
 *   <li>排队策略：USER/BATCH 排队（满 32 个淘汰低优先级/拒绝），MCP/AI/TRIGGER 不排队，
 *       池满立即 BUSY；SESSION 走保留槽；</li>
 *   <li>诊断快照（slots_detail / tasks / queued）。</li>
 * </ul>
 */
public final class PythonRuntimeManager {
    private static final String TAG = "PythonRuntimeManager";

    public static final int GENERAL_SLOTS = 5;
    private static final Class<?>[] SERVICE_CLASSES = {
            ScriptService1.class, ScriptService2.class, ScriptService3.class,
            ScriptService4.class, ScriptService5.class, ScriptService6.class
    };
    private static final String[] SLOT_NAMES = {
            ":script_1", ":script_2", ":script_3", ":script_4", ":script_5", ":script_6"
    };

    // 注意：INSTANCE 必须声明在 SERVICE_CLASSES / SLOT_NAMES 之后，
    // 否则静态初始化先跑构造函数，数组还是 null（NPE）。
    private static final PythonRuntimeManager INSTANCE = new PythonRuntimeManager();

    public static PythonRuntimeManager getInstance() {
        return INSTANCE;
    }

    public static final long START_TIMEOUT_MS = 10_000L;
    public static final long FINISH_DEATH_WAIT_MS = 5_000L;
    private static final long RETIRE_POLL_MS = 250L;
    public static final long STOP_HOST_TIMEOUT_MS = 8_000L;

    public static final int MAX_QUEUE = 32;
    public static final long USER_QUEUE_TTL_MS = 120_000L;
    public static final long BATCH_QUEUE_TTL_MS = 60_000L;
    private static final int MAX_FINISHED_TASKS = 64;

    /** 绑定回调（与旧的 ScriptProcessPool.BindCallback 语义相同）。 */
    public interface BindCallback {
        void onBound(String scriptId, IPluginHost host);

        void onBindFailed(String scriptId, String error);
    }

    /** 任务终态事件：底层执行器主动上报，MCP 任务层事件驱动地同步状态。 */
    public interface TaskOutcomeListener {
        void onTaskOutcome(String scriptId, String state, String error, long finishedAtMs);
    }

    private final Object mLock = new Object();
    private final CopyOnWriteArrayList<TaskOutcomeListener> mOutcomeListeners =
            new CopyOnWriteArrayList<>();
    final ProcessSlot[] mSlots = new ProcessSlot[SERVICE_CLASSES.length];
    /** scriptId → 任务账目（保留最近结束的 N 个用于诊断）。 */
    private final Map<String, TaskRecord> mTasks = new LinkedHashMap<>();
    // 按结束顺序淘汰，长期运行的会话刚结束时也应保留完整的诊断窗口。
    private final ArrayDeque<TaskRecord> mFinished = new ArrayDeque<>();
    /** 排队队列（scriptId 列表，按入队顺序）。 */
    private final List<String> mQueue = new ArrayList<>();
    private final RuntimeWatchdog mWatchdog = new RuntimeWatchdog("PyRuntimeWatchdog");
    // IPluginHost 的生命周期方法是同步 Binder 调用。某个进程无响应时，
    // 主线程、看门狗和其他槽位仍须能推进状态。
    private final ThreadPoolExecutor mLifecycleCalls = new ThreadPoolExecutor(
            SERVICE_CLASSES.length, SERVICE_CLASSES.length, 30, TimeUnit.SECONDS,
            new LinkedBlockingQueue<>(), r -> new Thread(r, "PyLifecycleRpc"));

    private Context mAppContext;
    private volatile String runningSessionId;
    private boolean mInitialized;
    private BroadcastReceiver mFinishReceiver;

    private PythonRuntimeManager() {
        mLifecycleCalls.allowCoreThreadTimeOut(true);
        for (int i = 0; i < mSlots.length; i++) {
            mSlots[i] = new ProcessSlot(i, SLOT_NAMES[i], SERVICE_CLASSES[i], i >= GENERAL_SLOTS);
        }
    }

    // ── 初始化 ───────────────────────────────────────────────────────────────

    public void init(Context context) {
        if (context == null) return;
        synchronized (mLock) {
            if (mInitialized) return;
            mAppContext = context.getApplicationContext();
            DebugSessionManager.getInstance().bindRuntime(this::debugPortForTask);
            mInitialized = true;
        }
        mFinishReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context ctx, Intent intent) {
                if (intent != null && DebugEndpoint.ACTION.equals(intent.getAction())) {
                    String id = intent.getStringExtra(DebugEndpoint.TASK);
                    int port = intent.getIntExtra(DebugEndpoint.PORT, 0);
                    synchronized (mLock) {
                        TaskRecord task = mTasks.get(id);
                        if (task == null || !task.debug || !task.isActive() || port <= 0 || port > 65535) return;
                        task.debugPort = port;
                    }
                    DebugSessionManager.getInstance().endpointReady(id, port);
                    return;
                }
                if (intent == null || !PythonRunner.ACTION_SCRIPT_FINISHED.equals(intent.getAction())) {
                    return;
                }
                String id = intent.getStringExtra(PythonRunner.EXTRA_SCRIPT_ID);
                long gen = intent.getLongExtra(PythonRunner.EXTRA_RUN_GENERATION, -1L);
                String error = intent.getStringExtra(PythonRunner.EXTRA_ERROR);
                if (id != null) onScriptFinished(id, gen, error, intent.getIntArrayExtra(TaskResources.COUNTS));
            }
        };
        try {
            IntentFilter filter = new IntentFilter(PythonRunner.ACTION_SCRIPT_FINISHED);
            filter.addAction(DebugEndpoint.ACTION);
            ContextCompat.registerReceiver(mAppContext, mFinishReceiver, filter,
                    ContextCompat.RECEIVER_NOT_EXPORTED);
        } catch (Exception e) {
            Log.w(TAG, "register finish receiver failed", e);
        }
        Log.i(TAG, "PythonRuntimeManager 初始化完成 slots=" + mSlots.length);
    }

    private int debugPortForTask(String id) {
        synchronized (mLock) {
            TaskRecord task = mTasks.get(id);
            return task != null && task.debug && task.isActive() ? task.debugPort : -1;
        }
    }

    private void ensureInitLocked(Context context) {
        if (!mInitialized && context != null) init(context);
        if (mAppContext == null) {
            throw new IllegalStateException("PythonRuntimeManager 未初始化");
        }
    }

    // ── 对外执行入口 ─────────────────────────────────────────────────────────

    // Dedicated Android components keep their own processes, but share mTasks, mLock,
    // completion, cancellation, reset and the watchdog with ordinary script slots.
    private final Map<String, DedicatedRun> dedicated = new LinkedHashMap<>();
    private long dedicatedGeneration;
    private UiBinding uiBinding;
    private boolean uiHostVisible;
    private long warmRequest;
    // UI 预热统计（诊断用；全部在 mLock 内更新）
    private int uiWarmupRequests;
    private int uiWarmupHints;
    private int uiWarmupReady;
    private int uiWarmupHits;
    private int uiWarmupMisses;
    private long uiWarmupStartMs;
    private long uiWarmupLastWaitMs;
    private long uiWarmupWaitTotalMs;
    private int uiWarmupWaitCount;

    /** Called by the main process after environment synchronization. */
    public void setUiHostVisible(Context context, boolean visible) {
        synchronized (mLock) {
            ensureInitLocked(context);
            uiHostVisible = visible;
            if (visible) {
                requestWarmupLocked();
            } else {
                warmRequest++;
                if (!dedicated.containsKey("ui")) releaseWarmupLocked();
            }
        }
    }

    /** 打开 .ui.py 编辑器时提前预热（仍受前台可见 + 低内存保护约束）。 */
    public void hintUiWarmup(Context context) {
        synchronized (mLock) {
            ensureInitLocked(context);
            uiWarmupHints++;
            requestWarmupLocked(0);
        }
    }

    private JSONObject uiWarmupStatsLocked() {
        return RuntimeDiagnostics.uiWarmupStats(uiWarmupRequests, uiWarmupHints, uiWarmupReady,
                uiWarmupHits, uiWarmupMisses, uiWarmupLastWaitMs, uiWarmupWaitTotalMs,
                uiWarmupWaitCount);
    }

    public String uiWarmupState() {
        synchronized (mLock) {
            if (dedicated.containsKey("ui")) return "active";
            if (uiBinding == null) return "idle";
            return uiBinding.ready ? "ready" : "preparing";
        }
    }

    private void requestWarmupLocked() {
        requestWarmupLocked(650);
    }

    private void requestWarmupLocked(long delayMs) {
        if (!uiHostVisible || uiBinding != null || dedicated.containsKey("ui")) return;
        // 同一轮请求由最先到期的回调执行。后来的前台通知不能推迟编辑器的立即预热。
        long request = warmRequest;
        mWatchdog.postDelayed(() -> {
            synchronized (mLock) {
                if (request != warmRequest || !uiHostVisible || uiBinding != null
                        || dedicated.containsKey("ui")) return;
                warmRequest++;
                UiBinding binding = new UiBinding();
                try {
                    ActivityManager am = (ActivityManager) mAppContext.getSystemService(Context.ACTIVITY_SERVICE);
                    if (am == null || am.isLowRamDevice()) return;
                    ActivityManager.MemoryInfo memory = new ActivityManager.MemoryInfo();
                    am.getMemoryInfo(memory);
                    if (memory.lowMemory) return;
                    uiWarmupStartMs = android.os.SystemClock.uptimeMillis();
                    uiWarmupRequests++;
                } catch (RuntimeException unavailable) {
                    Log.w(TAG, "UI warmup unavailable", unavailable);
                    return;
                }
                if (!bindUiLocked(binding)) return;
                mWatchdog.postDelayed(() -> {
                    synchronized (mLock) {
                        if (uiBinding == binding && !binding.ready && !binding.claimed) releaseWarmupLocked();
                    }
                }, START_TIMEOUT_MS);
            }
        }, delayMs);
    }

    private boolean bindUiLocked(UiBinding binding) {
        uiBinding = binding;
        try {
            Intent intent = new Intent(mAppContext, UiWarmupService.class);
            if (mAppContext.bindService(intent, binding,
                    Context.BIND_AUTO_CREATE | Context.BIND_NOT_FOREGROUND)) return true;
        } catch (RuntimeException unavailable) {
            Log.w(TAG, "UI binding unavailable", unavailable);
        }
        releaseWarmupLocked();
        return false;
    }

    // Android may reclaim an empty process between Activity.onDestroy and
    // Python resource cleanup. Keep the binding until DONE, including cold starts.
    private void holdUiUntilDoneLocked() {
        if (uiBinding != null) {
            uiBinding.claimed = true;
        } else {
            UiBinding active = new UiBinding();
            active.claimed = true;
            bindUiLocked(active);
        }
    }

    private void releaseWarmupLocked() {
        UiBinding old = uiBinding;
        uiBinding = null;
        if (old != null) {
            try {
                mAppContext.unbindService(old);
            } catch (IllegalArgumentException ignored) {
                // Binding may already have failed.
            }
        }
    }

    private final class UiBinding implements ServiceConnection {
        boolean ready, claimed;

        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            synchronized (mLock) {
                if (uiBinding != this || claimed) return;
                android.os.Message prepare = android.os.Message.obtain(null, UiWarmupService.PREPARE);
                prepare.replyTo = new Messenger(new Handler(mWatchdog.looper(), msg -> {
                    synchronized (mLock) {
                        if (uiBinding == this && !claimed && msg.what == UiWarmupService.READY && !ready) {
                            uiWarmupReady++;
                            uiWarmupLastWaitMs = android.os.SystemClock.uptimeMillis() - uiWarmupStartMs;
                            uiWarmupWaitTotalMs += uiWarmupLastWaitMs;
                            uiWarmupWaitCount++;
                            ready = true;
                            mWatchdog.postDelayed(() -> {
                                synchronized (mLock) {
                                    if (uiBinding == this && !dedicated.containsKey("ui")) {
                                        releaseWarmupLocked();
                                    }
                                }
                            }, 60_000L);
                        }
                    }
                    return true;
                }));
                try {
                    new Messenger(binder).send(prepare);
                } catch (RemoteException dead) {
                    releaseWarmupLocked();
                }
            }
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            synchronized (mLock) {
                if (uiBinding == this) releaseWarmupLocked();
            }
        }

        @Override public void onBindingDied(ComponentName name) { onServiceDisconnected(name); }
        @Override public void onNullBinding(ComponentName name) { onServiceDisconnected(name); }
    }

    public void startDedicated(Context context, Intent intent, String role) {
        synchronized (mLock) {
            ensureInitLocked(context);
            String id = intent.getStringExtra(PythonRunner.EXTRA_SCRIPT_ID);
            if (id == null || mTasks.containsKey(id)) throw new IllegalArgumentException("Invalid task id");
            TaskRecord task = new TaskRecord(id, role, intent.getStringExtra("script_path"),
                    intent.getBooleanExtra("is_debug", false), QueuePolicy.PRIORITY_USER);
            task.slotName = ":" + role;
            task.generation = ++dedicatedGeneration;
            mTasks.put(id, task);
            DedicatedRun run = new DedicatedRun(task, intent);
            DedicatedRun old = dedicated.get(run.key);
            if (old == null) {
                run.launch();
            } else {
                // Only the most recent requested UI (or agent restart) should run.
                old.cancelNext();
                old.next = run;
                old.cancel();
            }
        }
    }

    private final class DedicatedRun {
        TaskRecord task;
        final Intent intent;
        final String key;
        DedicatedRun next;
        Messenger child;
        boolean done;
        String error;

        DedicatedRun(TaskRecord task, Intent intent) {
            this.task = task;
            this.intent = intent;
            key = dedicatedKey(task);
        }

        void launch() {
            dedicated.put(key, this);
            task.state = TaskRecord.State.STARTING;
            intent.putExtra(PythonRunner.EXTRA_RUN_GENERATION, task.generation);
            // A fresh Messenger per launch prevents late messages reaching a successor.
            intent.putExtra(DedicatedScript.HOST, new Messenger(new Handler(mWatchdog.looper(), msg -> {
                synchronized (mLock) {
                    // Android can restore the old Intent in a fresh process if
                    // Python exits before the first frame. That Activity has
                    // its own endpoint, but no task left to send it START.
                    if (msg.what == DedicatedScript.READY && msg.replyTo != null
                            && "ui".equals(key) && (dedicated.get(key) != this || child != null)) {
                        if (!msg.replyTo.equals(child) && msg.arg2 == 1
                                && dedicated.get(key) == null
                                && task.state == TaskRecord.State.CRASHED) {
                            // The UI process was reclaimed while its task stayed in
                            // recents. Android restored the Activity from its saved
                            // state and delivered READY through the old Messenger.
                            // Reuse that channel as a fresh attempt of the same task;
                            // the previous (crashed) record remains in mFinished.
                            TaskRecord restored = new TaskRecord(
                                    task.id, task.type, task.filePath, task.debug, task.priority);
                            restored.slotName = task.slotName;
                            restored.generation = ++dedicatedGeneration;
                            restored.state = TaskRecord.State.STARTING;
                            task = restored;
                            done = false;
                            error = null;
                            child = null;
                            next = null;
                            dedicated.put(key, this);
                            mTasks.put(restored.id, restored);
                        } else if (!msg.replyTo.equals(child)) {
                            try {
                                msg.replyTo.send(android.os.Message.obtain(null, DedicatedScript.REJECT));
                            } catch (RemoteException ignored) {
                                // The restored Activity has already gone away.
                            }
                            return true;
                        } else {
                            return true;
                        }
                    }
                    if (dedicated.get(key) != this) return true;
                    if (msg.what == DedicatedScript.READY && child == null && msg.replyTo != null) {
                        if ("ui".equals(key)) {
                            task.uiPrewarmed = msg.arg1 == 1;
                            if (msg.arg1 == 1) uiWarmupHits++; else uiWarmupMisses++;
                            holdUiUntilDoneLocked();
                        }
                        child = msg.replyTo;
                        task.resources.attach(child);
                        try {
                            child.getBinder().linkToDeath(() -> mWatchdog.post(this::died), 0);
                        } catch (RemoteException dead) {
                            died();
                            return true;
                        }
                        if (task.state == TaskRecord.State.STOPPING) {
                            signal(DedicatedScript.STOP);
                        } else {
                            mWatchdog.cancel(task);
                            task.startedAtMs = System.currentTimeMillis();
                            task.state = TaskRecord.State.RUNNING;
                            signal(DedicatedScript.START);
                        }
                    } else if (msg.what == DedicatedScript.CLOSING && !done
                            && task.state == TaskRecord.State.RUNNING) {
                        mWatchdog.schedule(task, this::timeout, STOP_HOST_TIMEOUT_MS);
                    } else if (msg.what == DedicatedScript.DONE && child != null && !done) {
                        done = true;
                        if ("ui".equals(key)) releaseWarmupLocked();
                        error = msg.getData().getString(PythonRunner.EXTRA_ERROR);
                        task.resources.finish(msg.getData().getIntArray(TaskResources.COUNTS));
                        mWatchdog.schedule(task, this::timeout, FINISH_DEATH_WAIT_MS);
                        signal(DedicatedScript.EXIT);
                    }
                    return true;
                }
            })));
            mWatchdog.schedule(task, this::timeout, START_TIMEOUT_MS);
            mWatchdog.post(() -> {
                synchronized (mLock) {
                    if (dedicated.get(key) != this) return;
                    if (task.state == TaskRecord.State.STOPPING) {
                        died();
                        return;
                    }
                }
                try {
                    if ("ai_service".equals(key)) {
                        if (mAppContext.startService(intent) == null) throw new IllegalStateException("未找到 AI 服务");
                    } else {
                        mAppContext.startActivity(intent);
                    }
                } catch (RuntimeException failure) {
                    synchronized (mLock) {
                        done = true;
                        error = "启动失败 " + failure;
                        died();
                    }
                }
            });
        }

        void signal(int action) {
            if (child == null) return;
            try {
                child.send(android.os.Message.obtain(null, action));
            } catch (RemoteException dead) {
                mWatchdog.post(this::died);
            }
        }

        void cancelNext() {
            if (next == null) return;
            next.complete(TaskRecord.State.CANCELLED, "已取消");
            next = null;
        }

        void cancel() {
            if (task.state == TaskRecord.State.STOPPING || done) return;
            task.state = TaskRecord.State.STOPPING;
            mWatchdog.schedule(task, this::timeout, STOP_HOST_TIMEOUT_MS);
            signal(DedicatedScript.STOP);
        }

        void timeout() {
            synchronized (mLock) {
                if (dedicated.get(key) != this) return;
                if (task.state == TaskRecord.State.STARTING) {
                    done = true;
                    error = "启动超时";
                }
            }
            // Death and successor launches also run on the watchdog thread.
            if (RuntimeProcessUtil.killProcessByName(mAppContext, task.slotName) || (child != null && child.getBinder().isBinderAlive())) {
                mWatchdog.schedule(task, this::timeout, RETIRE_POLL_MS);
            } else {
                died();
            }
        }

        void died() {
            synchronized (mLock) {
                if (dedicated.get(key) != this) return;
                dedicated.remove(key);
                if ("ui".equals(key)) releaseWarmupLocked();
                if (task.state == TaskRecord.State.STOPPING) complete(TaskRecord.State.CANCELLED, null);
                else if (!done) complete(TaskRecord.State.CRASHED, "专用进程异常退出");
                else complete(error == null ? TaskRecord.State.FINISHED : TaskRecord.State.FAILED, error);
                if (next != null) next.launch();
                // UI 任务结束：宿主已在前台，不必再等首绘的 650ms，立刻重新预热。
                else if ("ui".equals(key)) requestWarmupLocked(0);
            }
        }

        void complete(TaskRecord.State state, String message) {
            finishTaskLocked(task, state, message);
            // A restored UI may replace task before the watchdog sends this broadcast.
            String finishedId = task.id;
            long finishedGeneration = task.generation;
            mWatchdog.post(() -> RuntimeProcessUtil.sendLocalFinished(
                    mAppContext, finishedId, finishedGeneration, message));
        }
    }

    private static String dedicatedKey(TaskRecord task) {
        return "ai_service".equals(task.type) ? "ai_service" : "ui";
    }

    /** 兼容旧入口：默认按 user 类型执行。 */
    public String executeTyped(Context context, String filePath, String scriptId, boolean isDebug,
                               IPluginCallback hostCallback, BindCallback callback) {
        return executeTyped(context, filePath, scriptId, isDebug, hostCallback, callback,
                PythonExec.TYPE_USER);
    }

    /**
     * 提交一个脚本任务。
     *
     * @return null 表示已受理（可能已启动，也可能排队中）；否则是拒绝原因：
     *         BUSY / QUEUE_FULL / DUPLICATE。
     */
    public String executeTyped(Context context, String filePath, String scriptId, boolean isDebug,
                               IPluginCallback hostCallback, BindCallback callback, String taskType) {
        final String type = taskType != null ? taskType : PythonExec.TYPE_USER;
        final String reject;
        synchronized (mLock) {
            ensureInitLocked(context);
            if (mTasks.containsKey(scriptId)) {
                Log.w(TAG, "重复的任务 id: " + scriptId);
                if (callback != null) callback.onBindFailed(scriptId, "DUPLICATE");
                return "DUPLICATE";
            }
            int priority = QueuePolicy.priorityFor(type);
            TaskRecord rec = new TaskRecord(scriptId, type, filePath, isDebug, priority);
            rec.hostCallback = hostCallback;
            rec.bindCallback = callback;
            mTasks.put(scriptId, rec);

            ProcessSlot slot = pickSlotLocked(type);
            if (slot == null) {
                if (QueuePolicy.isQueueable(type)) {
                    if (mQueue.size() >= MAX_QUEUE && !evictForIncomingLocked(rec)) {
                        mTasks.remove(scriptId);
                        if (callback != null) callback.onBindFailed(scriptId, "QUEUE_FULL");
                        return "QUEUE_FULL";
                    }
                    long ttlMs = QueuePolicy.queueTtlFor(type);
                    rec.queueDeadlineMs = System.currentTimeMillis() + ttlMs;
                    rec.state = TaskRecord.State.QUEUED;
                    mQueue.add(scriptId);
                    scheduleQueueExpiryLocked(rec, ttlMs);
                    Log.i(TAG, "任务排队 script=" + scriptId + " type=" + type
                            + " queue=" + mQueue.size() + "/" + MAX_QUEUE);
                    return null;
                }
                mTasks.remove(scriptId);
                if (callback != null) callback.onBindFailed(scriptId, "BUSY");
                Log.w(TAG, "进程池已满且该类型不排队 type=" + type + " script=" + scriptId);
                return "BUSY";
            }
            startOnSlotLocked(mAppContext, slot, rec);
            reject = null;
        }
        return reject;
    }

    private ProcessSlot pickSlotLocked(String type) {
        if (PythonExec.TYPE_SESSION.equals(type)) {
            // 保留槽只给常驻会话；会话本身只有一个。
            for (int i = GENERAL_SLOTS; i < mSlots.length; i++) {
                if (mSlots[i].isIdle()) return mSlots[i];
            }
            return null;
        }
        for (int i = 0; i < GENERAL_SLOTS && i < mSlots.length; i++) {
            if (mSlots[i].isIdle()) return mSlots[i];
        }
        return null;
    }

    /** 队列满时尝试淘汰一个优先级更低的排队任务（最老的）。 */
    private boolean evictForIncomingLocked(TaskRecord incoming) {
        String victim = QueuePolicy.pickEvictionVictim(mQueue, mTasks, incoming.priority);
        if (victim == null) return false;
        mQueue.remove(victim);
        TaskRecord rec = mTasks.get(victim);
        if (rec != null) {
            finishTaskLocked(rec, TaskRecord.State.CANCELLED, "被更高优先级任务挤掉");
        }
        final String victimId = victim;
        mWatchdog.post(() -> RuntimeProcessUtil.sendLocalFinished(mAppContext, victimId, -1L, "被更高优先级任务挤掉"));
        Log.w(TAG, "队列已满，淘汰低优先级任务 " + victimId);
        return true;
    }

    /** 历史记录只保留诊断信息。任务结束不代表对应的进程槽位已可复用。 */
    private void finishTaskLocked(TaskRecord rec, TaskRecord.State state, String error) {
        if (rec.isTerminal()) return;
        mWatchdog.cancel(rec);
        rec.hostCallback = null;
        rec.bindCallback = null;
        rec.finishedAtMs = System.currentTimeMillis();
        rec.error = error;
        rec.state = state;
        rec.resources.finish(null);
        if (rec.debug) {
            String id = rec.id;
            String failure = state == TaskRecord.State.FAILED || state == TaskRecord.State.CRASHED ? error : null;
            mWatchdog.post(() -> DebugSessionManager.getInstance().taskFinished(
                    id, failure, state == TaskRecord.State.FINISHED));
        }
        mFinished.addLast(rec);
        if (mFinished.size() > MAX_FINISHED_TASKS) {
            TaskRecord oldest = mFinished.removeFirst();
            mTasks.remove(oldest.id, oldest);
        }
        notifyTaskOutcomeLocked(rec);
    }

    private void notifyTaskOutcomeLocked(TaskRecord rec) {
        for (TaskOutcomeListener listener : mOutcomeListeners) {
            try {
                listener.onTaskOutcome(rec.id, rec.state.name(), rec.error, rec.finishedAtMs);
            } catch (Throwable ignored) {
            }
        }
    }

    public void addTaskOutcomeListener(TaskOutcomeListener listener) {
        if (listener != null && !mOutcomeListeners.contains(listener)) {
            mOutcomeListeners.add(listener);
        }
    }

    public void removeTaskOutcomeListener(TaskOutcomeListener listener) {
        if (listener != null) mOutcomeListeners.remove(listener);
    }

    private void scheduleQueueExpiryLocked(TaskRecord rec, long ttlMs) {
        String scriptId = rec.id;
        mWatchdog.schedule(rec, () -> {
            synchronized (mLock) {
                if (mTasks.get(scriptId) != rec || rec.state != TaskRecord.State.QUEUED) return;
                mQueue.remove(scriptId);
                finishTaskLocked(rec, TaskRecord.State.FAILED, "排队超时");
            }
            Log.w(TAG, "排队超时任务 " + scriptId);
            RuntimeProcessUtil.sendLocalFinished(mAppContext, scriptId, -1L, "排队超时");
            dispatchQueued();
        }, ttlMs);
    }

    // ── 槽位启动/连接/死亡 ───────────────────────────────────────────────────

    private void startOnSlotLocked(Context context, ProcessSlot slot, TaskRecord rec) {
        final String scriptId = rec.id;
        final long gen = ++slot.generation;
        slot.state = ProcessSlot.State.STARTING;
        slot.taskId = scriptId;
        slot.filePath = rec.filePath;
        slot.debug = rec.debug;
        slot.host = null;
        slot.connection = null;
        slot.deathRecipient = null;
        slot.startedAtMs = System.currentTimeMillis();
        slot.stoppedAtMs = 0L;

        rec.slotIndex = slot.index;
        rec.slotName = slot.name;
        rec.generation = gen;
        rec.state = TaskRecord.State.STARTING;
        rec.startedAtMs = slot.startedAtMs;

        final Intent intent = new Intent(context, slot.serviceClass);
        intent.putExtra("script_path", rec.filePath);
        intent.putExtra("is_debug", rec.debug);
        intent.putExtra(PythonRunner.EXTRA_SCRIPT_ID, scriptId);
        intent.putExtra(PythonRunner.EXTRA_RUN_GENERATION, gen);
        intent.putExtra(PythonRunner.EXTRA_TASK_TYPE, rec.type);

        final IPluginCallback hostCallback = rec.hostCallback;
        final BindCallback callback = rec.bindCallback;

        final ServiceConnection[] connHolder = new ServiceConnection[1];
        final ServiceConnection conn = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
                onSlotConnected(slot, gen, scriptId, connHolder[0], service, hostCallback, callback);
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                onSlotDied(slot, gen, connHolder[0], "disconnected");
            }

            @Override
            public void onBindingDied(ComponentName name) {
                onSlotDied(slot, gen, connHolder[0], "bindingDied");
            }

            @Override
            public void onNullBinding(ComponentName name) {
                onSlotDied(slot, gen, connHolder[0], "nullBinding");
            }
        };
        connHolder[0] = conn;
        slot.connection = conn;

        // 启动超时看门狗（只对 STARTING 有效）
        mWatchdog.schedule(rec, () -> onStartTimeout(slot.index, gen, scriptId), START_TIMEOUT_MS);

        try {
            context.startService(intent);
        } catch (Exception e) {
            Log.e(TAG, "startService failed for " + scriptId, e);
            failStart(slot, gen, scriptId, callback, e.getMessage() != null ? e.getMessage() : "startService failed", false);
            return;
        }
        boolean bound;
        try {
            bound = context.bindService(intent, conn, Context.BIND_AUTO_CREATE);
        } catch (Exception e) {
            Log.e(TAG, "bindService exception for " + scriptId, e);
            bound = false;
        }
        if (!bound) {
            Log.e(TAG, "bindService failed for " + scriptId);
            failStart(slot, gen, scriptId, callback, "bindService returned false", true);
        }
    }

    private void failStart(ProcessSlot slot, long gen, String scriptId, BindCallback callback,
                           String error, boolean stopService) {
        ServiceConnection conn = null;
        boolean matched = false;
        synchronized (mLock) {
            if (slot.generation == gen) {
                matched = true;
                if (stopService) retireSlotLocked(slot);
                else conn = freeSlotLocked(slot);
                TaskRecord rec = mTasks.get(scriptId);
                if (rec != null && rec.isActive()) {
                    finishTaskLocked(rec, TaskRecord.State.FAILED, error);
                }
            }
        }
        if (!matched) return;
        RuntimeProcessUtil.unbindQuietly(mAppContext, conn);
        RuntimeProcessUtil.sendLocalFinished(mAppContext, scriptId, gen, error);
        if (callback != null) callback.onBindFailed(scriptId, error);
        dispatchQueued();
    }

    private void onStartTimeout(int idx, long gen, String scriptId) {
        final ProcessSlot slot = mSlots[idx];
        boolean matched = false;
        BindCallback callback = null;
        synchronized (mLock) {
            if (slot.generation != gen || slot.state != ProcessSlot.State.STARTING) return;
            if (!scriptId.equals(slot.taskId)) return;
            matched = true;
            slot.state = ProcessSlot.State.STOPPING;
            TaskRecord rec = mTasks.get(scriptId);
            if (rec != null && rec.isActive()) {
                callback = rec.bindCallback;
                finishTaskLocked(rec, TaskRecord.State.FAILED, "启动超时");
            }
            retireSlotLocked(slot);
        }
        if (!matched) return;
        Log.e(TAG, "槽位启动超时 " + slot.name + " script=" + scriptId);
        RuntimeProcessUtil.sendLocalFinished(mAppContext, scriptId, gen, "启动超时");
        if (callback != null) callback.onBindFailed(scriptId, "START_TIMEOUT");
    }

    private void onSlotConnected(ProcessSlot slot, long gen, String scriptId,
                                 ServiceConnection conn, IBinder service,
                                 IPluginCallback hostCallback, BindCallback callback) {
        final IPluginHost host = IPluginHost.Stub.asInterface(service);
        if (host == null) {
            onSlotDied(slot, gen, conn, "nullHost");
            return;
        }
        final IBinder.DeathRecipient death = () -> onSlotDied(slot, gen, conn, "binderDied");
        try {
            service.linkToDeath(death, 0);
        } catch (RemoteException e) {
            Log.w(TAG, "linkToDeath failed: " + slot.name + " -> " + e.getMessage());
            onSlotDied(slot, gen, conn, "linkToDeath");
            return;
        }
        final boolean cancelled;
        synchronized (mLock) {
            if (slot.generation != gen || !scriptId.equals(slot.taskId)) {
                RuntimeProcessUtil.unbindQuietly(mAppContext, conn);
                return;
            }
            cancelled = slot.state == ProcessSlot.State.STOPPING;
            slot.host = host;
            slot.deathRecipient = death;
        }
        if (cancelled) {
            deactivateAsync(slot, gen, host);
            return;
        }

        Bundle config = new Bundle();
        if (hostCallback != null) {
            config.putBinder(PluginConstants.KEY_HOST_CALLBACK, hostCallback.asBinder());
        }
        config.putInt(PluginConstants.KEY_PROTOCOL_VERSION, PluginConstants.PROTOCOL_VERSION);
        config.putLong(PythonRunner.EXTRA_RUN_GENERATION, gen);
        Messenger started = new Messenger(new Handler(Looper.getMainLooper(), message -> {
            if (message.what == 1) onScriptStarted(slot, gen, scriptId, callback, message.replyTo);
            return true;
        }));
        config.putBinder(PythonScriptService.EXTRA_STARTED, started.getBinder());
        mLifecycleCalls.execute(() -> {
            synchronized (mLock) {
                if (slot.generation != gen || slot.host != host
                        || slot.state != ProcessSlot.State.STARTING) return;
            }
            try {
                host.onActivate(config);
            } catch (RemoteException | RuntimeException e) {
                Log.e(TAG, "onActivate failed: " + scriptId, e);
                onSlotDied(slot, gen, conn, "onActivate");
            }
        });
    }

    private void deactivateAsync(ProcessSlot slot, long gen, IPluginHost host) {
        mLifecycleCalls.execute(() -> {
            synchronized (mLock) {
                if (slot.generation != gen || slot.host != host
                        || slot.state != ProcessSlot.State.STOPPING) return;
            }
            try {
                host.onDeactivate();
            } catch (RemoteException | RuntimeException e) {
                // 广播、Binder 死亡回调和已登记的超时处理仍然有效。
                Log.w(TAG, "停止通知失败 " + slot.name + " gen=" + gen, e);
            }
        });
    }

    private void onScriptStarted(ProcessSlot slot, long gen, String scriptId, BindCallback callback, Messenger child) {
        IPluginHost boundHost;
        synchronized (mLock) {
            if (slot.generation != gen || !scriptId.equals(slot.taskId)
                    || slot.state != ProcessSlot.State.STARTING) return;
            TaskRecord rec = mTasks.get(scriptId);
            if (rec == null || rec.state != TaskRecord.State.STARTING) return;
            mWatchdog.cancel(rec);
            slot.state = ProcessSlot.State.RUNNING;
            rec.state = TaskRecord.State.RUNNING;
            rec.resources.attach(child);
            if (slot.session) runningSessionId = scriptId;
            boundHost = slot.host;
        }
        Log.i(TAG, "脚本已激活 slot=" + slot.name + " script=" + scriptId + " gen=" + gen);
        if (callback != null) callback.onBound(scriptId, boundHost);
    }

    private void onSlotDied(ProcessSlot slot, long gen, ServiceConnection conn, String reason) {
        final ServiceConnection oldConn;
        final String taskId;
        TaskRecord rec = null;
        BindCallback startFailure = null;
        boolean sendFinished = false;
        synchronized (mLock) {
            if (slot.generation != gen || slot.connection != conn) return;
            taskId = slot.taskId;
            // 空绑定、绑定失效和激活 RPC 失败都可能留下活进程。
            // 仅在确认远端死亡时立即复用槽位，其他情况交给看门狗清理。
            if (slot.host != null && !slot.host.asBinder().isBinderAlive()) {
                oldConn = freeSlotLocked(slot);
            } else {
                retireSlotLocked(slot);
                oldConn = null;
            }
            if (taskId != null) {
                rec = mTasks.get(taskId);
                if (rec != null && rec.isActive()) {
                    sendFinished = true;
                    if (rec.state == TaskRecord.State.STARTING) startFailure = rec.bindCallback;
                    if (rec.state == TaskRecord.State.STOPPING) {
                        finishTaskLocked(rec, TaskRecord.State.CANCELLED, "已停止");
                    } else {
                        finishTaskLocked(rec, TaskRecord.State.CRASHED, "进程异常退出 (" + reason + ")");
                    }
                }
            }
        }
        RuntimeProcessUtil.unbindQuietly(mAppContext, oldConn);
        Log.i(TAG, "槽位断连 " + slot.name + " task=" + taskId + " reason=" + reason
                + (rec != null ? " state=" + rec.state : ""));
        if (sendFinished) {
            RuntimeProcessUtil.sendLocalFinished(mAppContext, taskId, gen, rec.error);
        }
        dispatchQueued();
        if (startFailure != null) startFailure.onBindFailed(taskId, rec.error);
    }

    private ServiceConnection freeSlotLocked(ProcessSlot slot) {
        if (slot.session) runningSessionId = null;
        ServiceConnection conn = slot.connection;
        slot.generation++;
        slot.clear();
        return conn;
    }

    private void retireSlotLocked(ProcessSlot slot) {
        if (slot.session) runningSessionId = null;
        final long generation = ++slot.generation;
        final String taskId = slot.taskId;
        final ServiceConnection connection = slot.connection;
        final IBinder binder = slot.host != null ? slot.host.asBinder() : null;
        slot.state = ProcessSlot.State.STOPPING;
        slot.stoppedAtMs = System.currentTimeMillis();
        slot.connection = null;
        slot.deathRecipient = null;
        mWatchdog.post(() -> {
            RuntimeProcessUtil.unbindQuietly(mAppContext, connection);
            synchronized (mLock) {
                if (slot.generation != generation) return;
            }
            try {
                if (mAppContext != null) mAppContext.stopService(new Intent(mAppContext, slot.serviceClass));
            } catch (Exception error) {
                Log.w(TAG, "停止脚本服务失败 " + slot.name, error);
            }
            awaitRetirement(slot, generation, taskId, binder);
        });
    }

    private void awaitRetirement(ProcessSlot slot, long generation, String taskId, IBinder binder) {
        synchronized (mLock) {
            if (slot.generation != generation) return;
        }
        if (RuntimeProcessUtil.killProcessByName(mAppContext, slot.name) || (binder != null && binder.isBinderAlive())) {
            mWatchdog.postDelayed(() -> awaitRetirement(slot, generation, taskId, binder),
                    RETIRE_POLL_MS);
            return;
        }
        forceFree(slot.index, generation, taskId);
    }

    private void forceFree(int idx, long gen, String scriptId) {
        final ProcessSlot slot = mSlots[idx];
        ServiceConnection conn = null;
        boolean matched = false;
        TaskRecord rec = null;
        synchronized (mLock) {
            if (slot.generation != gen) return;
            if (scriptId != null && !scriptId.equals(slot.taskId)) return;
            matched = true;
            String taskId = slot.taskId;
            conn = freeSlotLocked(slot);
            if (taskId != null) {
                rec = mTasks.get(taskId);
                if (rec != null && rec.isActive()) {
                    finishTaskLocked(rec, TaskRecord.State.CANCELLED, "强制结束");
                }
            }
        }
        if (!matched) return;
        RuntimeProcessUtil.unbindQuietly(mAppContext, conn);
        Log.w(TAG, "槽位 " + slot.name + " 强制归还 (task=" + scriptId + ")");
        if (rec != null && rec.state == TaskRecord.State.CANCELLED && rec.error != null
                && "强制结束".equals(rec.error)) {
            RuntimeProcessUtil.sendLocalFinished(mAppContext, scriptId, -1L, rec.error);
        }
        dispatchQueued();
    }

    // ── 结束广播 / 停止 ──────────────────────────────────────────────────────

    private void onScriptFinished(String id, long gen, String error, int[] counts) {
        synchronized (mLock) {
            TaskRecord rec = mTasks.get(id);
            if (rec == null || rec.isTerminal()) return;
            DedicatedRun run = dedicated.get(dedicatedKey(rec));
            if (run != null && (run.task == rec || (run.next != null && run.next.task == rec))) return;
            if (gen >= 0 && rec.generation >= 0 && gen != rec.generation) {
                Log.w(TAG, "忽略陈旧结束广播 script=" + id + " gen=" + gen
                        + " current=" + rec.generation);
                return;
            }
            if (counts != null) rec.resources.finish(counts);
            if (rec.state == TaskRecord.State.QUEUED) {
                mQueue.remove(id);
                finishTaskLocked(rec, TaskRecord.State.CANCELLED, error != null ? error : "已取消");
                return;
            }
            if (rec.state == TaskRecord.State.STOPPING) {
                finishTaskLocked(rec, TaskRecord.State.CANCELLED, error);
            } else if (error != null && !error.isEmpty()) {
                finishTaskLocked(rec, TaskRecord.State.FAILED, error);
            } else {
                finishTaskLocked(rec, TaskRecord.State.FINISHED, null);
            }
            ProcessSlot slot = rec.slotIndex >= 0 ? mSlots[rec.slotIndex] : null;
            if (slot != null && id.equals(slot.taskId) && slot.generation == rec.generation) {
                if (slot.session) runningSessionId = null;
                slot.state = ProcessSlot.State.STOPPING;
                slot.stoppedAtMs = rec.finishedAtMs;
                final int idx = rec.slotIndex;
                final long g = rec.generation;
                final String sid = rec.id;
                mWatchdog.postDelayed(() -> onFinishDeathWaitTimeout(idx, g, sid),
                        FINISH_DEATH_WAIT_MS);
            }
            Log.i(TAG, "任务结束 script=" + id + " state=" + rec.state + " type=" + rec.type
                    + (error != null ? " err=" + error : ""));
        }
    }

    /** 结束广播后进程迟迟不退（正常 500ms 内自杀）：宿主兜底强杀。 */
    private void onFinishDeathWaitTimeout(int idx, long gen, String scriptId) {
        final ProcessSlot slot = mSlots[idx];
        synchronized (mLock) {
            if (slot.generation != gen || !scriptId.equals(slot.taskId)) return;
            retireSlotLocked(slot);
        }
        Log.w(TAG, "脚本已发结束广播但进程未退出，宿主强制结束 " + slot.name + " script=" + scriptId);
    }

    /** 停止一个任务（三级停止的 L0/L1 发起端）。 */
    public boolean requestStop(String scriptId) {
        if (scriptId == null) return false;
        final TaskRecord rec;
        final ProcessSlot slot;
        final IPluginHost host;
        final long gen;
        final boolean wasQueued;
        synchronized (mLock) {
            rec = mTasks.get(scriptId);
            if (rec == null || rec.isTerminal()) return false;
            DedicatedRun run = dedicated.get(dedicatedKey(rec));
            if (run != null && run.task == rec) {
                run.cancel();
                return true;
            }
            if (run != null && run.next != null && run.next.task == rec) {
                run.cancelNext();
                return true;
            }
            if (rec.state == TaskRecord.State.STOPPING) return true;
            if (rec.state == TaskRecord.State.QUEUED) {
                mQueue.remove(scriptId);
                finishTaskLocked(rec, TaskRecord.State.CANCELLED, "已取消");
                wasQueued = true;
                slot = null;
                host = null;
                gen = -1L;
            } else {
                wasQueued = false;
                slot = rec.slotIndex >= 0 ? mSlots[rec.slotIndex] : null;
                if (slot == null || slot.generation != rec.generation) return false;
                rec.state = TaskRecord.State.STOPPING;
                if (slot.session) runningSessionId = null;
                slot.state = ProcessSlot.State.STOPPING;
                slot.stoppedAtMs = System.currentTimeMillis();
                host = slot.host;
                gen = rec.generation;
                mWatchdog.schedule(rec, () -> onStopTimeout(scriptId, gen), STOP_HOST_TIMEOUT_MS);
            }
        }
        if (wasQueued) {
            RuntimeProcessUtil.sendLocalFinished(mAppContext, scriptId, -1L, "已取消");
            dispatchQueued();
            return true;
        }
        if (host != null) deactivateAsync(slot, gen, host);
        try {
            Intent intent = new Intent(PythonRunner.ACTION_STOP_SCRIPT);
            intent.putExtra(PythonRunner.EXTRA_SCRIPT_ID, scriptId);
            intent.putExtra(PythonRunner.EXTRA_RUN_GENERATION, gen);
            intent.setPackage(mAppContext.getPackageName());
            mAppContext.sendBroadcast(intent);
        } catch (Exception ignored) {
        }
        Log.i(TAG, "请求停止脚本 " + scriptId + " gen=" + gen);
        return true;
    }

    /** L2 兜底：协作停止（3s）与子进程自灭（3s）都超时后，宿主强杀。 */
    private void onStopTimeout(String scriptId, long gen) {
        final ProcessSlot slot;
        synchronized (mLock) {
            TaskRecord rec = mTasks.get(scriptId);
            if (rec == null || rec.generation != gen) return;
            if (rec.state != TaskRecord.State.STOPPING) return;
            slot = rec.slotIndex >= 0 ? mSlots[rec.slotIndex] : null;
            if (slot == null || slot.generation != gen) return;
            retireSlotLocked(slot);
        }
        Log.e(TAG, "停止超时，宿主强制结束脚本进程 " + slot.name + " script=" + scriptId);
    }

    // ── 队列调度 ─────────────────────────────────────────────────────────────

    private void dispatchQueued() {
        synchronized (mLock) {
            if (mAppContext == null) return;
            while (true) {
                String nextId = null;
                Iterator<String> it = mQueue.iterator();
                while (it.hasNext()) {
                    String id = it.next();
                    TaskRecord rec = mTasks.get(id);
                    if (rec == null || rec.state != TaskRecord.State.QUEUED) {
                        it.remove();
                        continue;
                    }
                    ProcessSlot slot = pickSlotLocked(rec.type);
                    if (slot == null) break; // 没有空槽，等下一次释放
                    it.remove();
                    nextId = id;
                    startOnSlotLocked(mAppContext, slot, rec);
                    break;
                }
                if (nextId == null) return;
            }
        }
    }

    // ── 旧接口兼容 ───────────────────────────────────────────────────────────

    public IPluginHost getHost(String scriptId) {
        if (scriptId == null) return null;
        synchronized (mLock) {
            TaskRecord rec = mTasks.get(scriptId);
            if (rec == null || rec.slotIndex < 0 || rec.isTerminal()
                    || rec.state == TaskRecord.State.STOPPING) return null;
            ProcessSlot slot = mSlots[rec.slotIndex];
            if (slot == null || !scriptId.equals(slot.taskId) || slot.generation != rec.generation) return null;
            return slot.host;
        }
    }

    public Bundle callScript(String scriptId, String method, Bundle params) {
        IPluginHost host = getHost(scriptId);
        if (host == null) {
            Bundle error = new Bundle();
            error.putString("error", "Script not bound: " + scriptId);
            return error;
        }
        try {
            return host.call(method, params != null ? params : new Bundle());
        } catch (RemoteException e) {
            Bundle error = new Bundle();
            error.putString("error", e.getMessage());
            return error;
        }
    }

    public void sendEventToScript(String scriptId, String eventType, Bundle data) {
        IPluginHost host = getHost(scriptId);
        if (host != null) {
            try {
                host.onEvent(eventType, data);
            } catch (RemoteException ignored) {
            }
        }
    }

    /** 旧结束广播入口：只标记结束，等进程退出后释放槽位。 */
    public void release(String scriptId) {
        onScriptFinished(scriptId, -1L, null, null);
    }

    public boolean isSessionRunning(String id) {
        return id != null && id.equals(runningSessionId);
    }

    /** 任务是否仍在排队/启动/运行/停止中（ScriptManager 清理残留时用）。 */
    public boolean isTrackedActive(String scriptId) {
        if (scriptId == null) return false;
        synchronized (mLock) {
            TaskRecord rec = mTasks.get(scriptId);
            return rec != null && rec.isActive();
        }
    }

    /** 强制重置：结束全部脚本进程、清空任务与队列（卡死恢复）。 */
    public void forceReset(Context context) {
        List<String> finishedIds = new ArrayList<>();
        synchronized (mLock) {
            warmRequest++;
            releaseWarmupLocked();
            if (mAppContext == null && context != null) mAppContext = context.getApplicationContext();
            for (ProcessSlot slot : mSlots) retireSlotLocked(slot);
            for (DedicatedRun run : dedicated.values()) {
                run.cancelNext();
                run.cancel();
            }
            // 完成任务时可能同步移除最旧的历史记录。
            for (TaskRecord r : new ArrayList<>(mTasks.values())) {
                DedicatedRun run = dedicated.get(dedicatedKey(r));
                if (run != null && run.task == r) continue;
                if (r.isActive()) {
                    finishTaskLocked(r, TaskRecord.State.CANCELLED, "强制重置");
                    finishedIds.add(r.id);
                }
            }
            mQueue.clear();
        }
        for (String id : finishedIds) RuntimeProcessUtil.sendLocalFinished(mAppContext, id, -1L, "强制重置");
        Log.w(TAG, "PythonRuntimeManager 已提交强制重置 slots=" + mSlots.length);
    }

    // ── 状态/诊断 ────────────────────────────────────────────────────────────

    public Bundle status() {
        Bundle b = new Bundle();
        synchronized (mLock) {
            int total = mSlots.length;
            int busy = 0;
            int free = 0;
            int running = 0;
            JSONArray slotsJson = new JSONArray();
            for (ProcessSlot s : mSlots) {
                if (s.isBusy()) busy++;
                else free++;
                TaskRecord rec = s.taskId != null ? mTasks.get(s.taskId) : null;
                if (rec != null && (rec.state == TaskRecord.State.STARTING
                        || rec.state == TaskRecord.State.RUNNING)) {
                    running++;
                }
                slotsJson.put(RuntimeDiagnostics.slotJson(s, rec));
            }
            b.putInt("slots", total);
            b.putInt("general_slots", GENERAL_SLOTS);
            b.putInt("session_slots", total - GENERAL_SLOTS);
            b.putInt("busy", busy);
            b.putInt("free", free);
            b.putInt("running", running);
            b.putInt("queued", mQueue.size());
            b.putString("slots_detail", slotsJson.toString());
            b.putString("tasks", RuntimeDiagnostics.tasksJson(mTasks.values()).toString());
        }
        return b;
    }

    public JSONObject taskResources(String taskId) throws org.json.JSONException {
        TaskRecord task;
        synchronized (mLock) {
            task = mTasks.get(taskId);
            if (task == null) {
                return new JSONObject().put("ok", false).put("task_id", taskId).put("error", "任务不存在或已淘汰");
            }
        }
        int[] live = null;
        boolean timeout = false;
        try {
            live = task.resources.sample(mWatchdog.looper());
        } catch (java.util.concurrent.TimeoutException busy) {
            timeout = true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        synchronized (mLock) {
            return task.resources.describe(task, live, timeout);
        }
    }

    /**
     * 读取一个脚本任务的权威状态（包括已结束进入历史窗口的任务）。
     * 返回 found/state/terminal/error/finished_at 等；供 MCP 任务层查询终态与错误原因。
     */
    public JSONObject taskOutcome(String scriptId) throws org.json.JSONException {
        JSONObject out = new JSONObject();
        if (scriptId == null) {
            out.put("found", false);
            return out;
        }
        synchronized (mLock) {
            TaskRecord rec = mTasks.get(scriptId);
            if (rec == null) {
                for (TaskRecord finished : mFinished) {
                    if (scriptId.equals(finished.id)) {
                        rec = finished;
                        break;
                    }
                }
            }
            if (rec == null) {
                out.put("found", false);
                return out;
            }
            out.put("found", true);
            out.put("script_id", rec.id);
            out.put("state", rec.state.name());
            out.put("terminal", rec.isTerminal());
            out.put("type", rec.type);
            out.put("file_path", rec.filePath == null ? "" : rec.filePath);
            out.put("error", rec.error == null ? "" : rec.error);
            out.put("finished_at", rec.finishedAtMs);
            out.put("created_at", rec.createdAtMs);
            return out;
        }
    }

    public String diagnosticsJson() {
        JSONObject root = new JSONObject();
        synchronized (mLock) {
            try {
                JSONArray slotsJson = new JSONArray();
                for (ProcessSlot s : mSlots) {
                    slotsJson.put(RuntimeDiagnostics.slotJson(s,
                            s.taskId != null ? mTasks.get(s.taskId) : null));
                }
                root.put("slots", slotsJson);
                root.put("uiWarmup", uiWarmupState());
                root.put("uiWarmupStats", uiWarmupStatsLocked());
                root.put("tasks", RuntimeDiagnostics.tasksJson(mTasks.values()));
                root.put("queue", new JSONArray(mQueue));
                root.put("max_queue", MAX_QUEUE);
            } catch (Exception ignored) {
            }
        }
        return root.toString();
    }

    // ── 工具方法 ─────────────────────────────────────────────────────────────
}
