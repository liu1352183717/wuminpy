package com.wumin.automation;

import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.wumin.logger.AppLog;

import org.json.JSONObject;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;

public class NodeCacheManager {
    // 有界节点储物柜。缓存拥有这些节点副本，调用方只使用自己的原始节点。
    // 4096：配合 snapshot 模式（一次性查询不写缓存），大页面刚遍历完、结果发送前，
    // 早期节点更不容易被 LRU 淘汰；仍保持有界，避免无限占用节点池。
    private static final int MAX_CACHED_NODES = 4096;
    private static final Object LOCK = new Object();

    // 动作结果协议中的 reason / method 常量。
    public static final String REASON_OK = "OK";
    public static final String REASON_NODE_EXPIRED = "NODE_EXPIRED";
    public static final String REASON_NODE_NOT_FOUND = "NODE_NOT_FOUND";
    public static final String REASON_NOT_CLICKABLE = "NOT_CLICKABLE";
    public static final String REASON_NOT_VISIBLE = "NOT_VISIBLE";
    public static final String REASON_ACTION_FAILED = "ACTION_FAILED";
    public static final String REASON_GESTURE_FAILED = "GESTURE_FAILED";
    public static final String METHOD_ACCESSIBILITY = "accessibility";
    public static final String METHOD_PARENT = "parent";
    public static final String METHOD_GESTURE = "gesture";
    public static final String METHOD_NONE = "none";

    // 锁内只做 map 读写与摘除；淘汰节点的 JNI 回收统一在锁外进行。
    private static Map<String, AccessibilityNodeInfo> nodeMap = newNodeMap();

    // 进程内单调递增的节点代号生成器，cacheNode 与 generateNodeId 共用，进程内不复用。
    private static final AtomicLong NEXT_NODE_ID = new AtomicLong();

    // 清洗代际：clearCache 换出 map 时在同一 LOCK 内递增。
    // 遍历开始前捕获代际，写入缓存时在 LOCK 内校验；代际已变说明期间发生过 clearCache，
    // 旧窗口遍历得到的节点不再插入新 map（由调用方回收），避免旧节点进入新窗口缓存。
    private static long cacheEpoch = 0L;

    // 后台单线程回收器：clearCache 把整批旧节点交给它异步回收，避免阻塞无障碍主线程。
    // 队列有界（批次数与待回收节点总数双重上限）；入队失败/超限时由 clearCache 同步兜底回收，
    // 保证节点不丢、不重复回收，且 clearCache 的 map 立即失效语义不变。
    static final int MAX_PENDING_RECYCLE_BATCHES = 32;
    static final int MAX_PENDING_RECYCLE_NODES = 8192;
    private static final LinkedBlockingQueue<List<AccessibilityNodeInfo>> RECYCLE_QUEUE =
            new LinkedBlockingQueue<>(MAX_PENDING_RECYCLE_BATCHES);
    private static final Object RECYCLE_ENQUEUE_LOCK = new Object();
    private static final AtomicInteger PENDING_RECYCLE_NODES = new AtomicInteger();
    private static final Object RECYCLE_START_LOCK = new Object();
    private static volatile Thread recycleThread;
    // ================= 诊断统计（get_stats） =================
    // 累计计数器全部 AtomicLong；gauge（cache_size/active_waits）实时读取，不参与 reset。
    private static final AtomicLong NODES_VISITED = new AtomicLong();
    private static final AtomicLong NODES_RETURNED = new AtomicLong();
    private static final AtomicLong CACHE_EVICTIONS = new AtomicLong();
    private static final AtomicLong EXPIRED_NODES = new AtomicLong();
    private static final AtomicLong MERGED_WAITS = new AtomicLong();
    private static final AtomicLong GESTURE_FALLBACKS = new AtomicLong();
    private static final AtomicLong FIND_CALLS = new AtomicLong();
    private static final AtomicLong WAIT_CALLS = new AtomicLong();

    public static void onNodeVisited() {
        NODES_VISITED.incrementAndGet();
    }

