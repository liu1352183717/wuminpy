package com.wumin.automation;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import com.wumin.logger.AppLog;

import org.json.JSONObject;

import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

public class WaitTaskManager {
    private static final Object LOCK = new Object();
    private static final List<WaitTask> TASKS = new ArrayList<>();
    private static final Handler mainHandler = new Handler(Looper.getMainLooper());

    // 调度参数（仅在 checkHandler 线程参与决策）。事件合并窗口避免同批刷新重复扫描；
    // 最小扫描间隔防止连续事件无限推迟查询；兜底间隔保证长时间无事件也能完成等待。
    static final long EVENT_COALESCE_MS = 40L;
    static final long MIN_SCAN_INTERVAL_MS = 120L;
    static final long FALLBACK_SCAN_MS = 400L;

    // 专门用于 UI 检索的后台线程，避免阻塞主线程。
    private static final Handler checkHandler;
    static {
        HandlerThread thread = new HandlerThread("UiCheckThread");
        thread.start();
        checkHandler = new Handler(thread.getLooper());
    }

    // 调度决策状态只在 checkHandler 线程读写；dirty 额外允许事件线程置 true（volatile），
    // 保证扫描期间到达的变化也能在扫描结束后被看到并续排下一次扫描。
    private static boolean scanScheduled = false;
    private static long scheduledAt = -1L;
    private static long lastScanStart = -1L;
    private static volatile boolean dirty = false;

    // 主线程/调用线程只用原子标记合并投递，避免高频事件创建并堆积大量 runnable。
    private static final AtomicBoolean eventPostPending = new AtomicBoolean(false);
    private static final AtomicBoolean startPostPending = new AtomicBoolean(false);

    public static class WaitTask {
        final JSONObject query;
        final NodeMatcher.PreparedQuery preparedQuery;
        final PrintWriter socketWriter;
        Runnable timeoutRunnable;
        boolean settled = false;

        WaitTask(JSONObject query, PrintWriter writer) {
            this.query = query;
            this.preparedQuery = NodeMatcher.prepare(query);
            this.socketWriter = writer;
        }
    }

    // 由 IPC 子线程调用。每个等待拥有独立任务，互不覆盖。
    public static void startWaitTask(JSONObject query, int timeoutMs, PrintWriter writer) {
        AccessibilityBridge service = AccessibilityBridges.current();
        if (service == null) {
            writeLine(writer, errorResponse("无障碍服务未运行"));
            return;
        }

        NodeCacheManager.onWaitCall();
        WaitTask task = new WaitTask(query, writer);
        task.timeoutRunnable = () -> {
            if (!removeTask(task)) return;
            writeLine(task.socketWriter, statusResponse("timeout"));
        };
        synchronized (LOCK) {
            TASKS.add(task);
        }
        mainHandler.postDelayed(task.timeoutRunnable, Math.max(1, timeoutMs));
        // 新任务立即触发一次扫描；同一批启动请求合并为一个轻量 startTrigger。
        if (startPostPending.compareAndSet(false, true)) {
            checkHandler.post(startTriggerRunnable);
        }
    }

    // 由无障碍主线程调用。去掉 synchronized 快路径，只在读取任务列表时加锁。
    public static void onScreenChanged() {
        synchronized (LOCK) {
            if (TASKS.isEmpty()) return;
        }
        // 扫描期间到达的事件也要立即可见，扫描结束据此安排下一次。
        dirty = true;
        // 主线程只负责合并投递轻量 trigger；真正的限频/排期决策在 checkHandler 线程完成。
        if (eventPostPending.compareAndSet(false, true)) {
            checkHandler.post(eventTriggerRunnable);
        }
    }

    /** 服务断开时结束全部等待，避免 Python 端一直等不到响应。 */
    public static void cancelAll(String reason) {
        List<WaitTask> snapshot;
        synchronized (LOCK) {
            snapshot = new ArrayList<>(TASKS);
        }
        for (WaitTask task : snapshot) {
            if (!removeTask(task)) continue;
            writeLine(task.socketWriter, errorResponse(reason));
        }
    }

    private static boolean removeTask(WaitTask task) {
        boolean tasksEmpty;
        synchronized (LOCK) {
            if (task.settled) return false;
            task.settled = true;
            TASKS.remove(task);
            tasksEmpty = TASKS.isEmpty();
        }
        if (task.timeoutRunnable != null) {
            mainHandler.removeCallbacks(task.timeoutRunnable);
        }
        if (tasksEmpty) {
            // 任务清空后立即撤销待执行的扫描回调，避免空转与残留定时回调。
            checkHandler.post(stopTriggerRunnable);
        }
        return true;
    }

