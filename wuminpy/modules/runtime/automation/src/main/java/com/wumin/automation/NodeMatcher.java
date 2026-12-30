package com.wumin.automation;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.regex.Pattern;

import com.wumin.logger.AppLog;

import org.json.JSONArray;
import org.json.JSONObject;

import android.graphics.Rect;
import android.view.accessibility.AccessibilityNodeInfo;

public class NodeMatcher {

    private static final char[] HEX_DIGITS = {
            '0', '1', '2', '3', '4', '5', '6', '7', '8', '9', 'a', 'b', 'c', 'd', 'e', 'f'
    };

    // 快照字段投影位掩码（位顺序与 appendNodeFields 的序列化顺序一致）。
    private static final int FIELD_CLASS = 1;
    private static final int FIELD_TEXT = 1 << 1;
    private static final int FIELD_DESC = 1 << 2;
    private static final int FIELD_PACKAGE = 1 << 3;
    private static final int FIELD_VIEW_ID = 1 << 4;
    private static final int FIELD_BOUNDS = 1 << 5;
    private static final int FIELD_CLICKABLE = 1 << 6;
    private static final int FIELD_LONG_CLICKABLE = 1 << 7;
    private static final int FIELD_SCROLLABLE = 1 << 8;
    private static final int FIELD_CHECKABLE = 1 << 9;
    private static final int FIELD_CHECKED = 1 << 10;
    private static final int FIELD_FOCUSABLE = 1 << 11;
    private static final int FIELD_FOCUSED = 1 << 12;
    private static final int FIELD_EDITABLE = 1 << 13;
    private static final int FIELD_ENABLED = 1 << 14;
    private static final int FIELD_SELECTED = 1 << 15;
    private static final int FIELD_DEPTH = 1 << 16;
    private static final int FIELD_INDEX = 1 << 17;
    private static final int FIELD_CHILD_COUNT = 1 << 18;
    private static final int FIELD_VISIBLE_TO_USER = 1 << 19;
    private static final int FIELDS_ALL = (1 << 20) - 1;

    private static final PreparedQuery NEVER_MATCH = prepare(null);

    // 解析并预编译查询；结果只读，可跨多次遍历/线程复用。
    static PreparedQuery prepare(JSONObject query) {
        PreparedQuery q = new PreparedQuery();
        if (query == null || query.length() == 0) {
            q.neverMatch = true;
            return q;
        }
        try {
            if (query.has("text")) { q.hasText = true; q.text = query.getString("text"); }
            if (query.has("text_contains")) { q.hasTextContains = true; q.textContains = query.getString("text_contains"); }
            if (query.has("text_starts_with")) { q.hasTextStartsWith = true; q.textStartsWith = query.getString("text_starts_with"); }
            if (query.has("text_ends_with")) { q.hasTextEndsWith = true; q.textEndsWith = query.getString("text_ends_with"); }
            if (query.has("desc")) { q.hasDesc = true; q.desc = query.getString("desc"); }
            if (query.has("desc_contains")) { q.hasDescContains = true; q.descContains = query.getString("desc_contains"); }
            if (query.has("class_name")) { q.hasClassName = true; q.className = query.getString("class_name"); }
            if (query.has("class_contains")) { q.hasClassContains = true; q.classContains = query.getString("class_contains"); }
            if (query.has("id")) { q.hasId = true; q.id = query.getString("id"); }
            if (query.has("package_name")) { q.hasPackageName = true; q.packageName = query.getString("package_name"); }
            if (query.has("clickable")) q.clickable = query.getBoolean("clickable");
            if (query.has("long_clickable")) q.longClickable = query.getBoolean("long_clickable");
            if (query.has("scrollable")) q.scrollable = query.getBoolean("scrollable");
            if (query.has("checkable")) q.checkable = query.getBoolean("checkable");
            if (query.has("checked")) q.checked = query.getBoolean("checked");
            if (query.has("focusable")) q.focusable = query.getBoolean("focusable");
            if (query.has("focused")) q.focused = query.getBoolean("focused");
            if (query.has("selected")) q.selected = query.getBoolean("selected");
            if (query.has("editable")) q.editable = query.getBoolean("editable");
            if (query.has("enabled")) q.enabled = query.getBoolean("enabled");
            if (query.has("index")) q.index = query.getInt("index");
            if (query.has("visible_to_user")) q.visibleToUser = query.getBoolean("visible_to_user");
            if (query.has("depth")) q.depth = query.getInt("depth");
        } catch (Exception e) {
            // 与原实现一致：任一条件字段类型非法时，整条查询对任何节点都不匹配。
            q.neverMatch = true;
            return q;
        }

        if (query.has("text_matches")) {
            q.hasTextMatches = true;
            try {
                q.textMatches = Pattern.compile(query.getString("text_matches"));
            } catch (Exception e) {
                // 非法正则：该条件不匹配，不抛出。
                q.textMatches = null;
            }
        }
        if (query.has("desc_matches")) {
            q.hasDescMatches = true;
            try {
                q.descMatches = Pattern.compile(query.getString("desc_matches"));
            } catch (Exception e) {
                q.descMatches = null;
            }
        }
        if (query.has("center_in")) {
            q.hasCenterIn = true;
            try {
                JSONArray arr = query.getJSONArray("center_in");
                if (arr.length() < 4) {
                    q.neverMatch = true;
                } else {
                    q.centerLeft = arr.getInt(0);
                    q.centerTop = arr.getInt(1);
                    q.centerRight = arr.getInt(2);
                    q.centerBottom = arr.getInt(3);
                }
            } catch (Exception e) {
                // 非法参数：按不匹配处理。
                q.neverMatch = true;
            }
        }
        return q;
    }