    public static void onNodeReturned() {
        NODES_RETURNED.incrementAndGet();
    }

    /** 合并遍历一次处理的额外等待任务数（pendingCount - 1）。 */
    public static void onMergedWait(int extraTasks) {
        if (extraTasks > 0) MERGED_WAITS.addAndGet(extraTasks);
    }

    public static void onGestureFallback() {
        GESTURE_FALLBACKS.incrementAndGet();
    }

    public static void onFindCall() {
        FIND_CALLS.incrementAndGet();
    }

    public static void onWaitCall() {
        WAIT_CALLS.incrementAndGet();
    }

    // 仅 LRU 溢出淘汰（含移交失败/回滚路径中已摘除的节点）计入 cache_evictions；
    // releaseNode / clearCache 主动释放的节点不计入淘汰。
    private static void recordEvictions(int count) {
        if (count > 0) CACHE_EVICTIONS.addAndGet(count);
    }

    private static void recordExpiredNode() {
        EXPIRED_NODES.incrementAndGet();
    }

    private static long takeStat(AtomicLong counter, boolean reset) {
        return reset ? counter.getAndSet(0L) : counter.get();
    }

    /**
     * 生成 get_stats 使用的 stats 对象。reset=true 时每个累计计数器用 getAndSet(0) 原子地
     * “取快照并清零”；cache_size / active_waits 是 gauge，始终返回当前值、不受 reset 影响
     * （activeWaits 由调用方在 WaitTaskManager 的锁内读取）。
     */
    public static JSONObject statsSnapshot(boolean reset, int activeWaits) {
        int cacheSize;
        synchronized (LOCK) {
            cacheSize = nodeMap.size();
        }
        long nodesVisited = takeStat(NODES_VISITED, reset);
        long nodesReturned = takeStat(NODES_RETURNED, reset);
        long cacheEvictions = takeStat(CACHE_EVICTIONS, reset);
        long expiredNodes = takeStat(EXPIRED_NODES, reset);
        long mergedWaits = takeStat(MERGED_WAITS, reset);
        long gestureFallbacks = takeStat(GESTURE_FALLBACKS, reset);
        long findCalls = takeStat(FIND_CALLS, reset);
        long waitCalls = takeStat(WAIT_CALLS, reset);
        JSONObject stats = new JSONObject();
        try {
            stats.put("nodes_visited", nodesVisited);
            stats.put("nodes_returned", nodesReturned);
            stats.put("cache_size", cacheSize);
            stats.put("cache_evictions", cacheEvictions);
            stats.put("expired_nodes", expiredNodes);
            stats.put("active_waits", activeWaits);
            stats.put("merged_waits", mergedWaits);
            stats.put("gesture_fallbacks", gestureFallbacks);
            stats.put("find_calls", findCalls);
            stats.put("wait_calls", waitCalls);
        } catch (Exception ignored) {
        }
        return stats;
    }

    /** Runs an action while the cached node stays owned by the cache and cannot be recycled underneath it. */
    public interface NodeAction<T> {
        T run(AccessibilityNodeInfo node);
    }

    /** 节点点击/长按的结果；fallbackAllowed 仅在调用方请求兜底且节点校验通过时为 true。 */
    public static final class ActionResult {
        public final boolean ok;
        public final String reason;
        public final String method;
        public final boolean fallbackAllowed;
        public final int x;
        public final int y;

        private ActionResult(boolean ok, String reason, String method,
                boolean fallbackAllowed, int x, int y) {
            this.ok = ok;
            this.reason = reason;
            this.method = method;
            this.fallbackAllowed = fallbackAllowed;
            this.x = x;
            this.y = y;
        }

        static ActionResult success(String method) {
            return new ActionResult(true, REASON_OK, method, false, 0, 0);
        }

        static ActionResult failure(String reason, String method) {
            return new ActionResult(false, reason, method, false, 0, 0);
        }