    // 新任务触发器：立即扫描，并取代更晚的延迟/兜底回调。
    private static final Runnable startTriggerRunnable = () -> {
        startPostPending.set(false);
        if (!hasPendingTasks()) {
            dirty = false;
            cancelScheduledScan();
            return;
        }
        dirty = true;
        scheduleScanAt(SystemClock.uptimeMillis());
    };

    // 事件触发器：标记有变化，并按合并窗口/最小间隔/最长间隔安排下一次扫描。
    private static final Runnable eventTriggerRunnable = () -> {
        eventPostPending.set(false);
        if (!hasPendingTasks()) {
            dirty = false;
            cancelScheduledScan();
            return;
        }
        dirty = true;
        long now = SystemClock.uptimeMillis();
        scheduleScanAt(computeEventScanTarget(now, lastScanStart));
    };

    // 任务清空后的停止触发器：撤销所有待执行扫描并复位调度状态。
    private static final Runnable stopTriggerRunnable = () -> {
        if (hasPendingTasks()) return;
        dirty = false;
        cancelScheduledScan();
    };

    private static boolean hasPendingTasks() {
        synchronized (LOCK) {
            return !TASKS.isEmpty();
        }
    }

    /** active_waits gauge：当前未结算等待任务数（在 LOCK 内读取）。 */
    public static int activeWaitCount() {
        synchronized (LOCK) {
            return TASKS.size();
        }
    }

    // 以下调度方法只在 checkHandler 线程调用：同一时刻最多保留一个待执行 checkRunnable。
    private static void scheduleScanAt(long targetUptime) {
        if (scanScheduled && scheduledAt >= 0 && scheduledAt <= targetUptime) {
            return;
        }
        checkHandler.removeCallbacks(checkRunnable);
        long delay = Math.max(0L, targetUptime - SystemClock.uptimeMillis());
        checkHandler.postDelayed(checkRunnable, delay);
        scanScheduled = true;
        scheduledAt = targetUptime;
    }

    private static void cancelScheduledScan() {
        checkHandler.removeCallbacks(checkRunnable);
        scanScheduled = false;
        scheduledAt = -1L;
    }

    // 一轮扫描结束后的续排：dirty 则按最小间隔尽快再扫，否则按兜底间隔继续检查。
    private static void scheduleNextScan() {
        if (!hasPendingTasks()) {
            dirty = false;
            cancelScheduledScan();
            return;
        }
        scheduleScanAt(computeFollowUpTarget(SystemClock.uptimeMillis(), lastScanStart, dirty));
    }

    // 事件驱动扫描的目标时间：至少等合并窗口，连续事件下受最小扫描间隔与最长间隔约束。
    static long computeEventScanTarget(long now, long lastScanStart) {
        long minTarget = now + EVENT_COALESCE_MS;
        if (lastScanStart < 0L) return minTarget;
        long target = Math.max(minTarget, lastScanStart + MIN_SCAN_INTERVAL_MS);
        long maxTarget = lastScanStart + FALLBACK_SCAN_MS;
        if (target > maxTarget) target = maxTarget;
        if (target < minTarget) target = minTarget;
        return target;
    }

    // 扫描结束后的目标时间：dirty 时按最小间隔再扫，否则按无事件兜底间隔。
    static long computeFollowUpTarget(long now, long lastScanStart, boolean dirty) {
        long minTarget = now + EVENT_COALESCE_MS;
        if (lastScanStart < 0L) return minTarget;
        if (dirty) {
            return Math.max(minTarget, lastScanStart + MIN_SCAN_INTERVAL_MS);
        }
        return Math.max(minTarget, lastScanStart + FALLBACK_SCAN_MS);
    }

