package com.wumin.automation;

import android.accessibilityservice.AccessibilityService;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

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

        try {
            List<AccessibilityWindowInfo> windows = service.getWindows();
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
        }
        return "";
    }

    public static JSONObject dumpFullTreeForVSCode() {
        AccessibilityBridge service = AccessibilityBridges.current();
        if (service == null) {
            return null;
        }
        return UiTreeDumper.dumpFullTreeForVSCode(service.getWindows());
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
