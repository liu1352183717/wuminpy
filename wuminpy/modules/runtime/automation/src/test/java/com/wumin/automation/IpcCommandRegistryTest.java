package com.wumin.automation;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Context;
import android.os.Handler;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import com.wumin.core.ServiceRegistry;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Executor;

import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

public class IpcCommandRegistryTest {
    private static final class FakeBridge implements AccessibilityBridge {
        @Override public Context context() { return null; }
        @Override public boolean performGlobalAction(int action) { return true; }
        @Override public List<AccessibilityWindowInfo> getWindows() { return Collections.emptyList(); }
        @Override public AccessibilityNodeInfo getRootInActiveWindow() { return null; }
        @Override public boolean dispatchGesture(GestureDescription gesture,
                AccessibilityService.GestureResultCallback callback, Handler handler) { return true; }
        @Override public void takeScreenshot(int displayId, Executor executor,
                AccessibilityService.TakeScreenshotCallback callback) { }
    }

    @Before
    public void setUp() {
        ServiceRegistry.INSTANCE.register(AccessibilityBridge.class, new FakeBridge());
    }

    @After
    public void tearDown() {
        ServiceRegistry.INSTANCE.unregister(AccessibilityBridge.class);
    }

    @Test
    public void unknownActionWritesErrorResponse() throws Exception {
        String response = handle(new JSONObject().put("action", "no_such_action"));
        JSONObject json = new JSONObject(response);
        assertEquals("error", json.getString("status"));
        assertTrue(json.getString("msg").contains("no_such_action"));
    }

    @Test
    public void handlerFailureWritesErrorResponse() throws Exception {
        IpcCommandRegistry.register("test_throw", (action, cmd, writer, service) -> {
            throw new IllegalStateException("boom");
        });
        String response = handle(new JSONObject().put("action", "test_throw"));
        JSONObject json = new JSONObject(response);
        assertEquals("error", json.getString("status"));
        assertTrue(json.getString("msg").contains("test_throw"));
    }

    private static String handle(JSONObject command) throws Exception {
        StringWriter out = new StringWriter();
        IpcCommandRegistry.handle(command, new PrintWriter(out, true));
        return out.toString().trim();
    }
}