        static ActionResult fallback(String reason, int x, int y) {
            return new ActionResult(false, reason, METHOD_NONE, true, x, y);
        }
    }

    /** refresh_node / is_node_valid 的共享结果。 */
    public static final class NodeInfoResult {
        public final boolean ok;
        public final String reason;
        public final String nodeJson;

        private NodeInfoResult(boolean ok, String reason, String nodeJson) {
            this.ok = ok;
            this.reason = reason;
            this.nodeJson = nodeJson;
        }
    }

    private static Map<String, AccessibilityNodeInfo> newNodeMap() {
        // accessOrder=true 保持按访问顺序的 LRU；容量上限由 evictOverflowLocked 在锁内显式摘除保证，
        // 这样被淘汰的节点能在锁外回收，而不是在 removeEldestEntry 回调里持锁做 JNI 回收。
        return new LinkedHashMap<String, AccessibilityNodeInfo>(128, 0.75f, true);
    }

    private static String nextNodeId() {
        return "n" + NEXT_NODE_ID.incrementAndGet();
    }

    /** 当前清洗代际；遍历开始前捕获，写入缓存时传给带 epoch 的 cacheNode / cacheAdoptedNode。 */
    public static long currentEpoch() {
        synchronized (LOCK) {
            return cacheEpoch;
        }
    }

    // 调用方需持有 LOCK。只摘除、不回收，被摘除的节点由调用方在锁外回收。
    private static void evictOverflowLocked(List<AccessibilityNodeInfo> evicted) {
        while (nodeMap.size() > MAX_CACHED_NODES) {
            Iterator<Map.Entry<String, AccessibilityNodeInfo>> iterator =
                    nodeMap.entrySet().iterator();
            if (!iterator.hasNext()) return;
            Map.Entry<String, AccessibilityNodeInfo> eldest = iterator.next();
            iterator.remove();
            evicted.add(eldest.getValue());
        }
    }

    // 存入节点副本并返回唯一代号；调用方仍负责回收传入的原始节点。
    public static String cacheNode(AccessibilityNodeInfo node) {
        return cacheNodeInternal(node, false, 0L);
    }

    // 按捕获的代际存入节点副本；若期间发生过 clearCache（epoch 不匹配）则不插入、回收副本并返回 null。
    public static String cacheNode(AccessibilityNodeInfo node, long observedEpoch) {
        return cacheNodeInternal(node, true, observedEpoch);
    }

    private static String cacheNodeInternal(AccessibilityNodeInfo node, boolean checkEpoch,
                                            long observedEpoch) {
        if (node == null) return null;
        AccessibilityNodeInfo copy;
        try {
            copy = AccessibilityNodeInfo.obtain(node);
        } catch (Exception e) {
            return null;
        }
        if (copy == null) return null;
        String nodeId = null;
        List<AccessibilityNodeInfo> evicted = null;
        synchronized (LOCK) {
            if (!checkEpoch || observedEpoch == cacheEpoch) {
                nodeId = nextNodeId();
                nodeMap.put(nodeId, copy);
                if (nodeMap.size() > MAX_CACHED_NODES) {
                    evicted = new ArrayList<>(4);
                    evictOverflowLocked(evicted);
                }
            }
        }
        if (nodeId == null) {
            // 代际不匹配：副本从未入表，也不交给缓存/clearCache 回收器，立即回收。
            try {
                AccessibilityNodes.recycle(copy);
            } catch (Throwable ignored) {
            }
            return null;
        }
        if (evicted != null) {
            recordEvictions(evicted.size());
            for (int i = 0, size = evicted.size(); i < size; i++) {
                AccessibilityNodes.recycle(evicted.get(i));
            }
        }
        return nodeId;
    }

    // 预先为即将移交所有权的节点申请唯一代号（不立即入缓存；真正入缓存由 cacheAdoptedNode 完成）。
    public static String reserveNodeId() {
        return nextNodeId();
    }

