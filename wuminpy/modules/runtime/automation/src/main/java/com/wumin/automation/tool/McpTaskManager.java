package com.wumin.automation.tool;

import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.Executors;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * MCP 统一任务管理器：任务状态、取消、超时与终态提交的唯一决定者。
 *
 * <pre>
 * RUNNING ──&gt; COMPLETED / FAILED
 *    │
 *    ├──&gt; CANCELLING ──&gt; CANCELLED / FAILED
 *    └──&gt; TIMING_OUT ──&gt; TIMED_OUT / FAILED
 * </pre>
 *
 * <p>停止竞态：第一个停止请求（取消或超时）决定停止原因并进入对应的中间态；
 * 后续取消/超时请求只共享同一轮清理，不会改写原因或重复调用清理钩子。
 * 只有清理钩子确认资源已回收（返回 true）或执行器上报终态后，才提交最终状态。</p>
 *
 * <p>调度：超时调度器只负责把任务从 RUNNING 切到 TIMING_OUT 并把清理钩子提交到独立的
 * cleanup 线程池，不在调度线程同步执行可能耗时数秒的停止逻辑，避免阻塞其他任务超时。</p>
 *
 * <p>终态权威来源：PythonRuntimeManager、AgentShellRuntime、AppActionRecorder、
 * MediaProjectionSession 等执行器；Probe 仅作快速结束/迟到事件的兜底刷新。</p>
 */
public final class McpTaskManager {

    /** 停止原因：决定进入 cancelling 还是 timing_out 及最终语义；reason 仅用于展示与日志。 */
    public enum StopCause {
        CANCEL,
        TIMEOUT,
        SHUTDOWN
    }

    /** 外部任务终态探针：返回 null 表示仍在运行；返回 Outcome 表示已有终态。 */
    public interface Probe {
        Outcome poll();
    }

    /** 取消处理器：返回 true 表示已确认停止；false 表示请求已发出、等待执行器上报终态。 */
    public interface CancelHandler {
        boolean cancel(StopCause cause, String reason) throws Exception;
    }

    /** 执行器上报的终态。 */
    public static final class Outcome {
        public final String state;
        public final String error;
        public final String result;

        private Outcome(String state, String error, String result) {
            this.state = state;
            this.error = error == null ? "" : error;
            this.result = result == null ? "" : result;
        }

        public static Outcome completed(String result) {
            return new Outcome("completed", "", result);
        }

        public static Outcome failed(String error) {
            return new Outcome("failed", error, "");
        }

        public static Outcome cancelled(String error) {
            return new Outcome("cancelled", error, "");
        }

        public static Outcome timedOut(String error) {
            return new Outcome("timed_out", error, "");
        }
    }

    public static final class Task {
        public final String id;
        public final String type;
        public final String label;
        public final long startedAt;
        public final long timeoutMs;
        volatile String refId;
        volatile String state = "running";
        volatile long finishedAt;
        volatile long cancellingAt;
        volatile String error = "";
        volatile String result = "";
        volatile String cancelReason = "";
        volatile boolean cancelRequested;
        volatile StopCause stopCause;
        volatile long cleanupQueuedAt;
        volatile long cleanupStartedAt;
        volatile boolean queueWarned;
        volatile String queueWarning = "";
        private volatile CancelHandler cancelHandler;
        private volatile Probe probe;
        private volatile ScheduledFuture<?> timeoutFuture;
        private volatile ScheduledFuture<?> cancelTimeoutFuture;
        private volatile ScheduledFuture<?> queueWarnFuture;

        Task(String id, String type, String label, long timeoutMs,
             CancelHandler cancelHandler, String refId, Probe probe) {
            this.id = id;
            this.type = type == null ? "" : type;
            this.label = label == null ? "" : label;
            this.startedAt = System.currentTimeMillis();
            this.timeoutMs = Math.max(0L, timeoutMs);
            this.cancelHandler = cancelHandler;
            this.refId = refId == null ? "" : refId;
            this.probe = probe;
        }

