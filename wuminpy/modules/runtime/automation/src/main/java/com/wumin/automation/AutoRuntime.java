package com.wumin.automation;

import android.accessibilityservice.AccessibilityService;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/**
 * Stable entry point for hosts that consume the automation runtime.
 *
 * Keep app/template code depending on this facade instead of concrete service
 * and manager classes. That gives us room to split auto into api/service/runtime
 * modules later without touching every host feature.
 */
public final class AutoRuntime {
    private AutoRuntime() {
    }

    public static Class<? extends AccessibilityService> accessibilityServiceClass() {
        return PythonAccessibilityService.class;
    }

    public static boolean isServiceConnected() {
        return AccessibilityBridges.isConnected();
    }

    public static String getForegroundPackage() {
        AccessibilityBridge service = AccessibilityBridges.current();
        if (service == null) {
            return "";
        }

        List<AccessibilityWindowInfo> windows = null;
        try {
            windows = service.getWindows();
            if (windows == null) {
                return "";
            }
            for (int i = windows.size() - 1; i >= 0; i--) {
                AccessibilityWindowInfo window = windows.get(i);
                if (window == null) {
                    continue;
                }
                AccessibilityNodeInfo root = null;
                try {
                    root = window.getRoot();
                    if (root != null && root.getPackageName() != null) {
                        return root.getPackageName().toString();
                    }
                } finally {
                    if (root != null) {
                        root.recycle();
                    }
                }
            }
        } catch (Exception ignored) {
        } finally {
            AccessibilityNodes.recycleWindows(windows);
        }
        return "";
    }

    public static JSONObject dumpFullTreeForVSCode() {
        AccessibilityBridge service = AccessibilityBridges.current();
        if (service == null) {
            return null;
        }
        List<AccessibilityWindowInfo> windows = service.getWindows();
        try {
            return UiTreeDumper.dumpFullTreeForVSCode(windows);
        } finally {
            AccessibilityNodes.recycleWindows(windows);
        }
    }

    /** 原生遍历窗口树直接收集 ui_text 的扁平文字 lines；service 为空返回空数组。 */
    public static JSONArray collectAgentText(String packageFilter) {
        AccessibilityBridge service = AccessibilityBridges.current();
        if (service == null) {
            return new JSONArray();
        }
        List<AccessibilityWindowInfo> windows = service.getWindows();
        try {
            return UiTreeDumper.collectAgentText(windows, packageFilter);
        } finally {
            AccessibilityNodes.recycleWindows(windows);
        }
    }

    /** 原生遍历查找 (px, py) 所在的命中节点（DFS 顺序最后一个命中），返回其 agent 子树；无命中或 service 为空返回 null。 */
    public static JSONObject dumpAgentNodeAt(int px, int py) {
        AccessibilityBridge service = AccessibilityBridges.current();
        if (service == null) {
            return null;
        }
        List<AccessibilityWindowInfo> windows = service.getWindows();
        try {
            return UiTreeDumper.dumpAgentNodeAt(windows, px, py);
        } finally {
            AccessibilityNodes.recycleWindows(windows);
        }
    }

    /**
     * 原生遍历搜索节点，等价旧 ui_find 的导树+包过滤+findHit：
     * 返回 {"node":agentNodeJSON,"clickable":agentNodeJSON}（clickable 与 node 同实例表示同一节点），
     * 无命中或 service 为空返回 null。
     */
    public static JSONObject findAgentHit(String text, boolean exact, int index, String packageFilter) {
        AccessibilityBridge service = AccessibilityBridges.current();
        if (service == null) {
            return null;
        }
        List<AccessibilityWindowInfo> windows = service.getWindows();
        try {
            return UiTreeDumper.findAgentHit(windows, text, exact, index, packageFilter);
        } finally {
            AccessibilityNodes.recycleWindows(windows);
        }
    }

    /**
     * 单遍原生遍历剪枝生成 ui_dump 的 windows 数组（等价旧 dumpAgentTree(max(1,maxNodes))+prune+uiDump
     * 的窗口与 truncated 逻辑）；truncatedOut 非空且长度>0 时写入截断标记。
     * service 为空时旧 uiDump 得到 windows=[] 且 truncated=false，这里保持一致。
     */
    public static JSONArray dumpAgentWindowsPruned(boolean interactiveOnly, int maxNodes,
                                                   String packageFilter, boolean[] truncatedOut) {
        AccessibilityBridge service = AccessibilityBridges.current();
        if (service == null) {
            if (truncatedOut != null && truncatedOut.length > 0) {
                truncatedOut[0] = false;
            }
            return new JSONArray();
        }
        List<AccessibilityWindowInfo> windows = service.getWindows();
        try {
            return UiTreeDumper.dumpAgentWindowsPruned(windows, interactiveOnly, maxNodes,
                    packageFilter, truncatedOut);
        } finally {
            AccessibilityNodes.recycleWindows(windows);
        }
    }

    public static void performClick(int x, int y) {
        GestureManager.performClick(x, y, null);
    }

    public static void performSwipe(int startX, int startY, int endX, int endY, int durationMs) {
        GestureManager.performSwipe(startX, startY, endX, endY, durationMs, null);
    }

    public static void performBack() {
        GestureManager.performBack();
    }

    public static boolean startInspector(InspectorBridge.InspectorListener listener) {
        return InspectorBridge.start(listener);
    }

    public static boolean stopInspector() {
        return InspectorBridge.stop();
    }

    public static boolean isInspecting() {
        return InspectorBridge.isInspecting();
    }
}
