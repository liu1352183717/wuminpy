package com.wumin.automation;

import com.wumin.logger.AppLog;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.PrintWriter;
import java.util.List;

/** IPC 命令处理器：IpcCommandHandlersA（由注册表按 action 分发）。 */
final class IpcCommandHandlersA {
    private IpcCommandHandlersA() {}

    static void install() {
        IpcCommandRegistry.register("find_and_click", (action, cmd, writer, service) -> {
            String text = cmd.optString("text");
            boolean success = false;
            List<AccessibilityWindowInfo> windows = service.getWindows();
            if (windows != null) {
            for (int i = windows.size() - 1; i >= 0; i--) {
            AccessibilityNodeInfo root = windows.get(i).getRoot();
            if (root != null) {
            List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByText(text);
            if (!nodes.isEmpty()) {
            success = nodes.get(0).performAction(AccessibilityNodeInfo.ACTION_CLICK);
            break;
            }
            }
            }
            }
            writer.println("{\"status\": \"" + (success ? "ok" : "fail") + "\"}");
        });
        IpcCommandRegistry.register("find_nodes", (action, cmd, writer, service) -> {
            JSONObject query = cmd.optJSONObject("query");
            int limit = cmd.optInt("limit", 0);
            JSONArray matchedNodes = new JSONArray();
            
            List<AccessibilityWindowInfo> windows = service.getWindows();
            if (windows != null) {
            for (int i = windows.size() - 1; i >= 0; i--) {
            AccessibilityWindowInfo window = windows.get(i);
            if (window == null || window.getRoot() == null) continue;
            if (window.getType() == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) continue;
            
            NodeMatcher.findNodes(window.getRoot(), query, limit, matchedNodes);
            if (limit > 0 && matchedNodes.length() >= limit) break;
            }
            }
            
            JSONObject response = new JSONObject();
            response.put("status", "ok");
            response.put("nodes", matchedNodes);
            writer.println(response.toString());
        });
        IpcCommandRegistry.register("get_events", (action, cmd, writer, service) -> {
            long since = cmd.optLong("since", 0);
            int limit = cmd.optInt("limit", 100);
            JSONObject response = new JSONObject();
            response.put("status", "ok");
            response.put("events", PythonAccessibilityService.eventsSince(since, limit));
            response.put("last", PythonAccessibilityService.lastEventSeq());
            writer.println(response.toString());
        });
        IpcCommandRegistry.register("find_children_nodes", (action, cmd, writer, service) -> {
            String nodeId = cmd.optString("node_id");
            JSONObject query = cmd.optJSONObject("query");
            int limit = cmd.optInt("limit", 0);
            JSONArray matchedNodes = new JSONArray();
            AccessibilityNodeInfo root = NodeCacheManager.getNode(nodeId);
            if (root != null) {
            NodeMatcher.findNodes(root, query, limit, matchedNodes);
            }
            JSONObject response = new JSONObject();
            response.put("status", "ok");
            response.put("nodes", matchedNodes);
            writer.println(response.toString());
        });
        IpcCommandRegistry.register("copy", (action, cmd, writer, service) -> {
            String nodeId = cmd.optString("node_id", "");
            boolean ok = false;
            AccessibilityNodeInfo target = null;
            if (!nodeId.isEmpty()) {
            target = NodeCacheManager.getNode(nodeId);
            } else {
            List<AccessibilityWindowInfo> windows = service.getWindows();
            if (windows != null) {
            for (int i = windows.size() - 1; i >= 0; i--) {
            AccessibilityNodeInfo root = windows.get(i).getRoot();
            if (root != null) {
            target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (target != null) break;
            }
            }
            }
            }
            if (target != null) {
            switch (action) {
            case "copy":
            ok = target.performAction(AccessibilityNodeInfo.ACTION_COPY);
            break;
            case "cut":
            ok = target.performAction(AccessibilityNodeInfo.ACTION_CUT);
            break;
            case "select_all":
            ok = target.performAction(AccessibilityNodeInfo.ACTION_SELECT);
            break;
            case "set_selection":
            android.os.Bundle args = new android.os.Bundle();
            args.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT,
            cmd.optInt("start", 0));
            args.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT,
            cmd.optInt("end", 0));
            ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args);
            break;
            }
            }
            writer.println("{\"status\": \"" + (ok ? "ok" : "fail") + "\"}");
        });
        IpcCommandRegistry.register("cut", (action, cmd, writer, service) -> {
            String nodeId = cmd.optString("node_id", "");
            boolean ok = false;
            AccessibilityNodeInfo target = null;
            if (!nodeId.isEmpty()) {
            target = NodeCacheManager.getNode(nodeId);
            } else {
            List<AccessibilityWindowInfo> windows = service.getWindows();
            if (windows != null) {
            for (int i = windows.size() - 1; i >= 0; i--) {
            AccessibilityNodeInfo root = windows.get(i).getRoot();
            if (root != null) {
            target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (target != null) break;
            }
            }
            }
            }
            if (target != null) {
            switch (action) {
            case "copy":
            ok = target.performAction(AccessibilityNodeInfo.ACTION_COPY);
            break;
            case "cut":
            ok = target.performAction(AccessibilityNodeInfo.ACTION_CUT);
            break;
            case "select_all":
            ok = target.performAction(AccessibilityNodeInfo.ACTION_SELECT);
            break;
            case "set_selection":
            android.os.Bundle args = new android.os.Bundle();
            args.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT,
            cmd.optInt("start", 0));
            args.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT,
            cmd.optInt("end", 0));
            ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args);
            break;
            }
            }
            writer.println("{\"status\": \"" + (ok ? "ok" : "fail") + "\"}");
        });
        IpcCommandRegistry.register("select_all", (action, cmd, writer, service) -> {
            String nodeId = cmd.optString("node_id", "");
            boolean ok = false;
            AccessibilityNodeInfo target = null;
            if (!nodeId.isEmpty()) {
            target = NodeCacheManager.getNode(nodeId);
            } else {
            List<AccessibilityWindowInfo> windows = service.getWindows();
            if (windows != null) {
            for (int i = windows.size() - 1; i >= 0; i--) {
            AccessibilityNodeInfo root = windows.get(i).getRoot();
            if (root != null) {
            target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (target != null) break;
            }
            }
            }
            }
            if (target != null) {
            switch (action) {
            case "copy":
            ok = target.performAction(AccessibilityNodeInfo.ACTION_COPY);
            break;
            case "cut":
            ok = target.performAction(AccessibilityNodeInfo.ACTION_CUT);
            break;
            case "select_all":
            ok = target.performAction(AccessibilityNodeInfo.ACTION_SELECT);
            break;
            case "set_selection":
            android.os.Bundle args = new android.os.Bundle();
            args.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT,
            cmd.optInt("start", 0));
            args.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT,
            cmd.optInt("end", 0));
            ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args);
            break;
            }
            }
            writer.println("{\"status\": \"" + (ok ? "ok" : "fail") + "\"}");
        });
        IpcCommandRegistry.register("set_selection", (action, cmd, writer, service) -> {
            String nodeId = cmd.optString("node_id", "");
            boolean ok = false;
            AccessibilityNodeInfo target = null;
            if (!nodeId.isEmpty()) {
            target = NodeCacheManager.getNode(nodeId);
            } else {
            List<AccessibilityWindowInfo> windows = service.getWindows();
            if (windows != null) {
            for (int i = windows.size() - 1; i >= 0; i--) {
            AccessibilityNodeInfo root = windows.get(i).getRoot();
            if (root != null) {
            target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (target != null) break;
            }
            }
            }
            }
            if (target != null) {
            switch (action) {
            case "copy":
            ok = target.performAction(AccessibilityNodeInfo.ACTION_COPY);
            break;
            case "cut":
            ok = target.performAction(AccessibilityNodeInfo.ACTION_CUT);
            break;
            case "select_all":
            ok = target.performAction(AccessibilityNodeInfo.ACTION_SELECT);
            break;
            case "set_selection":
            android.os.Bundle args = new android.os.Bundle();
            args.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT,
            cmd.optInt("start", 0));
            args.putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT,
            cmd.optInt("end", 0));
            ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, args);
            break;
            }
            }
            writer.println("{\"status\": \"" + (ok ? "ok" : "fail") + "\"}");
        });
        IpcCommandRegistry.register("wait_for_query", (action, cmd, writer, service) -> {
            JSONObject query = cmd.optJSONObject("query");
            int timeout = cmd.optInt("timeout", 5000);
            WaitTaskManager.startWaitTask(query, timeout, writer);
        });
        IpcCommandRegistry.register("click_by_id", (action, cmd, writer, service) -> {
            String nodeId = cmd.optString("node_id");
            boolean success = NodeCacheManager.clickNode(nodeId);
            writer.println("{\"status\": \"" + (success ? "ok" : "fail") + "\"}");
        });
        IpcCommandRegistry.register("dump_ai_context", (action, cmd, writer, service) -> {
            List<AccessibilityWindowInfo> windows = service.getWindows();
            JSONObject response = new JSONObject();
            response.put("status", "ok");
            response.put("actionable_nodes", UiTreeDumper.dumpAllWindows(windows));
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
            AccessibilityNodeInfo node = NodeCacheManager.getNode(nodeId);
            JSONObject response = new JSONObject();
            response.put("status", "ok");
            
            if (node != null && node.getParent() != null) {
            AccessibilityNodeInfo parent = node.getParent();
            JSONObject parentJson = new JSONObject();
            parentJson.put("id", NodeCacheManager.cacheNode(parent));
            parentJson.put("text", parent.getText() != null ? parent.getText().toString() : "");
            parentJson.put("desc", parent.getContentDescription() != null ? parent.getContentDescription().toString() : "");
            parentJson.put("class", parent.getClassName() != null ? parent.getClassName().toString() : "");
            response.put("node", parentJson);
            }
            writer.println(response.toString());
        });
        IpcCommandRegistry.register("get_children", (action, cmd, writer, service) -> {
            String nodeId = cmd.optString("node_id");
            AccessibilityNodeInfo node = NodeCacheManager.getNode(nodeId);
            JSONObject response = new JSONObject();
            response.put("status", "ok");
            JSONArray childrenArray = new JSONArray();
            
            if (node != null) {
            for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child != null) {
            JSONObject childJson = new JSONObject();
            childJson.put("id", NodeCacheManager.cacheNode(child));
            childJson.put("text", child.getText() != null ? child.getText().toString() : "");
            childJson.put("desc", child.getContentDescription() != null ? child.getContentDescription().toString() : "");
            childJson.put("class", child.getClassName() != null ? child.getClassName().toString() : "");
            childrenArray.put(childJson);
            }
            }
            }
            response.put("nodes", childrenArray);
            writer.println(response.toString());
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
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            vibrator.vibrate(android.os.VibrationEffect.createOneShot(duration, android.os.VibrationEffect.DEFAULT_AMPLITUDE));
            } else {
            vibrator.vibrate(duration);
            }
            }
            }
            writer.println("{\"status\": \"ok\"}");
        });
    }
}