    // 包内：完整核心重载（分页 + 字段投影 + 显式 epoch）。
    // observedEpoch >= 0 时直接使用调用方捕获的 epoch（不再内部 currentEpoch()）；
    // observedEpoch < 0 时沿用旧行为，在遍历开始时捕获 currentEpoch()。
    // 调用方在更外层捕获 epoch 后传入，可消除「外层捕获后、内层开始前发生 clearCache」的间隙。
    static int findNodesPreparedRaw(AccessibilityNodeInfo node, PreparedQuery query, int limit,
                                    StringBuilder out, int count, boolean cacheNodes,
                                    int[] skipRemaining, String[] fields, long observedEpoch) {
        int[] skip = skipRemaining != null ? skipRemaining : new int[]{0};
        if (skip[0] < 0) skip[0] = 0;
        if (!cacheNodes) {
            return findNodesRawSnapshotInternal(node, query != null ? query : NEVER_MATCH,
                    limit, out, count, 0, 0, skip, parseFieldMask(fields));
        }
        long epoch = observedEpoch >= 0L ? observedEpoch : NodeCacheManager.currentEpoch();
        AdoptContext adopt = new AdoptContext(epoch);
        try {
            return findNodesRawInternal(node, query != null ? query : NEVER_MATCH,
                    limit, out, count, 0, 0, adopt, epoch, skip);
        } finally {
            adopt.commit();
        }
    }

    // 包内：一次 DFS 同时为多个等待查询查找各自第一个匹配节点（raw JSON）。
    // 按 roots 顺序、每棵 root 从 depth 0 开始深度优先前序遍历（index 为父内下标）；
    // 每个节点只构造一次 NodeSnapshot，供所有未命中查询复用。命中节点用 cacheNode 副本 id 输出，
    // 不做所有权移交；子节点在 finally 中回收，root 归调用方所有不回收。
    // 未命中/neverMatch/null query 结果为 null；全部可匹配查询命中后提前结束；
    // 遍历异常或 Error 时返回已收集结果。
    // 包内：显式 epoch 版本。observedEpoch >= 0 直接使用调用方捕获的 epoch；<0 沿用旧行为捕获 currentEpoch()。
    static String[] findFirstForQueriesRaw(List<AccessibilityNodeInfo> roots, PreparedQuery[] queries,
                                           long observedEpoch) {
        int queryCount = queries != null ? queries.length : 0;
        String[] results = new String[queryCount];
        if (queryCount == 0 || roots == null || roots.isEmpty()) return results;
        long epoch = observedEpoch >= 0L ? observedEpoch : NodeCacheManager.currentEpoch();
        MultiQueryContext ctx = new MultiQueryContext(queries, results, epoch);
        if (ctx.activeCount == 0) return results;
        try {
            for (int i = 0, size = roots.size(); i < size && ctx.activeCount > 0; i++) {
                AccessibilityNodeInfo root = roots.get(i);
                if (root != null) {
                    collectFirstForQueries(root, ctx, 0, 0);
                }
            }
        } catch (Throwable t) {
            AppLog.w("NodeMatcher", "multi-query traversal failed", t);
        }
        return results;
    }