    /**
     * 判断代号是否为本进程曾签发过的格式："n" + 十进制数字，数值范围 1..NEXT_NODE_ID。
     * 用于区分缺失代号是曾经签发后被淘汰/清理/释放（NODE_EXPIRED）还是格式非法/未知（NODE_NOT_FOUND）。
     */
    public static boolean isIssuedNodeId(String nodeId) {
        if (nodeId == null || nodeId.length() < 2 || nodeId.charAt(0) != 'n') return false;
        long value = 0;
        for (int i = 1, length = nodeId.length(); i < length; i++) {
            char c = nodeId.charAt(i);
            if (c < '0' || c > '9') return false;
            int digit = c - '0';
            if (value > (Long.MAX_VALUE - digit) / 10) return false;
            value = value * 10 + digit;
        }
        long maxIssued = NEXT_NODE_ID.get();
        return value >= 1 && value <= maxIssued;
    }

    /** 显式释放节点：锁内移除，锁外 recycle；只有确实存在条目才返回 true。 */
    public static boolean releaseNode(String nodeId) {
        if (nodeId == null) return false;
        AccessibilityNodeInfo removed;
        synchronized (LOCK) {
            removed = nodeMap.remove(nodeId);
        }
        if (removed == null) return false;
        AccessibilityNodes.recycle(removed);
        return true;
    }

    /**
     * 接管节点所有权并直接存入缓存（不 obtain 复制）。
     * 成功返回 true：节点归缓存所有，直到 LRU 淘汰或 clearCache 才回收。
     * 失败返回 false：不回收也不持有传入节点，由调用方负责回收。
     */
    public static boolean cacheAdoptedNode(String nodeId, AccessibilityNodeInfo node) {
        return cacheAdoptedNodeInternal(nodeId, node, false, 0L);
    }

    // 按捕获的代际移交节点所有权：epoch 不匹配返回 false，不插入、不持有节点，调用方负责回收。
    public static boolean cacheAdoptedNode(String nodeId, AccessibilityNodeInfo node, long observedEpoch) {
        return cacheAdoptedNodeInternal(nodeId, node, true, observedEpoch);
    }

    private static boolean cacheAdoptedNodeInternal(String nodeId, AccessibilityNodeInfo node,
                                                    boolean checkEpoch, long observedEpoch) {
        if (nodeId == null || node == null) return false;
        List<AccessibilityNodeInfo> evicted = null;
        boolean stored = false;
        synchronized (LOCK) {
            if (checkEpoch && observedEpoch != cacheEpoch) return false;
            try {
                if (nodeMap.containsKey(nodeId)) return false;
                nodeMap.put(nodeId, node);
                stored = true;
                if (nodeMap.size() > MAX_CACHED_NODES) {
                    evicted = new ArrayList<>(4);
                    evictOverflowLocked(evicted);
                }
            } catch (Throwable t) {
                // 回滚与插入处于同一持锁区间，期间 clearCache 无法换出旧 map；
                // 返回 false 时节点一定不在 nodeMap 中，也不会被 clearCache 回收器接管。
                boolean rolledBack = rollbackAdoptedLocked(nodeId, node);
                stored = stored && !rolledBack;
            }
        }
        // 被摘除的淘汰节点统一在锁外回收；失败路径中已摘除的节点同样回收，且只回收一次。
        if (evicted != null) {
            recordEvictions(evicted.size());
            for (int i = 0, size = evicted.size(); i < size; i++) {
                try {
                    AccessibilityNodes.recycle(evicted.get(i));
                } catch (Throwable ignored) {
                }
            }
        }
        return stored;
    }

    // 调用方需持有 LOCK。返回 true 表示已确认该节点不在 nodeMap 中（回滚成功或本就未插入）。
    private static boolean rollbackAdoptedLocked(String nodeId, AccessibilityNodeInfo node) {
        try {
            if (nodeMap.get(nodeId) == node) {
                nodeMap.remove(nodeId);
            }
            return true;
        } catch (Throwable ignored) {
            // 极端情况下无法确认回滚：按“缓存仍持有”保守处理，避免调用方重复回收同一句柄。
            return false;
        }
    }

