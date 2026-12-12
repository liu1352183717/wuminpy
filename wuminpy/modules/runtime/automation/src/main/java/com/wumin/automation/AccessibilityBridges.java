package com.wumin.automation;

import com.wumin.core.AppServices;

/** 无障碍能力的统一读取入口；服务未连接时返回 null。 */
public final class AccessibilityBridges {
    private AccessibilityBridges() {
    }

    public static AccessibilityBridge current() {
        return AppServices.find(AccessibilityBridge.class);
    }

    public static boolean isConnected() {
        return current() != null;
    }

    public static AccessibilityBridge require() {
        AccessibilityBridge bridge = current();
        if (bridge == null) throw new IllegalStateException("无障碍服务未连接");
        return bridge;
    }
}