        public String id() {
            return id;
        }

        public String state() {
            return state;
        }

        public boolean isActive() {
            String s = state;
            return "running".equals(s) || "cancelling".equals(s) || "timing_out".equals(s);
        }

        public boolean isCancelling() {
            return "cancelling".equals(state);
        }

        public boolean isTimingOut() {
            return "timing_out".equals(state);
        }

        public boolean isCancelRequested() {
            return cancelRequested;
        }

        public String cancelReason() {
            return cancelReason;
        }

        public StopCause stopCause() {
            return stopCause;
        }

        public void setRefId(String refId) {
            this.refId = refId == null ? "" : refId;
        }

        /**
         * 执行器权威确认自然结束：即使已收到停止请求（cancelling/timing_out），
         * 也按真实结果立即结算为 completed，不会卡在停止中间态直到确认超时。
         */
        public void complete(String summary) {
            finish("completed", summary, "");
        }

        public void fail(String err) {
            finish("failed", "", err == null ? "" : err);
        }

        /** 执行器确认超时终止（RUNNING 自检超时或 TIMING_OUT 清理完成）。 */
        public void timeout(String err) {
            finish("timed_out", "", err == null ? "" : err);
        }

        /** 执行器确认取消（RUNNING 被运行时取消或 CANCELLING 清理完成）。 */
        public void cancelled(String reason) {
            finish("cancelled", "", reason == null ? "" : reason);
        }

        /**
         * 执行器检测到停止请求已发出后收尾：按首次停止原因提交终态
         * （cancelling → cancelled，timing_out → timed_out），避免停止请求被忽略后卡在中间态。
         */
        public void stopped(String reason) {
            String s = state;
            if ("timing_out".equals(s)) {
                finish("timed_out", "", cancelReason.isEmpty() ? reason : cancelReason);
            } else if ("cancelling".equals(s) || "running".equals(s)) {
                finish("cancelled", "", cancelReason.isEmpty() ? reason : cancelReason);
            }
        }

        /** 底层执行器/事件监听器主动上报终态（事件驱动，不依赖查询）。 */
        public void applyOutcome(Outcome outcome) {
            if (outcome == null) return;
            String next = outcome.state == null ? "" : outcome.state;
            if ("completed".equals(next)) finish("completed", outcome.result, "");
            else if ("failed".equals(next)) finish("failed", "", outcome.error);
            else if ("cancelled".equals(next)) finish("cancelled", "", outcome.error);
            else if ("timed_out".equals(next)) finish("timed_out", "", outcome.error);
        }

        private void finish(String finalState, String summary, String err) {
            synchronized (this) {
                boolean allowed;
                switch (finalState) {
                    case "completed":
                        allowed = "running".equals(state) || "cancelling".equals(state)
                                || "timing_out".equals(state);
                        break;
                    case "cancelled":
                        allowed = "running".equals(state) || "cancelling".equals(state);
                        break;
                    case "timed_out":
                        allowed = "running".equals(state) || "timing_out".equals(state);
                        break;
                    case "failed":
                        allowed = "running".equals(state) || "cancelling".equals(state)
                                || "timing_out".equals(state);
                        break;
                    default:
                        allowed = false;
                }
                if (!allowed) return;
                state = finalState;
                if (summary != null && !summary.isEmpty()) result = summary;
                if (err != null && !err.isEmpty()) error = err;
                if ("cancelled".equals(finalState) && error.isEmpty()) {
                    error = cancelReason.isEmpty() ? "已取消" : cancelReason;
                }
                if ("timed_out".equals(finalState) && error.isEmpty()) {
                    error = cancelReason.isEmpty()
                            ? "任务超时（" + timeoutMs + "ms）" : cancelReason;
                }
                finishedAt = System.currentTimeMillis();
                cancelHandler = null;
                probe = null;
                cancelTimersLocked();
            }
        }