    private static void collectFirstForQueries(AccessibilityNodeInfo node, MultiQueryContext ctx,
                                               int depth, int index) {
        if (node == null || ctx.activeCount == 0) return;
        NodeCacheManager.onNodeVisited();
        int childCount = node.getChildCount();
        NodeSnapshot snapshot = new NodeSnapshot(node);
        for (int a = 0; a < ctx.activeCount; ) {
            int queryIndex = ctx.active[a];
            boolean matched;
            try {
                matched = matches(ctx.queries[queryIndex], snapshot, depth, index);
            } catch (Exception e) {
                matched = false;
            }
            if (!matched) {
                a++;
                continue;
            }
            StringBuilder out = new StringBuilder(256);
            boolean ok = false;
            try {
                String nodeId = NodeCacheManager.cacheNode(node, ctx.epoch);
                if (nodeId != null) {
                    appendNodeJson(out, snapshot, childCount, depth, index, nodeId);
                    ok = true;
                }
            } catch (Exception ignored) {
                // 与单查询路径一致：序列化失败或代际失效不输出，该查询继续寻找下一个匹配节点。
            }
            if (ok) {
                ctx.results[queryIndex] = out.toString();
                NodeCacheManager.onNodeReturned();
                ctx.removeAt(a);
            } else {
                a++;
            }
        }
        if (ctx.activeCount == 0) return;
        for (int i = 0; i < childCount; i++) {
            if (ctx.activeCount == 0) return;
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                collectFirstForQueries(child, ctx, depth + 1, i);
            } finally {
                AccessibilityNodes.recycle(child);
            }
        }
    }

    private static int findNodesRawInternal(AccessibilityNodeInfo node, PreparedQuery query, int limit,
                                            StringBuilder out, int count, int depth, int index,
                                            AdoptContext adopt, long epoch, int[] skip) {
        if (node == null) return count;
        if (limit > 0 && count >= limit) return count;
        NodeCacheManager.onNodeVisited();

        // 循环与输出共用一次 childCount，避免每个子节点重复调用 JNI getter。
        int childCount = node.getChildCount();
        if (!query.neverMatch) {
            NodeSnapshot snapshot = new NodeSnapshot(node);
            if (matches(query, snapshot, depth, index)) {
                if (skip[0] > 0) {
                    // 分页跳过：不序列化、不缓存、不移交、不计 returned；遍历与回收照常。
                    skip[0]--;
                } else if (depth == 0) {
                    // 根节点归调用方所有：保持 cacheNode 复制语义，不回收也不移交根节点句柄；
                    // 代际失效（cacheNode 返回 null）时不输出、不计数、不计 limit。
                    int start = out.length();
                    try {
                        String nodeId = NodeCacheManager.cacheNode(node, epoch);
                        if (nodeId != null) {
                            if (count > 0) out.append(',');
                            appendNodeJson(out, snapshot, childCount, depth, index, nodeId);
                            count++;
                            NodeCacheManager.onNodeReturned();
                        }
                    } catch (Exception ignored) {
                        // 单个节点序列化失败不输出半截 JSON，也不计入 limit；继续遍历。
                        out.setLength(start);
                    }
                } else {
                    // 非根匹配子节点：先预留代号，序列化成功后登记，整棵 root 遍历结束后统一移交缓存。
                    int start = out.length();
                    String nodeId = NodeCacheManager.reserveNodeId();
                    boolean appended = false;
                    try {
                        if (count > 0) out.append(',');
                        appendNodeJson(out, snapshot, childCount, depth, index, nodeId);
                        count++;
                        appended = true;
                        NodeCacheManager.onNodeReturned();
                    } catch (Exception ignored) {
                        // 序列化失败：截断 out，不登记移交，该子节点由父节点照常回收。
                        out.setLength(start);
                    }
                    if (appended) {
                        adopt.add(nodeId, node);
                    }
                }
            }
        }

        for (int i = 0; i < childCount; i++) {
            if (limit > 0 && count >= limit) return count;
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                count = findNodesRawInternal(child, query, limit, out, count, depth + 1, i,
                        adopt, epoch, skip);
            } finally {
                // 已登记移交的子节点所有权归缓存，跳过回收；未匹配/序列化失败/异常路径照常回收。
                if (!adopt.isPending(child)) {
                    AccessibilityNodes.recycle(child);
                }
            }
        }
        return count;
    }

    // 无缓存快照遍历：与 findNodesRawInternal 的遍历/匹配/limit/回收语义一致，
    // 但完全不触碰缓存（不 cacheNode/adopt/reserveId），命中节点输出省略 id 字段。
    private static int findNodesRawSnapshotInternal(AccessibilityNodeInfo node, PreparedQuery query,
                                                    int limit, StringBuilder out, int count,
                                                    int depth, int index, int[] skip,
                                                    int fieldMask) {
        if (node == null) return count;
        if (limit > 0 && count >= limit) return count;
        NodeCacheManager.onNodeVisited();

        // 循环与输出共用一次 childCount，避免每个子节点重复调用 JNI getter。
        int childCount = node.getChildCount();
        if (!query.neverMatch) {
            NodeSnapshot snapshot = new NodeSnapshot(node);
            if (matches(query, snapshot, depth, index)) {
                if (skip[0] > 0) {
                    // 分页跳过：不序列化、不计 returned；遍历与回收照常。
                    skip[0]--;
                } else {
                    int start = out.length();
                    try {
                        if (count > 0) out.append(',');
                        if (fieldMask == FIELDS_ALL) {
                            appendNodeJson(out, snapshot, childCount, depth, index, null);
                        } else {
                            appendNodeJsonProjected(out, snapshot, childCount, depth, index,
                                    fieldMask);
                        }
                        count++;
                        NodeCacheManager.onNodeReturned();
                    } catch (Exception ignored) {
                        // 单个节点序列化失败不输出半截 JSON，也不计入 limit；继续遍历。
                        out.setLength(start);
                    }
                }
            }
        }

        for (int i = 0; i < childCount; i++) {
            if (limit > 0 && count >= limit) return count;
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                count = findNodesRawSnapshotInternal(child, query, limit, out, count,
                        depth + 1, i, skip, fieldMask);
            } finally {
                // 不缓存/不移交，所有自己获取的子节点在此恰好回收一次；root 归调用方所有不回收。
                AccessibilityNodes.recycle(child);
            }
        }
        return count;
    }

    // 与 buildNodeJson 逐字段等价的手写 JSON：字段顺序、类型、缺省规则、转义一致。
    // nodeId 由调用方给出（可为 null，为 null 时省略 id 字段）。
    private static void appendNodeJson(StringBuilder out, NodeSnapshot snapshot,
                                       int childCount, int depth, int index, String nodeId) {
        out.append('{');
        boolean first = appendStringMember(out, true, "id", nodeId);
        appendNodeFields(out, snapshot, childCount, depth, index, first, FIELDS_ALL);
        out.append('}');
    }

    // 快照字段投影序列化：只输出 fieldMask 指定的合法字段（id 永不输出，未知字段已被忽略；
    // 无识别字段时输出 "{}"）。字段顺序固定为全量序列化顺序的子集，缺省/转义/类型语义一致。
    private static void appendNodeJsonProjected(StringBuilder out, NodeSnapshot snapshot,
                                                int childCount, int depth, int index,
                                                int fieldMask) {
        out.append('{');
        appendNodeFields(out, snapshot, childCount, depth, index, true, fieldMask);
        out.append('}');
    }

    private static boolean appendNodeFields(StringBuilder out, NodeSnapshot snapshot,
                                            int childCount, int depth, int index,
                                            boolean first, int mask) {
        if ((mask & FIELD_CLASS) != 0) {
            first = appendStringMember(out, first, "class", snapshot.getClassName());
        }
        if ((mask & FIELD_TEXT) != 0) {
            first = appendStringMember(out, first, "text", snapshot.getText());
        }
        if ((mask & FIELD_DESC) != 0) {
            first = appendStringMember(out, first, "desc", snapshot.getDesc());
        }
        if ((mask & FIELD_PACKAGE) != 0) {
            first = appendStringMember(out, first, "package", snapshot.getPackageName());
        }
        if ((mask & FIELD_VIEW_ID) != 0) {
            first = appendStringMember(out, first, "view_id", snapshot.getViewId());
        }
        if ((mask & FIELD_BOUNDS) != 0) {
            Rect bounds = snapshot.getBounds();
            if (!first) out.append(',');
            out.append("\"bounds\":{\"left\":").append(bounds.left)
                    .append(",\"top\":").append(bounds.top)
                    .append(",\"right\":").append(bounds.right)
                    .append(",\"bottom\":").append(bounds.bottom)
                    .append('}');
            first = false;
        }
        if ((mask & FIELD_CLICKABLE) != 0) {
            first = appendBooleanMember(out, first, "clickable", snapshot.isClickable());
        }
        if ((mask & FIELD_LONG_CLICKABLE) != 0) {
            first = appendBooleanMember(out, first, "long_clickable", snapshot.isLongClickable());
        }
        if ((mask & FIELD_SCROLLABLE) != 0) {
            first = appendBooleanMember(out, first, "scrollable", snapshot.isScrollable());
        }
        if ((mask & FIELD_CHECKABLE) != 0) {
            first = appendBooleanMember(out, first, "checkable", snapshot.isCheckable());
        }
        if ((mask & FIELD_CHECKED) != 0) {
            first = appendBooleanMember(out, first, "checked", snapshot.isChecked());
        }
        if ((mask & FIELD_FOCUSABLE) != 0) {
            first = appendBooleanMember(out, first, "focusable", snapshot.isFocusable());
        }
        if ((mask & FIELD_FOCUSED) != 0) {
            first = appendBooleanMember(out, first, "focused", snapshot.isFocused());
        }
        if ((mask & FIELD_EDITABLE) != 0) {
            first = appendBooleanMember(out, first, "editable", snapshot.isEditable());
        }
        if ((mask & FIELD_ENABLED) != 0) {
            first = appendBooleanMember(out, first, "enabled", snapshot.isEnabled());
        }
        if ((mask & FIELD_SELECTED) != 0) {
            first = appendBooleanMember(out, first, "selected", snapshot.isSelected());
        }
        if ((mask & FIELD_DEPTH) != 0) {
            first = appendIntMember(out, first, "depth", depth);
        }
        if ((mask & FIELD_INDEX) != 0) {
            first = appendIntMember(out, first, "index", index);
        }
        if ((mask & FIELD_CHILD_COUNT) != 0) {
            first = appendIntMember(out, first, "child_count", childCount);
        }
        if ((mask & FIELD_VISIBLE_TO_USER) != 0) {
            first = appendBooleanMember(out, first, "visible_to_user", snapshot.isVisibleToUser());
        }
        return first;
    }

    private static boolean appendBooleanMember(StringBuilder out, boolean first,
                                               String key, boolean value) {
        if (!first) out.append(',');
        out.append('"').append(key).append("\":").append(value);
        return false;
    }

    private static boolean appendIntMember(StringBuilder out, boolean first,
                                           String key, int value) {
        if (!first) out.append(',');
        out.append('"').append(key).append("\":").append(value);
        return false;
    }

    // fields null/空 => 全部字段；否则按合法集合构造掩码（未知字段含 "id" 忽略；全未知 => 0 输出 "{}"）。
    private static int parseFieldMask(String[] fields) {
        if (fields == null || fields.length == 0) return FIELDS_ALL;
        int mask = 0;
        for (int i = 0; i < fields.length; i++) {
            String field = fields[i];
            if (field == null) continue;
            switch (field) {
                case "class": mask |= FIELD_CLASS; break;
                case "text": mask |= FIELD_TEXT; break;
                case "desc": mask |= FIELD_DESC; break;
                case "package": mask |= FIELD_PACKAGE; break;
                case "view_id": mask |= FIELD_VIEW_ID; break;
                case "bounds": mask |= FIELD_BOUNDS; break;
                case "clickable": mask |= FIELD_CLICKABLE; break;
                case "long_clickable": mask |= FIELD_LONG_CLICKABLE; break;
                case "scrollable": mask |= FIELD_SCROLLABLE; break;
                case "checkable": mask |= FIELD_CHECKABLE; break;
                case "checked": mask |= FIELD_CHECKED; break;
                case "focusable": mask |= FIELD_FOCUSABLE; break;
                case "focused": mask |= FIELD_FOCUSED; break;
                case "editable": mask |= FIELD_EDITABLE; break;
                case "enabled": mask |= FIELD_ENABLED; break;
                case "selected": mask |= FIELD_SELECTED; break;
                case "depth": mask |= FIELD_DEPTH; break;
                case "index": mask |= FIELD_INDEX; break;
                case "child_count": mask |= FIELD_CHILD_COUNT; break;
                case "visible_to_user": mask |= FIELD_VISIBLE_TO_USER; break;
                default: break;
            }
        }
        return mask;
    }

    // 包内：把单个节点序列化为 raw JSON（字段顺序/类型/转义/缺省与 find_nodes 单节点输出一致）。
    // nodeId 可为 null（省略 id）；不缓存/不移交/不回收/不修改 node；node == null 返回 null。
    static String nodeJsonString(AccessibilityNodeInfo node, String nodeId, int depth, int index,
                                 int childCount) {
        if (node == null) return null;
        NodeSnapshot snapshot = new NodeSnapshot(node);
        StringBuilder out = new StringBuilder(256);
        try {
            appendNodeJson(out, snapshot, childCount, depth, index, nodeId);
        } catch (Exception ignored) {
            // 与遍历路径一致：属性读取/序列化失败时不输出半截 JSON。
            return null;
        }
        return out.toString();
    }

    private static boolean appendStringMember(StringBuilder out, boolean first,
                                              String key, String value) {
        if (value == null) return first;
        if (!first) out.append(',');
        out.append('"').append(key).append("\":");
        appendJsonString(out, value);
        return false;
    }

    // 严格转义 JSON 字符串：引号、反斜杠、控制字符、0x7f-0x9f、U+2028/U+2029 转义；
    // 中文等其余字符和成对代理字符（emoji）原样追加，由 UTF-8 输出流正确编码。
    static void appendJsonString(StringBuilder out, String value) {
        out.append('"');
        for (int i = 0, length = value.length(); i < length; i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"':
                    out.append("\\\"");
                    break;
                case '\\':
                    out.append("\\\\");
                    break;
                case '\b':
                    out.append("\\b");
                    break;
                case '\t':
                    out.append("\\t");
                    break;
                case '\n':
                    out.append("\\n");
                    break;
                case '\f':
                    out.append("\\f");
                    break;
                case '\r':
                    out.append("\\r");
                    break;
                default:
                    if (c < 0x20 || (c >= 0x7f && c <= 0x9f) || c == '\u2028' || c == '\u2029') {
                        out.append("\\u");
                        out.append(HEX_DIGITS[(c >> 12) & 0xf]);
                        out.append(HEX_DIGITS[(c >> 8) & 0xf]);
                        out.append(HEX_DIGITS[(c >> 4) & 0xf]);
                        out.append(HEX_DIGITS[c & 0xf]);
                    } else {
                        out.append(c);
                    }
            }
        }
        out.append('"');
    }

    // 一次 root 遍历内延迟移交的子节点：列表保持输出顺序，身份集合用于判断子节点是否已移交。
    private static final class AdoptContext {
        private final long epoch;
        private final List<PendingAdoption> pending = new ArrayList<>();
        private final IdentityHashMap<AccessibilityNodeInfo, PendingAdoption> pendingByNode =
                new IdentityHashMap<>();

        AdoptContext(long epoch) {
            this.epoch = epoch;
        }

        void add(String nodeId, AccessibilityNodeInfo node) {
            PendingAdoption entry = new PendingAdoption(nodeId, node);
            pending.add(entry);
            pendingByNode.put(node, entry);
        }

        boolean isPending(AccessibilityNodeInfo node) {
            return pendingByNode.containsKey(node);
        }

        // 仅在整棵 root 遍历结束（含异常路径）后调用：按输出顺序入缓存，失败时回收该节点。
        void commit() {
            try {
                for (int i = 0, size = pending.size(); i < size; i++) {
                    PendingAdoption entry = pending.get(i);
                    boolean adopted;
                    try {
                        adopted = NodeCacheManager.cacheAdoptedNode(
                                entry.nodeId, entry.node, epoch);
                    } catch (Throwable t) {
                        // Error/OOM 等同样视为移交失败；失败时节点未入缓存，仍归调用方回收。
                        adopted = false;
                    }
                    if (!adopted) {
                        try {
                            AccessibilityNodes.recycle(entry.node);
                        } catch (Throwable ignored) {
                        }
                    }
                    entry.finished = true;
                }
            } finally {
                // 兜底：若循环被无法预期的 Throwable 中断，回收尚未处理的剩余条目；
                // 已处理（已成功入缓存或已回收）的条目由 finished 标记跳过，避免重复回收。
                for (int i = 0, size = pending.size(); i < size; i++) {
                    PendingAdoption entry = pending.get(i);
                    if (entry.finished) continue;
                    entry.finished = true;
                    try {
                        AccessibilityNodes.recycle(entry.node);
                    } catch (Throwable ignored) {
                    }
                }
                pending.clear();
                pendingByNode.clear();
            }
        }
    }

    private static final class PendingAdoption {
        final String nodeId;
        final AccessibilityNodeInfo node;
        boolean finished;

        PendingAdoption(String nodeId, AccessibilityNodeInfo node) {
            this.nodeId = nodeId;
            this.node = node;
        }
    }

    // 多查询单次遍历的共享状态：active 仅含待匹配（非 null 且 !neverMatch）的查询下标，保持升序。
    private static final class MultiQueryContext {
        final PreparedQuery[] queries;
        final String[] results;
        final long epoch;
        final int[] active;
        int activeCount;

        MultiQueryContext(PreparedQuery[] queries, String[] results, long epoch) {
            this.queries = queries;
            this.results = results;
            this.epoch = epoch;
            this.active = new int[results.length];
            int count = 0;
            for (int i = 0; i < results.length; i++) {
                PreparedQuery q = queries[i];
                if (q != null && !q.neverMatch) {
                    active[count++] = i;
                }
            }
            this.activeCount = count;
        }

        // 保持 active 按查询下标升序，确保同一节点命中多个 query 时 id 分配顺序与任务顺序一致。
        void removeAt(int position) {
            int last = activeCount - 1;
            for (int i = position; i < last; i++) {
                active[i] = active[i + 1];
            }
            activeCount = last;
        }
    }

    // 当前节点属性快照：按需读取一次，匹配与输出 JSON 共用，避免重复调用 JNI getter。
    private static final class NodeSnapshot {
        final AccessibilityNodeInfo node;

        private boolean textLoaded;
        private String text;
        private boolean descLoaded;
        private String desc;
        private boolean classNameLoaded;
        private String className;
        private boolean viewIdLoaded;
        private String viewId;
        private boolean packageNameLoaded;
        private String packageName;

        private Boolean clickable;
        private Boolean longClickable;
        private Boolean scrollable;
        private Boolean checkable;
        private Boolean checked;
        private Boolean focusable;
        private Boolean focused;
        private Boolean editable;
        private Boolean enabled;
        private Boolean selected;
        private Boolean visibleToUser;
        private Rect bounds;

        NodeSnapshot(AccessibilityNodeInfo node) {
            this.node = node;
        }

        String getText() {
            if (!textLoaded) {
                CharSequence cs = node.getText();
                text = cs != null ? cs.toString() : null;
                textLoaded = true;
            }
            return text;
        }

        String getDesc() {
            if (!descLoaded) {
                CharSequence cs = node.getContentDescription();
                desc = cs != null ? cs.toString() : null;
                descLoaded = true;
            }
            return desc;
        }

        String getClassName() {
            if (!classNameLoaded) {
                CharSequence cs = node.getClassName();
                className = cs != null ? cs.toString() : null;
                classNameLoaded = true;
            }
            return className;
        }

        String getViewId() {
            if (!viewIdLoaded) {
                viewId = node.getViewIdResourceName();
                viewIdLoaded = true;
            }
            return viewId;
        }

        String getPackageName() {
            if (!packageNameLoaded) {
                CharSequence cs = node.getPackageName();
                packageName = cs != null ? cs.toString() : null;
                packageNameLoaded = true;
            }
            return packageName;
        }

        boolean isClickable() {
            if (clickable == null) clickable = node.isClickable();
            return clickable;
        }

        boolean isLongClickable() {
            if (longClickable == null) longClickable = node.isLongClickable();
            return longClickable;
        }

        boolean isScrollable() {
            if (scrollable == null) scrollable = node.isScrollable();
            return scrollable;
        }

        boolean isCheckable() {
            if (checkable == null) checkable = node.isCheckable();
            return checkable;
        }

        boolean isChecked() {
            if (checked == null) checked = node.isChecked();
            return checked;
        }

        boolean isFocusable() {
            if (focusable == null) focusable = node.isFocusable();
            return focusable;
        }

        boolean isFocused() {
            if (focused == null) focused = node.isFocused();
            return focused;
        }

        boolean isEditable() {
            if (editable == null) editable = node.isEditable();
            return editable;
        }

        boolean isEnabled() {
            if (enabled == null) enabled = node.isEnabled();
            return enabled;
        }

        boolean isSelected() {
            if (selected == null) selected = node.isSelected();
            return selected;
        }

        boolean isVisibleToUser() {
            if (visibleToUser == null) visibleToUser = node.isVisibleToUser();
            return visibleToUser;
        }

        Rect getBounds() {
            if (bounds == null) {
                Rect rect = new Rect();
                node.getBoundsInScreen(rect);
                bounds = rect;
            }
            return bounds;
        }
    }

    // 预编译查询：字段只取一次，正则只编译一次；解析完成后只读，可安全复用。
    static final class PreparedQuery {
        boolean neverMatch;

        boolean hasText;
        String text;
        boolean hasTextContains;
        String textContains;
        boolean hasTextMatches;
        Pattern textMatches;
        boolean hasTextStartsWith;
        String textStartsWith;
        boolean hasTextEndsWith;
        String textEndsWith;

        boolean hasDesc;
        String desc;
        boolean hasDescContains;
        String descContains;
        boolean hasDescMatches;
        Pattern descMatches;

        boolean hasClassName;
        String className;
        boolean hasClassContains;
        String classContains;
        boolean hasId;
        String id;
        boolean hasPackageName;
        String packageName;

        Boolean clickable;
        Boolean longClickable;
        Boolean scrollable;
        Boolean checkable;
        Boolean checked;
        Boolean focusable;
        Boolean focused;
        Boolean selected;
        Boolean editable;
        Boolean enabled;
        Integer index;
        Boolean visibleToUser;
        Integer depth;

        boolean hasCenterIn;
        int centerLeft;
        int centerTop;
        int centerRight;
        int centerBottom;
    }

    private static boolean matches(PreparedQuery query, NodeSnapshot snapshot, int depth, int index) {
        if (query == null || query.neverMatch) return false;
        try {
            if (query.hasText) {
                String text = snapshot.getText();
                if (text == null || !text.equals(query.text)) return false;
            }
            if (query.hasTextContains) {
                String text = snapshot.getText();
                if (text == null || !text.contains(query.textContains)) return false;
            }
            if (query.hasTextStartsWith) {
                String text = snapshot.getText();
                if (text == null || !text.startsWith(query.textStartsWith)) return false;
            }
            if (query.hasTextEndsWith) {
                String text = snapshot.getText();
                if (text == null || !text.endsWith(query.textEndsWith)) return false;
            }
            if (query.hasTextMatches) {
                String text = snapshot.getText();
                if (text == null || query.textMatches == null
                        || !query.textMatches.matcher(text).matches()) return false;
            }
            if (query.hasDesc) {
                String desc = snapshot.getDesc();
                if (desc == null || !desc.equals(query.desc)) return false;
            }
            if (query.hasDescContains) {
                String desc = snapshot.getDesc();
                if (desc == null || !desc.contains(query.descContains)) return false;
            }
            if (query.hasDescMatches) {
                String desc = snapshot.getDesc();
                if (desc == null || query.descMatches == null
                        || !query.descMatches.matcher(desc).matches()) return false;
            }
            if (query.hasClassName) {
                String className = snapshot.getClassName();
                if (className == null || !className.equals(query.className)) return false;
            }
            if (query.hasClassContains) {
                String className = snapshot.getClassName();
                if (className == null || !className.contains(query.classContains)) return false;
            }
            if (query.hasId) {
                String viewId = snapshot.getViewId();
                if (viewId == null || !viewId.equals(query.id)) return false;
            }
            if (query.hasPackageName) {
                String packageName = snapshot.getPackageName();
                if (packageName == null || !packageName.equals(query.packageName)) return false;
            }
            if (query.clickable != null && snapshot.isClickable() != query.clickable.booleanValue()) return false;
            if (query.longClickable != null && snapshot.isLongClickable() != query.longClickable.booleanValue()) return false;
            if (query.scrollable != null && snapshot.isScrollable() != query.scrollable.booleanValue()) return false;
            if (query.checkable != null && snapshot.isCheckable() != query.checkable.booleanValue()) return false;
            if (query.checked != null && snapshot.isChecked() != query.checked.booleanValue()) return false;
            if (query.focusable != null && snapshot.isFocusable() != query.focusable.booleanValue()) return false;
            if (query.focused != null && snapshot.isFocused() != query.focused.booleanValue()) return false;
            if (query.selected != null && snapshot.isSelected() != query.selected.booleanValue()) return false;
            if (query.editable != null && snapshot.isEditable() != query.editable.booleanValue()) return false;
            if (query.enabled != null && snapshot.isEnabled() != query.enabled.booleanValue()) return false;
            if (query.index != null && index != query.index.intValue()) return false;
            if (query.visibleToUser != null && snapshot.isVisibleToUser() != query.visibleToUser.booleanValue()) return false;
            if (query.depth != null && depth != query.depth.intValue()) return false;
            if (query.hasCenterIn) {
                Rect bounds = snapshot.getBounds();
                int cx = (bounds.left + bounds.right) / 2;
                int cy = (bounds.top + bounds.bottom) / 2;
                if (cx < query.centerLeft || cx > query.centerRight
                        || cy < query.centerTop || cy > query.centerBottom) return false;
            }
        } catch (Exception e) {
            return false;
        }
        return true;
    }
}
