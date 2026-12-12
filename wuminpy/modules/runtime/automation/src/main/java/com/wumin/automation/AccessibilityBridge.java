package com.wumin.automation;

import android.content.Context;
import android.os.Handler;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;

import java.util.List;
import java.util.concurrent.Executor;

/**
 * 自动化模块需要的无障碍能力窄接口。
 * 调用方通过 ServiceRegistry 取接口，而不是直接抓 PythonAccessibilityService 单例，
 * 便于在 JVM 单测中用 fake 替换。
 */
public interface AccessibilityBridge {
    Context context();

    boolean performGlobalAction(int action);

    List<AccessibilityWindowInfo> getWindows();

    AccessibilityNodeInfo getRootInActiveWindow();

    boolean dispatchGesture(GestureDescription gesture,
                            AccessibilityService.GestureResultCallback callback, Handler handler);

    void takeScreenshot(int displayId, Executor executor,
                        AccessibilityService.TakeScreenshotCallback callback);
}