        private void cancelTimersLocked() {
            ScheduledFuture<?> t = timeoutFuture;
            timeoutFuture = null;
            if (t != null) t.cancel(false);
            ScheduledFuture<?> c = cancelTimeoutFuture;
            cancelTimeoutFuture = null;
            if (c != null) c.cancel(false);
            ScheduledFuture<?> q = queueWarnFuture;
            queueWarnFuture = null;
            if (q != null) q.cancel(false);
        }

        private void refreshFromProbe() {
            Probe current = probe;
            if (current == null) return;
            if (!isActive()) return;
            try {
                applyOutcome(current.poll());
            } catch (Throwable ignored) {
            }
        }

        JSONObject toJson(boolean refresh) {
            if (refresh) refreshFromProbe();
            JSONObject o = new JSONObject();
            synchronized (this) {
                try {
                    o.put("id", id);
                    o.put("type", type);
                    o.put("label", label);
                    o.put("state", state);
                    o.put("running", isActive());
                    o.put("cancelling", isCancelling());
                    o.put("timing_out", isTimingOut());
                    o.put("stop_cause", stopCause == null ? ""
                            : stopCause.name().toLowerCase(java.util.Locale.ROOT));
                    o.put("cancel_requested", cancelRequested);
                    o.put("started_at", startedAt);
                    if (cancellingAt > 0) o.put("cancelling_at", cancellingAt);
                    o.put("finished_at", finishedAt);
                    o.put("timeout_ms", timeoutMs);
                    long end = finishedAt > 0 ? finishedAt : System.currentTimeMillis();
                    o.put("elapsed_ms", Math.max(0L, end - startedAt));
                    if (timeoutMs > 0 && isActive()) o.put("deadline_at", startedAt + timeoutMs);
                    if (cleanupQueuedAt > 0) o.put("cleanup_queued_at", cleanupQueuedAt);
                    if (cleanupStartedAt > 0) {
                        o.put("cleanup_started_at", cleanupStartedAt);
                        o.put("queue_wait_ms", Math.max(0L, cleanupStartedAt - cleanupQueuedAt));
                    } else if (cleanupQueuedAt > 0 && isActive()) {
                        o.put("queue_wait_ms", Math.max(0L, System.currentTimeMillis() - cleanupQueuedAt));
                    }
                    o.put("queue_warned", queueWarned);
                    if (!queueWarning.isEmpty()) o.put("queue_warning", queueWarning);
                    if (refId != null && !refId.isEmpty()) o.put("ref_id", refId);
                    if (!result.isEmpty()) o.put("result", result);
                    if (!error.isEmpty()) o.put("error", error);
                } catch (Throwable ignored) {
                }
            }
            return o;
        }
    }

    private static final Object LOCK = new Object();
    private static final Map<String, Task> TASKS = new LinkedHashMap<>();
    private static final AtomicLong SEQ = new AtomicLong();
    private static final int MAX_TASKS = 120;
    private static final int KEEP_FINISHED = 80;
    static volatile long confirmTimeoutMs = 15_000L;
    static volatile long queueWarnMs = 15_000L;
    private static final int CLEANUP_THREADS = 4;
    private static final int CLEANUP_QUEUE_CAPACITY = 32;
    private static volatile ScheduledExecutorService scheduler;
    private static volatile ThreadPoolExecutor cleanupExecutor;

    private McpTaskManager() {
    }

    public static Task start(String type, String label, long timeoutMs, CancelHandler cancelHandler) {
        return start(type, label, timeoutMs, cancelHandler, null, null);
    }

    public static Task start(String type, String label, long timeoutMs, CancelHandler cancelHandler,
                             String refId, Probe probe) {
        Task task = new Task(newTaskId(), type, label, timeoutMs, cancelHandler, refId, probe);
        synchronized (LOCK) {
            TASKS.put(task.id, task);
            pruneLocked();
        }
        if (task.timeoutMs > 0) {
            try {
                ScheduledFuture<?> future = scheduler().schedule(
                        () -> expire(task), task.timeoutMs, TimeUnit.MILLISECONDS);
                task.timeoutFuture = future;
            } catch (Throwable ignored) {
            }
        }
        return task;
    }