    // 仅生成唯一 ID 但不缓存节点（用于一次性导出，如 VS Code UI 树）
    public static String generateNodeId() {
        return nextNodeId();
    }

    /**
     * Operates on a copy made under the cache lock, then runs the action outside the lock.
     * Cache eviction or a window-state clear cannot invalidate the in-flight operation.
     */
    public static <T> T withNode(String nodeId, NodeAction<T> action, T fallback) {
        if (nodeId == null || action == null) return fallback;
        AccessibilityNodeInfo copy;
        synchronized (LOCK) {
            AccessibilityNodeInfo node = nodeMap.get(nodeId);
            if (node == null) return fallback;
            try {
                copy = AccessibilityNodeInfo.obtain(node);
            } catch (Exception e) {
                copy = null;
            }
        }
        if (copy == null) return fallback;
        try {
            T result = action.run(copy);
            return result != null ? result : fallback;
        } catch (Exception e) {
            AppLog.w("NodeCacheManager", "node action failed", e);
            return fallback;
        } finally {
            AccessibilityNodes.recycle(copy);
        }
    }

    /**
     * 与 {@link #withNode} 相同的副本执行语义，但通过 failureReasonOut[0] 区分失败原因：
     * 节点缺失/已过期 -> NODE_EXPIRED 或 NODE_NOT_FOUND；obtain 副本失败或 action 抛 Exception ->
     * ACTION_FAILED（不误报过期）；成功 -> REASON_OK（结果为空时返回 fallback）。
     * 传入节点副本始终在锁外回收，原 withNode 语义保持不变。
     */
    public static <T> T withNodeChecked(String nodeId, NodeAction<T> action, T fallback,
                                        String[] failureReasonOut) {
        setFailureReason(failureReasonOut, null);
        if (action == null) {
            setFailureReason(failureReasonOut, REASON_ACTION_FAILED);
            return fallback;
        }
        AccessibilityNodeInfo copy;
        synchronized (LOCK) {
            AccessibilityNodeInfo node = nodeId != null ? nodeMap.get(nodeId) : null;
            if (node == null) {
                setFailureReason(failureReasonOut,
                        isIssuedNodeId(nodeId) ? REASON_NODE_EXPIRED : REASON_NODE_NOT_FOUND);
                return fallback;
            }
            try {
                copy = AccessibilityNodeInfo.obtain(node);
            } catch (Exception e) {
                copy = null;
            }
        }
        if (copy == null) {
            // 节点存在但取副本失败属于操作失败，不能误报 NODE_EXPIRED。
            setFailureReason(failureReasonOut, REASON_ACTION_FAILED);
            return fallback;
        }
        try {
            T result = action.run(copy);
            setFailureReason(failureReasonOut, REASON_OK);
            return result != null ? result : fallback;
        } catch (Exception e) {
            AppLog.w("NodeCacheManager", "node action failed", e);
            setFailureReason(failureReasonOut, REASON_ACTION_FAILED);
            return fallback;
        } finally {
            AccessibilityNodes.recycle(copy);
        }
    }

    private static void setFailureReason(String[] out, String reason) {
        if (out != null && out.length > 0) out[0] = reason;
    }

    /**
     * 安全点击：校验节点仍有效/可见/同活动窗口后才允许 accessibility、parent 或显式 fallback 手势。
     * 过期、不存在、不可见的节点绝不返回可兜底坐标。
     */
    public static ActionResult clickById(String nodeId, AccessibilityBridge service, boolean allowFallback) {
        return performNodeAction(nodeId, service, allowFallback, false);
    }

    /** 安全长按：语义与 clickById 相同，动作换成 ACTION_LONG_CLICK 与 isLongClickable。 */
    public static ActionResult longClickById(String nodeId, AccessibilityBridge service, boolean allowFallback) {
        return performNodeAction(nodeId, service, allowFallback, true);
    }

