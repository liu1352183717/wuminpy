package com.wumin.automation;

import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.List;

/** Shared ownership helpers for Android accessibility node and window handles. */
final class AccessibilityNodes {
    private AccessibilityNodes() {
    }

    static void recycle(AccessibilityNodeInfo node) {
        if (node == null) return;
        try {
            node.recycle();
        } catch (Exception ignored) {
        }
    }

    static void recycleWindows(List<AccessibilityWindowInfo> windows) {
        if (windows == null) return;
        for (AccessibilityWindowInfo window : windows) {
            if (window == null) continue;
            try {
                window.recycle();
            } catch (Exception ignored) {
            }
        }
    }
}