    /**
     * 超时调度器只做状态切换并投递清理任务，不在此线程执行可能耗时数秒的停止逻辑。
     */
    private static void expire(Task task) {
        CancelHandler handler = beginStop(task, StopCause.TIMEOUT,
                "任务超时（" + task.timeoutMs + "ms）");
        if (handler == null) return; // 已终态/已被抢先
        if (handler == NO_HANDLER) {
            markCleanupStarted(task);
            return;
        }
        submitCleanup(task, handler);
    }

    /**
     * 提交清理到有界清理池（固定并发上限）；池满时不阻塞调度线程、不丢弃清理，
     * 由调度线程延迟重试提交，任务保持 timing_out 直到清理真正完成或确认超时。
     */
    private static void submitCleanup(Task task, CancelHandler handler) {
        // 不因任务已进入终态而丢弃已排队的资源回收；invokeStopHandler 内部会保证不改写终态。
        try {
            cleanupExecutor().execute(() -> invokeStopHandler(task, handler, task.cancelReason));
        } catch (RejectedExecutionException busy) {
            try {
                scheduler().schedule(() -> submitCleanup(task, handler), 50L, TimeUnit.MILLISECONDS);
            } catch (Throwable t) {
                failCleanupSubmit(task, t);
            }
        } catch (Throwable t) {
            failCleanupSubmit(task, t);
        }
    }

    private static void failCleanupSubmit(Task task, Throwable t) {
        synchronized (task) {
            if (!task.isActive()) return;
            task.state = "failed";
            task.error = "超时清理任务提交失败: " + t;
            task.finishedAt = System.currentTimeMillis();
            task.cancelHandler = null;
            task.probe = null;
            task.cancelTimersLocked();
        }
    }

    /**
     * 执行器自检发现超时（例如 shell worker 等待进程超时）：与自动超时竞争同一入口，
     * 第一个停止请求决定原因并只执行一次清理。
     */
    static void requestTimeout(String id, String reason) {
        Task task = find(id);
        if (task == null) return;
        CancelHandler handler = beginStop(task, StopCause.TIMEOUT,
                reason == null || reason.isEmpty() ? "任务超时" : reason);
        if (handler == null) return;
        if (handler == NO_HANDLER) markCleanupStarted(task);
        else invokeStopHandler(task, handler, task.cancelReason);
    }

    /**
     * 进入停止流程（幂等/首次停止原因胜出）。返回清理钩子表示本次调用获得清理所有权；
     * 返回 null 表示任务已终态或已有更早的停止请求。
     */
    private static CancelHandler beginStop(Task task, StopCause cause, String reason) {
        CancelHandler handler;
        synchronized (task) {
            if (!"running".equals(task.state)) return null;
            task.cancelRequested = true;
            task.stopCause = cause == null ? StopCause.CANCEL : cause;
            task.state = task.stopCause == StopCause.TIMEOUT ? "timing_out" : "cancelling";
            task.cancellingAt = System.currentTimeMillis();
            task.cancelReason = reason == null ? "" : reason;
            task.cleanupQueuedAt = System.currentTimeMillis();
            handler = task.cancelHandler;
            ScheduledFuture<?> t = task.timeoutFuture;
            task.timeoutFuture = null;
            if (t != null) t.cancel(false);
            // 排队告警独立于确认期限；确认计时只在清理线程真正开始执行时启动。
            try {
                task.queueWarnFuture = scheduler().schedule(
                        () -> warnQueueTimeout(task), Math.max(1L, queueWarnMs),
                        TimeUnit.MILLISECONDS);
            } catch (Throwable ignored) {
            }
        }
        return handler == null ? NO_HANDLER : handler;
    }