    private static ActionResult performNodeAction(String nodeId, AccessibilityBridge service,
            boolean allowFallback, boolean longClick) {
        ActionResult result = withNode(nodeId, copy ->
                evaluateAndAct(copy, service, allowFallback, longClick), null);
        if (result != null) {
            if (REASON_NODE_EXPIRED.equals(result.reason)) recordExpiredNode();
            return result;
        }
        String reason = isIssuedNodeId(nodeId) ? REASON_NODE_EXPIRED : REASON_NODE_NOT_FOUND;
        if (REASON_NODE_EXPIRED.equals(reason)) recordExpiredNode();
        return ActionResult.failure(reason, METHOD_NONE);
    }

    private static ActionResult evaluateAndAct(AccessibilityNodeInfo copy, AccessibilityBridge service,
            boolean allowFallback, boolean longClick) {
        // 1) 副本仍可 refresh，否则节点已过期（禁止任何回退）。
        boolean refreshed;
        try {
            refreshed = copy.refresh();
        } catch (Exception e) {
            refreshed = false;
        }
        if (!refreshed) {
            return ActionResult.failure(REASON_NODE_EXPIRED, METHOD_NONE);
        }

        // 2) 可见且 bounds 非空。
        Rect bounds = new Rect();
        try {
            if (!copy.isVisibleToUser()) {
                return ActionResult.failure(REASON_NOT_VISIBLE, METHOD_NONE);
            }
            copy.getBoundsInScreen(bounds);
        } catch (Exception e) {
            return ActionResult.failure(REASON_NODE_EXPIRED, METHOD_NONE);
        }
        if (bounds.isEmpty()) {
            return ActionResult.failure(REASON_NOT_VISIBLE, METHOD_NONE);
        }

        // 3) 必须是当前活动窗口内的节点；取不到活动窗口也视为过期。
        int nodeWindowId;
        try {
            nodeWindowId = copy.getWindowId();
        } catch (Exception e) {
            return ActionResult.failure(REASON_NODE_EXPIRED, METHOD_NONE);
        }
        if (service == null) {
            return ActionResult.failure(REASON_NODE_EXPIRED, METHOD_NONE);
        }
        AccessibilityNodeInfo activeRoot = null;
        int activeWindowId;
        try {
            activeRoot = service.getRootInActiveWindow();
            if (activeRoot == null) {
                return ActionResult.failure(REASON_NODE_EXPIRED, METHOD_NONE);
            }
            activeWindowId = activeRoot.getWindowId();
        } catch (Exception e) {
            return ActionResult.failure(REASON_NODE_EXPIRED, METHOD_NONE);
        } finally {
            AccessibilityNodes.recycle(activeRoot);
        }
        if (activeWindowId < 0 || nodeWindowId != activeWindowId) {
            return ActionResult.failure(REASON_NODE_EXPIRED, METHOD_NONE);
        }

        // 4) 真实屏幕坐标中心（不做 SCALE 缩放）与屏幕范围校验：只影响坐标兜底资格。
        int centerX = (bounds.left + bounds.right) / 2;
        int centerY = (bounds.top + bounds.bottom) / 2;
        boolean canFallback = allowFallback && isCenterOnScreen(service, centerX, centerY);
        int action = longClick ? AccessibilityNodeInfo.ACTION_LONG_CLICK
                : AccessibilityNodeInfo.ACTION_CLICK;

        // 5) 节点自身可操作 → accessibility；否则尝试可操作父节点 → parent。
        boolean selfActionable;
        try {
            selfActionable = longClick ? copy.isLongClickable() : copy.isClickable();
        } catch (Exception e) {
            selfActionable = false;
        }
        if (selfActionable) {
            if (performActionSafely(copy, action)) {
                return ActionResult.success(METHOD_ACCESSIBILITY);
            }
            return actionFailure(REASON_ACTION_FAILED, canFallback, centerX, centerY);
        }

        AccessibilityNodeInfo parent = null;
        try {
            parent = copy.getParent();
            if (parent != null) {
                boolean parentActionable;
                try {
                    parentActionable = longClick ? parent.isLongClickable() : parent.isClickable();
                } catch (Exception e) {
                    parentActionable = false;
                }
                if (parentActionable) {
                    if (performActionSafely(parent, action)) {
                        return ActionResult.success(METHOD_PARENT);
                    }
                    return actionFailure(REASON_ACTION_FAILED, canFallback, centerX, centerY);
                }
            }
        } catch (Exception ignored) {
            // 取父节点失败按不可点击处理。
        } finally {
            AccessibilityNodes.recycle(parent);
        }
        return actionFailure(REASON_NOT_CLICKABLE, canFallback, centerX, centerY);
    }

