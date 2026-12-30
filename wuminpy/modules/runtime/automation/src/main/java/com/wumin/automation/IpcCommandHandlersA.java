package com.wumin.automation;

import android.os.Bundle;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/** IPC 命令处理器：IpcCommandHandlersA（由注册表按 action 分发）。 */
final class IpcCommandHandlersA {
    private IpcCommandHandlersA() {}

    static void install() {
        IpcCommandRegistry.register("find_and_click", (action, cmd, writer, service) -> {
            String text = cmd.optString("text");
            boolean success = false;
            List<AccessibilityWindowInfo> windows = service.getWindows();
            try {
                if (windows != null) {
                    for (int i = windows.size() - 1; i >= 0; i--) {
                        AccessibilityWindowInfo window = windows.get(i);
                        if (window == null) continue;
                        AccessibilityNodeInfo root = window.getRoot();
                        if (root == null) continue;
                        try {
                            List<AccessibilityNodeInfo> nodes =
                                    root.findAccessibilityNodeInfosByText(text);
                            try {
                                if (!nodes.isEmpty()) {
                                    success = nodes.get(0).performAction(
                                            AccessibilityNodeInfo.ACTION_CLICK);
                                    if (success) break;
                                }
                            } finally {
                                for (AccessibilityNodeInfo node : nodes) {
                                    AccessibilityNodes.recycle(node);
                                }
                            }
                        } finally {
                            AccessibilityNodes.recycle(root);
                        }
                    }
                }
            } finally {
                AccessibilityNodes.recycleWindows(windows);
            }
            writer.println("{\"status\": \"" + (success ? "ok" : "fail") + "\"}");
        });
        IpcCommandRegistry.register("find_nodes", (action, cmd, writer, service) -> {
            NodeCacheManager.onFindCall();
            JSONObject query = cmd.optJSONObject("query");
            int limit = cmd.optInt("limit", 0);
            boolean snapshot = cmd.optBoolean("snapshot", false);
            int offset = cmd.optInt("offset", 0);
            if (offset < 0) offset = 0;
            String[] fields = parseSnapshotFields(cmd, snapshot);
            NodeMatcher.PreparedQuery prepared = NodeMatcher.prepare(query);
            StringBuilder nodesJson = new StringBuilder(256);
            int count = 0;
            int[] skipRemaining = new int[]{offset};
            long epoch = NodeCacheManager.currentEpoch();

            List<AccessibilityWindowInfo> windows = service.getWindows();
            try {
                if (windows != null) {
                    for (int i = windows.size() - 1; i >= 0; i--) {
                        AccessibilityWindowInfo window = windows.get(i);
                        if (window == null) continue;
                        if (window.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue;
                        AccessibilityNodeInfo root = window.getRoot();
                        if (root == null) continue;
                        try {
                            count = NodeMatcher.findNodesPreparedRaw(
                                    root, prepared, limit, nodesJson, count, !snapshot,
                                    skipRemaining, fields, epoch);
                        } finally {
                            AccessibilityNodes.recycle(root);
                        }
                        if (limit > 0 && count >= limit) break;
                    }
                }
            } finally {
                AccessibilityNodes.recycleWindows(windows);
            }

            if (!snapshot && NodeCacheManager.currentEpoch() != epoch) {
                // 遍历期间 clearCache 发生代际变化：本次输出可能含未入缓存的死 id，整体丢弃。
                writer.println("{\"status\":\"ok\",\"nodes\":[]}");
                return;
            }
            StringBuilder response = new StringBuilder(nodesJson.length() + 32);
            response.append("{\"status\":\"ok\",\"nodes\":[").append(nodesJson).append("]}");
            writer.println(response.toString());
        });
        IpcCommandRegistry.register("get_events", (action, cmd, writer, service) -> {
            long since = cmd.optLong("since", 0);
            int limit = cmd.optInt("limit", 100);
            int waitMs = cmd.optInt("wait_ms", 0);
            if (waitMs < 0) waitMs = 0;
            else if (waitMs > 5000) waitMs = 5000;
            PythonAccessibilityService.EventSnapshot snapshot =
                    PythonAccessibilityService.eventsSnapshot(since, limit, waitMs);
            JSONObject response = new JSONObject();
            response.put("status", "ok");
            response.put("events", snapshot.events);
            response.put("last", snapshot.last);
            writer.println(response.toString());
        });
        IpcCommandRegistry.register("find_children_nodes", (action, cmd, writer, service) -> {
            NodeCacheManager.onFindCall();
            String nodeId = cmd.optString("node_id");
            JSONObject query = cmd.optJSONObject("query");
            int limit = cmd.optInt("limit", 0);
            boolean snapshot = cmd.optBoolean("snapshot", false);
            int offset = cmd.optInt("offset", 0);
            if (offset < 0) offset = 0;
            String[] fields = parseSnapshotFields(cmd, snapshot);
            NodeMatcher.PreparedQuery prepared = NodeMatcher.prepare(query);
            StringBuilder nodesJson = new StringBuilder(256);
            int[] skipRemaining = new int[]{offset};
            long epoch = NodeCacheManager.currentEpoch();
            String[] failureReason = new String[1];
            Boolean found = NodeCacheManager.withNodeChecked(nodeId, root -> {
                NodeMatcher.findNodesPreparedRaw(root, prepared, limit, nodesJson, 0, !snapshot,
                        skipRemaining, fields, epoch);
                return Boolean.TRUE;
            }, Boolean.FALSE, failureReason);
            if (!Boolean.TRUE.equals(found)) {
                String reason = failureReason[0];
                if (reason == null || NodeCacheManager.REASON_OK.equals(reason)) {
                    reason = NodeCacheManager.isIssuedNodeId(nodeId)
                            ? "NODE_EXPIRED" : "NODE_NOT_FOUND";
                }
                writer.println("{\"status\":\"fail\",\"reason\":\"" + reason
                        + "\",\"method\":\"none\"}");
                return;
            }
            if (!snapshot && NodeCacheManager.currentEpoch() != epoch) {
                // 遍历期间 clearCache 发生代际变化：不返回已签发但未入缓存的预留 id。
                writer.println("{\"status\":\"ok\",\"nodes\":[]}");
                return;
            }

            StringBuilder response = new StringBuilder(nodesJson.length() + 32);
            response.append("{\"status\":\"ok\",\"nodes\":[").append(nodesJson).append("]}");
            writer.println(response.toString());
        });

        IpcCommandRegistry.CommandHandler editHandler = (action, cmd, writer, service) -> {
            String nodeId = cmd.optString("node_id", "");
            boolean ok = false;
            if (!nodeId.isEmpty()) {
                ok = NodeCacheManager.withNode(nodeId,
                        target -> performEdit(target, action, cmd), Boolean.FALSE);
            } else {
                List<AccessibilityWindowInfo> windows = service.getWindows();
                try {
                    if (windows != null) {
                        for (int i = windows.size() - 1; i >= 0; i--) {
                            AccessibilityWindowInfo window = windows.get(i);
                            if (window == null) continue;
                            AccessibilityNodeInfo root = window.getRoot();
                            if (root == null) continue;
                            try {
                                AccessibilityNodeInfo target =
                                        root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                                if (target != null) {
                                    try {
                                        ok = performEdit(target, action, cmd);
                                    } finally {
                                        AccessibilityNodes.recycle(target);
                                    }
                                    if (ok) break;
                                }
                            } finally {
                                AccessibilityNodes.recycle(root);
                            }
                        }
                    }
                } finally {
                    AccessibilityNodes.recycleWindows(windows);
                }
            }
            writer.println("{\"status\": \"" + (ok ? "ok" : "fail") + "\"}");
        };
        for (String editAction : new String[]{"copy", "cut", "select_all", "set_selection"}) {
            IpcCommandRegistry.register(editAction, editHandler);
        }

        IpcCommandRegistry.register("wait_for_query", (action, cmd, writer, service) -> {
            NodeCacheManager.onFindCall();
            JSONObject query = cmd.optJSONObject("query");
            int timeout = cmd.optInt("timeout", 5000);
            WaitTaskManager.startWaitTask(query, timeout, writer);
        });
        IpcCommandRegistry.register("click_by_id", (action, cmd, writer, service) -> {
            String nodeId = cmd.optString("node_id");
            boolean fallback = cmd.optBoolean("fallback", false);
            NodeCacheManager.ActionResult result =
                    NodeCacheManager.clickById(nodeId, service, fallback);
            if (result.ok) {
                writer.println("{\"status\":\"ok\",\"reason\":\"OK\",\"method\":\""
                        + result.method + "\"}");
            } else if (result.fallbackAllowed) {
                GestureManager.performClickForNode(result.x, result.y, writer);
            } else {
                writer.println("{\"status\":\"fail\",\"reason\":\"" + result.reason
                        + "\",\"method\":\"" + result.method + "\"}");
            }
        });
        IpcCommandRegistry.register("get_capabilities", (action, cmd, writer, service) -> {
            writer.println("{\"status\":\"ok\",\"features\":[\"center_in\",\"starts_with\","
                    + "\"ends_with\",\"snapshot\",\"action_reason\",\"node_refresh\","
                    + "\"node_release\",\"full_node_json\",\"pagination\",\"snapshot_fields\"]}");
        });
        IpcCommandRegistry.register("get_stats", (action, cmd, writer, service) -> {
            boolean reset = cmd.optBoolean("reset", false);
            JSONObject stats = NodeCacheManager.statsSnapshot(reset, WaitTaskManager.activeWaitCount());
            JSONObject response = new JSONObject();
            response.put("status", "ok");
            response.put("stats", stats);
            writer.println(response.toString());
        });
        IpcCommandRegistry.register("refresh_node", (action, cmd, writer, service) -> {
            String nodeId = cmd.optString("node_id");
            NodeCacheManager.NodeInfoResult result = NodeCacheManager.refreshNode(nodeId);
            if (result.ok) {
                writer.println("{\"status\":\"ok\",\"reason\":\"OK\",\"node\":"
                        + result.nodeJson + "}");
            } else {
                writer.println("{\"status\":\"fail\",\"reason\":\"" + result.reason
                        + "\",\"method\":\"none\"}");
            }
        });
        IpcCommandRegistry.register("is_node_valid", (action, cmd, writer, service) -> {
            String nodeId = cmd.optString("node_id");
            NodeCacheManager.NodeInfoResult result = NodeCacheManager.checkNodeValid(nodeId);
            if (result.ok) {
                writer.println("{\"status\":\"ok\",\"valid\":true,\"reason\":\"OK\"}");
            } else {
                writer.println("{\"status\":\"fail\",\"valid\":false,\"reason\":\""
                        + result.reason + "\"}");
            }
        });
        IpcCommandRegistry.register("release_node", (action, cmd, writer, service) -> {
            String nodeId = cmd.optString("node_id");
            if (NodeCacheManager.releaseNode(nodeId)) {
                writer.println("{\"status\":\"ok\",\"reason\":\"OK\"}");
            } else {
                String reason = NodeCacheManager.isIssuedNodeId(nodeId)
                        ? "NODE_EXPIRED" : "NODE_NOT_FOUND";
                writer.println("{\"status\":\"fail\",\"reason\":\"" + reason + "\"}");
            }
        });
        IpcCommandRegistry.register("dump_ai_context", (action, cmd, writer, service) -> {
            List<AccessibilityWindowInfo> windows = service.getWindows();
            String actionableNodes;
            try {
                actionableNodes = UiTreeDumper.dumpAllWindowsJson(windows);
            } finally {
                AccessibilityNodes.recycleWindows(windows);
            }
            StringBuilder response = new StringBuilder(actionableNodes.length() + 40);
            response.append("{\"status\":\"ok\",\"actionable_nodes\":")
                    .append(actionableNodes)
                    .append('}');
            writer.println(response.toString());
        });
        IpcCommandRegistry.register("gesture_click", (action, cmd, writer, service) -> {
            int x = cmd.optInt("x");
            int y = cmd.optInt("y");
            GestureManager.performClick(x, y, writer);
        });
        IpcCommandRegistry.register("gesture_long_press", (action, cmd, writer, service) -> {
            int x = cmd.optInt("x");
            int y = cmd.optInt("y");
            int duration = cmd.optInt("duration", 1000);
            GestureManager.performLongPress(x, y, duration, writer);
        });
        IpcCommandRegistry.register("gesture_swipe", (action, cmd, writer, service) -> {
            int x1 = cmd.optInt("x1");
            int y1 = cmd.optInt("y1");
            int x2 = cmd.optInt("x2");
            int y2 = cmd.optInt("y2");
            int duration = cmd.optInt("duration", 500);
            GestureManager.performSwipe(x1, y1, x2, y2, duration, writer);
        });
        IpcCommandRegistry.register("gesture_custom", (action, cmd, writer, service) -> {
            JSONArray points = cmd.optJSONArray("points");
            int duration = cmd.optInt("duration", 1000);
            GestureManager.performCustomGesture(points, duration, writer);
        });
        IpcCommandRegistry.register("gesture_advanced", (action, cmd, writer, service) -> {
            JSONArray strokes = cmd.optJSONArray("strokes");
            GestureManager.performAdvancedGesture(strokes, writer);
        });
        IpcCommandRegistry.register("global_action", (action, cmd, writer, service) -> {
            int actionCode = cmd.optInt("code");
            boolean success = service.performGlobalAction(actionCode);
            writer.println("{\"status\": \"" + (success ? "ok" : "fail") + "\"}");
        });
        IpcCommandRegistry.register("get_parent", (action, cmd, writer, service) -> {
            String nodeId = cmd.optString("node_id");
            StringBuilder parentJson = new StringBuilder();
            String[] failureReason = new String[1];
            Boolean nodeFound = NodeCacheManager.withNodeChecked(nodeId, node -> {
                AccessibilityNodeInfo parent = node.getParent();
                if (parent == null) return Boolean.TRUE;
                try {
                    int childCount = parent.getChildCount();
                    int index = findIndexInParent(parent);
                    String parentId = NodeCacheManager.cacheNode(parent);
                    String json;
                    try {
                        json = NodeMatcher.nodeJsonString(parent, parentId, 0, index, childCount);
                    } catch (Exception e) {
                        json = null;
                    }
                    if (json == null) {
                        if (parentId != null) NodeCacheManager.releaseNode(parentId);
                    } else {
                        parentJson.append(json);
                    }
                } finally {
                    AccessibilityNodes.recycle(parent);
                }
                return Boolean.TRUE;
            }, Boolean.FALSE, failureReason);
            if (!Boolean.TRUE.equals(nodeFound)) {
                String reason = failureReason[0];
                if (reason == null || NodeCacheManager.REASON_OK.equals(reason)) {
                    reason = NodeCacheManager.isIssuedNodeId(nodeId)
                            ? "NODE_EXPIRED" : "NODE_NOT_FOUND";
                }
                writer.println("{\"status\":\"fail\",\"reason\":\"" + reason
                        + "\",\"method\":\"none\"}");
                return;
            }
            if (parentJson.length() > 0) {
                writer.println("{\"status\":\"ok\",\"node\":" + parentJson + "}");
            } else {
                writer.println("{\"status\":\"ok\"}");
            }
        });
        IpcCommandRegistry.register("get_children", (action, cmd, writer, service) -> {
            String nodeId = cmd.optString("node_id");
            StringBuilder nodesJson = new StringBuilder();
            String[] failureReason = new String[1];
            Boolean found = NodeCacheManager.withNodeChecked(nodeId, node -> {
                int childCount = node.getChildCount();
                for (int i = 0; i < childCount; i++) {
                    AccessibilityNodeInfo child = node.getChild(i);
                    if (child == null) continue;
                    try {
                        int childCountOfChild = child.getChildCount();
                        String childId = NodeCacheManager.cacheNode(child);
                        String childJson = NodeMatcher.nodeJsonString(
                                child, childId, 1, i, childCountOfChild);
                        if (childJson == null) {
                            if (childId != null) NodeCacheManager.releaseNode(childId);
                            continue;
                        }
                        if (nodesJson.length() > 0) nodesJson.append(',');
                        nodesJson.append(childJson);
                    } catch (Exception ignored) {
                    } finally {
                        AccessibilityNodes.recycle(child);
                    }
                }
                return Boolean.TRUE;
            }, Boolean.FALSE, failureReason);
            if (Boolean.TRUE.equals(found)) {
                writer.println("{\"status\":\"ok\",\"nodes\":[" + nodesJson + "]}");
            } else {
                String reason = failureReason[0];
                if (reason == null || NodeCacheManager.REASON_OK.equals(reason)) {
                    reason = NodeCacheManager.isIssuedNodeId(nodeId)
                            ? "NODE_EXPIRED" : "NODE_NOT_FOUND";
                }
                writer.println("{\"status\":\"fail\",\"reason\":\"" + reason
                        + "\",\"method\":\"none\"}");
            }
        });
        IpcCommandRegistry.register("get_device_size", (action, cmd, writer, service) -> {
            android.util.DisplayMetrics metrics = android.content.res.Resources.getSystem().getDisplayMetrics();
            JSONObject response = new JSONObject();
            response.put("status", "ok");
            response.put("width", metrics.widthPixels);
            response.put("height", metrics.heightPixels);
            writer.println(response.toString());
        });
        IpcCommandRegistry.register("vibrate", (action, cmd, writer, service) -> {
            int duration = cmd.optInt("duration", 500);
            if (service != null) {
                android.os.Vibrator vibrator = (android.os.Vibrator) service.context().getSystemService(android.content.Context.VIBRATOR_SERVICE);
                if (vibrator != null && vibrator.hasVibrator()) {
                    vibrator.vibrate(android.os.VibrationEffect.createOneShot(duration, android.os.VibrationEffect.DEFAULT_AMPLITUDE));
                }
            }
            writer.println("{\"status\": \"ok\"}");
        });
    }

    private static boolean performEdit(AccessibilityNodeInfo target, String action, JSONObject cmd) {
        try {
            switch (action) {
                case "copy":
                    return target.performAction(AccessibilityNodeInfo.ACTION_COPY);
                case "cut":
                    return target.performAction(AccessibilityNodeInfo.ACTION_CUT);
                case "select_all":
                    return target.performAction(AccessibilityNodeInfo.ACTION_SELECT);
                case "set_selection":
                    Bundle args = new Bundle();
                    args.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT,
                            cmd.optInt("start", 0));
                    args.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT,
                            cmd.optInt("end", 0));
                    return target.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args);
                default:
                    return false;
            }
        } catch (Exception e) {
            return false;
        }
    }

    // snapshot=true 时把顶层 fields JSONArray 转为 String[]；snapshot=false / 缺失 / null / 空数组
    // 返回 null（NodeMatcher 约定 null/空=输出全部字段）。
    private static String[] parseSnapshotFields(JSONObject cmd, boolean snapshot) {
        if (!snapshot) return null;
        JSONArray fieldsArray = cmd.optJSONArray("fields");
        if (fieldsArray == null || fieldsArray.length() == 0) return null;
        String[] fields = new String[fieldsArray.length()];
        for (int i = 0; i < fields.length; i++) {
            Object value = fieldsArray.opt(i);
            fields[i] = value instanceof String ? (String) value : null;
        }
        return fields;
    }

    // 尽量通过祖父节点的子列表 equals 匹配 parent 在祖父中的下标；失败返回 0。
    // 自己获取的 grandparent / sibling 节点都在 finally 中回收，不回收传入的 parent。
    private static int findIndexInParent(AccessibilityNodeInfo parent) {
        AccessibilityNodeInfo grandparent = null;
        try {
            grandparent = parent.getParent();
            if (grandparent == null) return 0;
            int count = grandparent.getChildCount();
            for (int i = 0; i < count; i++) {
                AccessibilityNodeInfo sibling = null;
                try {
                    sibling = grandparent.getChild(i);
                    if (sibling != null && sibling.equals(parent)) return i;
                } catch (Exception ignored) {
                } finally {
                    AccessibilityNodes.recycle(sibling);
                }
            }
        } catch (Exception ignored) {
        } finally {
            AccessibilityNodes.recycle(grandparent);
        }
        return 0;
    }
}