    private static final CancelHandler NO_HANDLER = (cause, reason) -> false;

    /** 清理线程真正开始执行清理：取消排队告警，并从此刻开始计算 15 秒确认期限。 */
    private static void markCleanupStarted(Task task) {
        synchronized (task) {
            if (task.cleanupStartedAt > 0) return;
            task.cleanupStartedAt = System.currentTimeMillis();
            ScheduledFuture<?> q = task.queueWarnFuture;
            task.queueWarnFuture = null;
            if (q != null) q.cancel(false);
            if (!task.isActive()) return;
            try {
                task.cancelTimeoutFuture = scheduler().schedule(
                        () -> confirmExpired(task), confirmTimeoutMs, TimeUnit.MILLISECONDS);
            } catch (Throwable ignored) {
            }
        }
    }

    /** 排队超时只告警，不改变任务状态、不丢弃尚未执行的清理。 */
    private static void warnQueueTimeout(Task task) {
        synchronized (task) {
            if (!task.isActive() || task.cleanupStartedAt > 0 || task.queueWarned) return;
            task.queueWarned = true;
            task.queueWarning = "清理等待线程超过 " + queueWarnMs
                    + "ms（仍在排队，不丢弃资源回收）";
        }
    }

    private static void invokeStopHandler(Task task, CancelHandler handler, String reason) {
        markCleanupStarted(task);
        boolean confirmed = false;
        String hookError = "";
        if (handler != null && handler != NO_HANDLER) {
            try {
                confirmed = handler.cancel(task.stopCause, reason);
            } catch (Throwable t) {
                hookError = t == null ? "unknown" : String.valueOf(t);
            }
        }
        task.refreshFromProbe();
        synchronized (task) {
            if (!task.isActive()) return;
            if (!hookError.isEmpty()) {
                String what = "timing_out".equals(task.state) ? "停止超时任务失败: " : "取消失败: ";
                task.state = "failed";
                task.error = what + hookError;
                task.finishedAt = System.currentTimeMillis();
                task.cancelHandler = null;
                task.probe = null;
                task.cancelTimersLocked();
            } else if (confirmed && "cancelling".equals(task.state)) {
                task.state = "cancelled";
                if (task.error.isEmpty()) {
                    task.error = task.cancelReason.isEmpty() ? "已取消" : task.cancelReason;
                }
                task.finishedAt = System.currentTimeMillis();
                task.cancelHandler = null;
                task.probe = null;
                task.cancelTimersLocked();
            } else if (confirmed && "timing_out".equals(task.state)) {
                task.state = "timed_out";
                if (task.error.isEmpty()) {
                    task.error = task.cancelReason.isEmpty()
                            ? "任务超时（" + task.timeoutMs + "ms）" : task.cancelReason;
                }
                task.finishedAt = System.currentTimeMillis();
                task.cancelHandler = null;
                task.probe = null;
                task.cancelTimersLocked();
            }
            // confirmed=false：保持 cancelling/timing_out，等待执行器确认或确认超时。
        }
    }

    private static void confirmExpired(Task task) {
        synchronized (task) {
            if (!"cancelling".equals(task.state) && !"timing_out".equals(task.state)) return;
            if (task.cleanupStartedAt <= 0) return;
            String what = "timing_out".equals(task.state) ? "超时清理" : "取消";
            task.state = "failed";
            task.error = what + "失败：底层执行器未在 " + confirmTimeoutMs + "ms 内确认资源回收";
            task.finishedAt = System.currentTimeMillis();
            task.cancelHandler = null;
            task.probe = null;
            task.cancelTimersLocked();
        }
    }

    private static String newTaskId() {
        return "mcp-" + Long.toString(System.currentTimeMillis(), 36) + "-" + SEQ.incrementAndGet();
    }