    private static ActionResult actionFailure(String reason, boolean canFallback, int x, int y) {
        if (canFallback) {
            return ActionResult.fallback(reason, x, y);
        }
        return ActionResult.failure(reason, METHOD_NONE);
    }

    private static boolean performActionSafely(AccessibilityNodeInfo node, int action) {
        try {
            return node.performAction(action);
        } catch (Exception e) {
            return false;
        }
    }

    private static boolean isCenterOnScreen(AccessibilityBridge service, int x, int y) {
        int width = 0;
        int height = 0;
        try {
            android.util.DisplayMetrics metrics = null;
            android.content.Context context = service != null ? service.context() : null;
            if (context != null) {
                android.content.res.Resources resources = context.getResources();
                if (resources != null) metrics = resources.getDisplayMetrics();
            }
            if (metrics == null) {
                metrics = android.content.res.Resources.getSystem().getDisplayMetrics();
            }
            if (metrics != null) {
                width = metrics.widthPixels;
                height = metrics.heightPixels;
            }
        } catch (Throwable ignored) {
        }
        return width > 0 && height > 0 && x >= 0 && y >= 0 && x < width && y < height;
    }

    /** refresh_node：对缓存副本 refresh，成功时用 NodeMatcher.nodeJsonString 输出完整节点 JSON。 */
    public static NodeInfoResult refreshNode(String nodeId) {
        NodeInfoResult result = withNode(nodeId, copy -> {
            boolean refreshed;
            try {
                refreshed = copy.refresh();
            } catch (Exception e) {
                refreshed = false;
            }
            if (!refreshed) {
                return new NodeInfoResult(false, REASON_NODE_EXPIRED, null);
            }
            String json;
            try {
                json = NodeMatcher.nodeJsonString(copy, nodeId, 0, 0, copy.getChildCount());
            } catch (Exception e) {
                json = null;
            }
            if (json == null) {
                return new NodeInfoResult(false, REASON_NODE_EXPIRED, null);
            }
            return new NodeInfoResult(true, REASON_OK, json);
        }, null);
        if (result != null) {
            if (REASON_NODE_EXPIRED.equals(result.reason)) recordExpiredNode();
            return result;
        }
        String reason = isIssuedNodeId(nodeId) ? REASON_NODE_EXPIRED : REASON_NODE_NOT_FOUND;
        if (REASON_NODE_EXPIRED.equals(reason)) recordExpiredNode();
        return new NodeInfoResult(false, reason, null);
    }

    /** is_node_valid：只判断缓存副本是否存在且 refresh 成功（不检查可见性/窗口）。 */
    public static NodeInfoResult checkNodeValid(String nodeId) {
        NodeInfoResult result = withNode(nodeId, copy -> {
            boolean refreshed;
            try {
                refreshed = copy.refresh();
            } catch (Exception e) {
                refreshed = false;
            }
            if (!refreshed) {
                return new NodeInfoResult(false, REASON_NODE_EXPIRED, null);
            }
            return new NodeInfoResult(true, REASON_OK, null);
        }, null);
        if (result != null) {
            if (REASON_NODE_EXPIRED.equals(result.reason)) recordExpiredNode();
            return result;
        }
        String reason = isIssuedNodeId(nodeId) ? REASON_NODE_EXPIRED : REASON_NODE_NOT_FOUND;
        if (REASON_NODE_EXPIRED.equals(reason)) recordExpiredNode();
        return new NodeInfoResult(false, reason, null);
    }

