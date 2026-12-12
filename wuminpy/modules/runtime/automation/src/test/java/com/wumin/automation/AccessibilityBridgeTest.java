package com.wumin.automation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.os.Handler;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import com.wumin.core.ServiceRegistry;

import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class AccessibilityBridgeTest {
    private static final class FakeBridge implements AccessibilityBridge {
        int lastAction = -1;

        @Override public Context context() { return null; }
        @Override public boolean performGlobalAction(int action) { lastAction = action; return true; }
        @Override public List<AccessibilityWindowInfo> getWindows() { return Collections.emptyList(); }
        @Override public AccessibilityNodeInfo getRootInActiveWindow() { return null; }
        @Override public boolean dispatchGesture(GestureDescription gesture,
                AccessibilityService.GestureResultCallback callback, Handler handler) { return true; }
        @Override public void takeScreenshot(int displayId, Executor executor,
                AccessibilityService.TakeScreenshotCallback callback) { }
    }

    private FakeBridge fake;

    @Before
    public void setUp() {
        fake = new FakeBridge();
        ServiceRegistry.INSTANCE.register(AccessibilityBridge.class, fake);
    }

    @After
    public void tearDown() {
        ServiceRegistry.INSTANCE.unregister(AccessibilityBridge.class);
    }

    @Test
    public void connectionStateComesFromRegistry() {
        assertTrue(AutoRuntime.isServiceConnected());
        ServiceRegistry.INSTANCE.unregister(AccessibilityBridge.class);
        assertFalse(AutoRuntime.isServiceConnected());
    }

    @Test
    public void performBackDelegatesToBridge() {
        GestureManager.performBack();
        assertEquals(AccessibilityService.GLOBAL_ACTION_BACK, fake.lastAction);
    }

    @Test
    public void requireFailsClearlyWhenNoService() {
        ServiceRegistry.INSTANCE.unregister(AccessibilityBridge.class);
        try {
            AccessibilityBridges.require();
            fail("expected IllegalStateException");
        } catch (IllegalStateException expected) {
            assertTrue(expected.getMessage().contains("无障碍服务未连接"));
        }
    }
}