    private static ScheduledExecutorService scheduler() {
        ScheduledExecutorService s = scheduler;
        if (s != null) return s;
        synchronized (LOCK) {
            if (scheduler == null) {
                scheduler = Executors.newSingleThreadScheduledExecutor(new ThreadFactory() {
                    @Override public Thread newThread(Runnable r) {
                        Thread t = new Thread(r, "mcp-task-timeout");
                        t.setDaemon(true);
                        return t;
                    }
                });
            }
            return scheduler;
        }
    }

    private static ThreadPoolExecutor cleanupExecutor() {
        ThreadPoolExecutor e = cleanupExecutor;
        if (e != null) return e;
        synchronized (LOCK) {
            if (cleanupExecutor == null) {
                cleanupExecutor = new ThreadPoolExecutor(
                        CLEANUP_THREADS, CLEANUP_THREADS, 30L, TimeUnit.SECONDS,
                        new ArrayBlockingQueue<>(CLEANUP_QUEUE_CAPACITY),
                        new ThreadFactory() {
                    private final AtomicLong seq = new AtomicLong();

                    @Override public Thread newThread(Runnable r) {
                        Thread t = new Thread(r, "mcp-task-cleanup-" + seq.incrementAndGet());
                        t.setDaemon(true);
                        return t;
                    }
                }, new ThreadPoolExecutor.AbortPolicy());
                cleanupExecutor.allowCoreThreadTimeOut(true);
            }
            return cleanupExecutor;
        }
    }

    private static void pruneLocked() {
        if (TASKS.size() <= MAX_TASKS) return;
        List<String> finished = new ArrayList<>();
        for (Task task : TASKS.values()) {
            if (!task.isActive()) finished.add(task.id);
        }
        int remove = Math.max(0, TASKS.size() - KEEP_FINISHED);
        for (int i = 0; i < remove && i < finished.size(); i++) {
            TASKS.remove(finished.get(i));
        }
    }

    public static Task find(String id) {
        if (id == null || id.isEmpty()) return null;
        synchronized (LOCK) {
            return TASKS.get(id);
        }
    }

    static JSONObject list(String type, String state, int limit) throws Exception {
        List<Task> copy;
        synchronized (LOCK) {
            copy = new ArrayList<>(TASKS.values());
        }
        int max = Math.max(1, Math.min(200, limit <= 0 ? 50 : limit));
        JSONArray arr = new JSONArray();
        int total = 0;
        int running = 0;
        String typeFilter = type == null ? "" : type.trim();
        String stateFilter = state == null ? "" : state.trim();
        for (int i = copy.size() - 1; i >= 0; i--) {
            Task task = copy.get(i);
            if (!typeFilter.isEmpty() && !typeFilter.equals(task.type)) continue;
            JSONObject json = task.toJson(true);
            if (!stateFilter.isEmpty() && !stateFilter.equals(json.optString("state"))) continue;
            total++;
            if (json.optBoolean("running", false)) running++;
            if (arr.length() < max) arr.put(json);
        }
        JSONObject out = new JSONObject();
        out.put("ok", true);
        out.put("count", arr.length());
        out.put("total", total);
        out.put("running", running);
        out.put("tasks", arr);
        return out;
    }

    static JSONObject status(String id) throws Exception {
        Task task = find(id);
        if (task == null) return error("任务不存在或已清理: " + id);
        JSONObject out = new JSONObject();
        out.put("ok", true);
        out.put("task", task.toJson(true));
        return out;
    }

    static JSONObject cancel(String id, String reason) throws Exception {
        return cancelWithCause(id, StopCause.CANCEL, reason);
    }