    // 清理缓存（在 Window 切换时调用）：锁内原子地换出整个 map 使旧代号立刻失效，
    // 旧节点交给后台单线程回收器异步回收；回收器不可用时退化为同步回收。
    public static void clearCache() {
        Map<String, AccessibilityNodeInfo> oldMap;
        synchronized (LOCK) {
            oldMap = nodeMap;
            nodeMap = newNodeMap();
            cacheEpoch++;
        }
        if (oldMap.isEmpty()) return;
        List<AccessibilityNodeInfo> old = new ArrayList<>(oldMap.size());
        for (AccessibilityNodeInfo node : oldMap.values()) {
            old.add(node);
        }
        oldMap.clear();
        if (old.isEmpty()) return;
        if (!enqueueRecycleBatch(old)) {
            for (int i = 0, size = old.size(); i < size; i++) {
                AccessibilityNodes.recycle(old.get(i));
            }
        }
    }

    // 有界入队：批次数/待回收节点总数任一超限、offer 失败或异常时返回 false，
    // 由调用方（clearCache）同步回收该批节点，保证不丢节点、不重复回收。
    // 成功时 pending 计数已包含该批；后台回收线程按实际回收逐个递减。
    private static boolean enqueueRecycleBatch(List<AccessibilityNodeInfo> batch) {
        if (batch == null || batch.isEmpty()) return true;
        if (!ensureRecyclerStarted()) return false;
        synchronized (RECYCLE_ENQUEUE_LOCK) {
            int size = batch.size();
            if (RECYCLE_QUEUE.size() >= MAX_PENDING_RECYCLE_BATCHES) return false;
            int pending = PENDING_RECYCLE_NODES.get();
            if (pending > MAX_PENDING_RECYCLE_NODES - size) return false;
            // 先计数再入队，避免后台线程取走后递减早于计数造成负数。
            PENDING_RECYCLE_NODES.addAndGet(size);
            boolean offered = false;
            try {
                offered = RECYCLE_QUEUE.offer(batch);
            } catch (Throwable t) {
                offered = false;
            }
            if (!offered) {
                PENDING_RECYCLE_NODES.addAndGet(-size);
                return false;
            }
            return true;
        }
    }

    private static boolean ensureRecyclerStarted() {
        Thread thread = recycleThread;
        if (thread != null && thread.isAlive()) return true;
        synchronized (RECYCLE_START_LOCK) {
            thread = recycleThread;
            if (thread != null && thread.isAlive()) return true;
            try {
                Thread created = new Thread(NodeCacheManager::drainRecycleQueue, "NodeCache-recycler");
                created.setDaemon(true);
                created.start();
                recycleThread = created;
                return true;
            } catch (Throwable t) {
                return false;
            }
        }
    }

    private static void drainRecycleQueue() {
        while (true) {
            List<AccessibilityNodeInfo> batch;
            try {
                batch = RECYCLE_QUEUE.take();
            } catch (InterruptedException e) {
                // 回收线程是 daemon 且只被本类使用，忽略中断后继续消费队列。
                continue;
            }
            if (batch == null) continue;
            int remaining = batch.size();
            try {
                for (int i = 0, size = batch.size(); i < size; i++) {
                    AccessibilityNodeInfo node = batch.get(i);
                    batch.set(i, null);
                    try {
                        AccessibilityNodes.recycle(node);
                    } catch (Throwable ignored) {
                    } finally {
                        remaining--;
                        PENDING_RECYCLE_NODES.decrementAndGet();
                    }
                }
            } finally {
                // 极端异常中断批次时，把尚未处理条目的计数一并释放。
                if (remaining > 0) PENDING_RECYCLE_NODES.addAndGet(-remaining);
            }
        }
    }
}