    // 后台执行的搜寻任务
    private static final Runnable checkRunnable = () -> {
        scanScheduled = false;
        scheduledAt = -1L;
        List<WaitTask> snapshot;
        synchronized (LOCK) {
            snapshot = new ArrayList<>(TASKS);
        }
        if (snapshot.isEmpty()) {
            dirty = false;
            return;
        }
        List<WaitTask> pending = new ArrayList<>(snapshot.size());
        for (int i = 0, size = snapshot.size(); i < size; i++) {
            WaitTask task = snapshot.get(i);
            if (!task.settled) pending.add(task);
        }
        if (pending.isEmpty()) {
            dirty = false;
            return;
        }
        // 本轮扫描开始前累计的变化/新任务由本轮快照覆盖；扫描期间到达的事件会重新置 dirty。
        dirty = false;
        lastScanStart = SystemClock.uptimeMillis();
        long scanEpoch = NodeCacheManager.currentEpoch();
        try {
            AccessibilityBridge service = AccessibilityBridges.current();
            if (service != null) {
                // 同一轮扫描只获取一次窗口与根节点，多个等待任务共享这份快照；
                // 单任务走原有路径（命中子节点在遍历结束后移交缓存）；>=2 个未结算任务合并为一次 DFS，
                // 每个查询首次命中用 cacheNode 副本输出，不做节点所有权移交。
                List<AccessibilityWindowInfo> windows = null;
                List<AccessibilityNodeInfo> roots = new ArrayList<>();
                try {
                    windows = service.getWindows();
                    if (windows != null) {
                        for (int i = windows.size() - 1; i >= 0; i--) {
                            AccessibilityWindowInfo window = windows.get(i);
                            if (window == null
                                    || window.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) {
                                continue;
                            }
                            AccessibilityNodeInfo root = null;
                            try {
                                root = window.getRoot();
                            } catch (Exception e) {
                                AppLog.w("WaitTaskManager", "wait window root failed", e);
                            }
                            if (root != null) roots.add(root);
                        }
                    }
                    int pendingCount = pending.size();
                    if (pendingCount == 1) {
                        WaitTask task = pending.get(0);
                        if (!task.settled) {
                            String nodeJson = findFirstNodeJson(roots, task.preparedQuery, scanEpoch);
                            if (NodeCacheManager.currentEpoch() != scanEpoch) {
                                // 扫描期间 clearCache：本轮结果可能含死 id，丢弃并尽快重扫。
                                dirty = true;
                            } else {
                                deliverWaitResult(task, nodeJson);
                            }
                        }
                    } else {
                        // 合并遍历一次处理 pendingCount 个任务，额外任务数为 pendingCount - 1。
                        NodeCacheManager.onMergedWait(pendingCount - 1);
                        NodeMatcher.PreparedQuery[] queries = new NodeMatcher.PreparedQuery[pendingCount];
                        for (int i = 0; i < pendingCount; i++) {
                            queries[i] = pending.get(i).preparedQuery;
                        }
                        String[] nodeJsons = NodeMatcher.findFirstForQueriesRaw(roots, queries,
                                scanEpoch);
                        if (NodeCacheManager.currentEpoch() != scanEpoch) {
                            // 扫描期间 clearCache：丢弃本轮所有结果，不交付/不结算，尽快重扫。
                            dirty = true;
                        } else {
                            for (int i = 0; i < pendingCount; i++) {
                                WaitTask task = pending.get(i);
                                if (task.settled) continue;
                                String nodeJson = nodeJsons != null && i < nodeJsons.length
                                        ? nodeJsons[i] : null;
                                deliverWaitResult(task, nodeJson);
                            }
                        }
                    }
                } catch (Exception e) {
                    AppLog.w("WaitTaskManager", "wait_for_query traversal failed", e);
                } finally {
                    for (AccessibilityNodeInfo root : roots) {
                        AccessibilityNodes.recycle(root);
                    }
                    AccessibilityNodes.recycleWindows(windows);
                }
            }
        } finally {
            scheduleNextScan();
        }
    };

    private static String findFirstNodeJson(List<AccessibilityNodeInfo> roots,
                                            NodeMatcher.PreparedQuery prepared) {
        return findFirstNodeJson(roots, prepared, -1L);
    }

    private static String findFirstNodeJson(List<AccessibilityNodeInfo> roots,
                                            NodeMatcher.PreparedQuery prepared,
                                            long observedEpoch) {
        try {
            for (AccessibilityNodeInfo root : roots) {
                StringBuilder nodeJson = new StringBuilder(256);
                if (NodeMatcher.findNodesPreparedRaw(root, prepared, 1, nodeJson, 0, true,
                        new int[]{0}, null, observedEpoch) > 0) {
                    return nodeJson.toString();
                }
            }
        } catch (Exception e) {
            AppLog.w("WaitTaskManager", "wait_for_query traversal failed", e);
        }
        return null;
    }

    // removeTask 成功（未超时/取消/被其他路径结算）后才写回节点响应，保持原有竞态语义。
    private static void deliverWaitResult(WaitTask task, String nodeJson) {
        if (nodeJson == null) return;
        if (!removeTask(task)) return;
        try {
            writeLine(task.socketWriter, "{\"status\":\"ok\",\"node\":" + nodeJson + "}");
        } catch (Exception ignored) {
        }
    }

    private static JSONObject statusResponse(String status) {
        try {
            JSONObject response = new JSONObject();
            response.put("status", status);
            return response;
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static JSONObject errorResponse(String message) {
        try {
            JSONObject response = new JSONObject();
            response.put("status", "error");
            response.put("msg", message);
            return response;
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    private static void writeLine(PrintWriter writer, JSONObject response) {
        if (writer == null) return;
        try {
            writer.println(response.toString());
            writer.flush();
        } catch (Exception ignored) {
        }
    }

    private static void writeLine(PrintWriter writer, String line) {
        if (writer == null) return;
        try {
            writer.println(line);
            writer.flush();
        } catch (Exception ignored) {
        }
    }
}