    private static JSONObject stopRejectedIfNotRunning(Task task) throws Exception {
        synchronized (task) {
            if ("cancelling".equals(task.state)) {
                JSONObject out = new JSONObject();
                out.put("ok", true);
                out.put("cancel_shared", true);
                out.put("state", task.state);
                out.put("cancelled", false);
                out.put("cancelling", true);
                out.put("timing_out", false);
                out.put("task", task.toJson(false));
                return out;
            }
            if ("timing_out".equals(task.state)) {
                JSONObject out = new JSONObject();
                out.put("ok", false);
                out.put("state", task.state);
                out.put("cancelled", false);
                out.put("cancelling", false);
                out.put("timing_out", true);
                out.put("error", "任务已进入超时清理，停止原因由首次请求确定");
                out.put("task", task.toJson(false));
                return out;
            }
            if (!task.isActive()) {
                JSONObject out = new JSONObject();
                out.put("ok", false);
                out.put("cancelled", false);
                out.put("cancelling", false);
                out.put("timing_out", false);
                out.put("state", task.state);
                out.put("error", "任务已结束，不能取消: " + task.state);
                out.put("task", task.toJson(false));
                return out;
            }
            return null;
        }
    }

    static JSONObject cancelByType(String type, String reason) throws Exception {
        return cancelByType(type, StopCause.CANCEL, reason);
    }

    static JSONObject cancelByType(String type, StopCause cause, String reason) throws Exception {
        List<Task> copy;
        synchronized (LOCK) {
            copy = new ArrayList<>(TASKS.values());
        }
        JSONArray ids = new JSONArray();
        int requested = 0;
        int cancelled = 0;
        int cancelling = 0;
        int timingOut = 0;
        for (Task task : copy) {
            if (type != null && !type.isEmpty() && !type.equals(task.type)) continue;
            JSONObject r = cause == StopCause.CANCEL ? cancel(task.id, reason)
                    : cancelWithCause(task.id, cause, reason);
            if (r.optBoolean("ok", false)) {
                requested++;
                ids.put(task.id);
                if (r.optBoolean("cancelled", false)) cancelled++;
                if (r.optBoolean("cancelling", false)) cancelling++;
                if (r.optBoolean("timing_out", false)) timingOut++;
            }
        }
        JSONObject out = new JSONObject();
        out.put("ok", true);
        out.put("requested", requested);
        out.put("cancelled", cancelled);
        out.put("cancelling", cancelling);
        out.put("timing_out", timingOut);
        out.put("task_ids", ids);
        return out;
    }

    static JSONObject cancelAll(String type, String reason) throws Exception {
        return cancelByType(type, reason);
    }

    private static JSONObject cancelWithCause(String id, StopCause cause, String reason)
            throws Exception {
        Task task = find(id);
        if (task == null) return error("任务不存在或已清理: " + id);
        task.refreshFromProbe();
        JSONObject early = stopRejectedIfNotRunning(task);
        if (early != null) return early;
        CancelHandler handler = beginStop(task, cause,
                reason == null || reason.isEmpty()
                        ? (cause == StopCause.CANCEL ? "已取消" : "已停止") : reason);
        if (handler == null) {
            // 另一个停止请求（通常是超时）已先行：共享同一轮清理，不改变停止原因。
            JSONObject rejected = stopRejectedIfNotRunning(task);
            return rejected == null ? error("任务状态已变化，请重试: " + id) : rejected;
        }
        if (handler == NO_HANDLER) markCleanupStarted(task);
        else invokeStopHandler(task, handler, task.cancelReason);
        synchronized (task) {
            JSONObject out = new JSONObject();
            out.put("ok", "cancelled".equals(task.state) || "cancelling".equals(task.state));
            out.put("state", task.state);
            out.put("cancelled", "cancelled".equals(task.state));
            out.put("cancelling", "cancelling".equals(task.state));
            out.put("timing_out", "timing_out".equals(task.state));
            if ("failed".equals(task.state)) out.put("error", task.error);
            out.put("task", task.toJson(false));
            return out;
        }
    }

    private static JSONObject error(String message) throws Exception {
        JSONObject out = new JSONObject();
        out.put("ok", false);
        out.put("error", message == null ? "" : message);
        return out;
    }
}
