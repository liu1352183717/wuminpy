package com.wumin.automation;

import com.wumin.host.core.util.ProcessCompat;
import com.wumin.logger.AppLog;

import android.accessibilityservice.AccessibilityService;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;
import java.util.Locale;

/** IPC 命令处理器：IpcCommandHandlersB（由注册表按 action 分发）。 */
final class IpcCommandHandlersB {
    private IpcCommandHandlersB() {}

    private static final Object KEEP_SCREEN_LOCK = new Object();
    private static android.os.PowerManager.WakeLock keepScreenWakeLock;

    // on=true 幂等获取屏幕常亮锁（STAY_ON/SCREEN_BRIGHT，setReferenceCounted(false)）；
    // on=false 幂等释放。无 PowerManager/权限异常/获取失败返回 false，不向主线程投递阻塞操作。
    private static boolean setKeepScreenOn(android.content.Context context, boolean on) {
        synchronized (KEEP_SCREEN_LOCK) {
            try {
                if (on) {
                    if (keepScreenWakeLock != null && keepScreenWakeLock.isHeld()) return true;
                    if (keepScreenWakeLock == null) {
                        if (context == null) return false;
                        android.content.Context app = context.getApplicationContext();
                        android.content.Context ctx = app != null ? app : context;
                        android.os.PowerManager pm = (android.os.PowerManager) ctx.getSystemService(
                                android.content.Context.POWER_SERVICE);
                        if (pm == null) return false;
                        android.os.PowerManager.WakeLock lock = pm.newWakeLock(
                                android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK,
                                "wumin.auto:keep_screen_on");
                        lock.setReferenceCounted(false);
                        keepScreenWakeLock = lock;
                    }
                    keepScreenWakeLock.acquire();
                    return true;
                }
                android.os.PowerManager.WakeLock lock = keepScreenWakeLock;
                keepScreenWakeLock = null;
                if (lock == null) return true;
                try {
                    if (lock.isHeld()) lock.release();
                } catch (Exception e) {
                    keepScreenWakeLock = lock;
                    return false;
                }
                return true;
            } catch (Exception e) {
                if (on) {
                    android.os.PowerManager.WakeLock lock = keepScreenWakeLock;
                    keepScreenWakeLock = null;
                    if (lock != null) {
                        try {
                            if (lock.isHeld()) lock.release();
                        } catch (Exception ignored) {
                        }
                    }
                }
                return false;
            }
        }
    }

    /** 无障碍服务解绑/销毁时幂等释放静态常亮 WakeLock，不抛异常。 */
    public static void releaseKeepScreenOn() {
        synchronized (KEEP_SCREEN_LOCK) {
            android.os.PowerManager.WakeLock lock = keepScreenWakeLock;
            keepScreenWakeLock = null;
            if (lock == null) return;
            try {
                if (lock.isHeld()) lock.release();
            } catch (Throwable ignored) {
            }
        }
    }

    static void install() {
        IpcCommandRegistry.register("launch_app", (action, cmd, writer, service) -> {
            String packageName = cmd.optString("package_name");
            boolean ok = false;
            if (packageName != null && !packageName.isEmpty()) {
                try {
                    android.content.Intent launchIntent = service.context().getApplicationContext()
                            .getPackageManager().getLaunchIntentForPackage(packageName);
                    if (launchIntent != null) {
                        launchIntent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                        service.context().getApplicationContext().startActivity(launchIntent);
                        ok = true;
                    }
                } catch (Exception e) {
                    AppLog.e("IPC", "launch_app failed", e);
                }
            }
            writer.println("{\"status\": \"" + (ok ? "ok" : "fail") + "\"}");
        });
        IpcCommandRegistry.register("input_text", (action, cmd, writer, service) -> {
            String text = cmd.optString("text");
            boolean ok = false;
            if (text != null) {
                List<AccessibilityWindowInfo> windows = service.getWindows();
                try {
                    if (windows != null) {
                        for (int i = windows.size() - 1; i >= 0 && !ok; i--) {
                            AccessibilityWindowInfo window = windows.get(i);
                            if (window == null) continue;
                            AccessibilityNodeInfo root = window.getRoot();
                            if (root == null) continue;
                            AccessibilityNodeInfo focused = null;
                            try {
                                focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                                if (focused != null) {
                                    android.os.Bundle args = new android.os.Bundle();
                                    args.putCharSequence(
                                            AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                                            text);
                                    ok = focused.performAction(
                                            AccessibilityNodeInfo.ACTION_SET_TEXT, args);
                                }
                            } finally {
                                AccessibilityNodes.recycle(focused);
                                AccessibilityNodes.recycle(root);
                            }
                        }
                    }
                } finally {
                    AccessibilityNodes.recycleWindows(windows);
                }
            }
            writer.println("{\"status\": \"" + (ok ? "ok" : "fail") + "\"}");
        });
        IpcCommandRegistry.register("set_text", (action, cmd, writer, service) -> {
            String nodeId = cmd.optString("node_id");
            String text = cmd.optString("text");
            boolean ok = false;
            if (nodeId != null && text != null) {
                final String value = text;
                ok = NodeCacheManager.withNode(nodeId, node -> {
                    android.os.Bundle args = new android.os.Bundle();
                    args.putCharSequence(
                            AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value);
                    return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
                }, Boolean.FALSE);
            }
            writer.println("{\"status\": \"" + (ok ? "ok" : "fail") + "\"}");
        });
        IpcCommandRegistry.register("paste", (action, cmd, writer, service) -> {
            String nodeId = cmd.optString("node_id", "");
            boolean ok = false;
            if (!nodeId.isEmpty()) {
                ok = NodeCacheManager.withNode(nodeId,
                        node -> node.performAction(AccessibilityNodeInfo.ACTION_PASTE),
                        Boolean.FALSE);
            } else {
                List<AccessibilityWindowInfo> windows = service.getWindows();
                try {
                    if (windows != null) {
                        for (int i = windows.size() - 1; i >= 0; i--) {
                            AccessibilityWindowInfo window = windows.get(i);
                            if (window == null) continue;
                            AccessibilityNodeInfo root = window.getRoot();
                            if (root == null) continue;
                            AccessibilityNodeInfo target = null;
                            try {
                                target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
                                if (target != null) {
                                    ok = target.performAction(AccessibilityNodeInfo.ACTION_PASTE);
                                    if (ok) break;
                                }
                            } finally {
                                AccessibilityNodes.recycle(target);
                                AccessibilityNodes.recycle(root);
                            }
                        }
                    }
                } finally {
                    AccessibilityNodes.recycleWindows(windows);
                }
            }
            writer.println("{\"status\": \"" + (ok ? "ok" : "fail") + "\"}");
        });
        IpcCommandRegistry.register("scroll_forward", (action, cmd, writer, service) -> {
            String nodeId = cmd.optString("node_id");
            boolean ok = nodeId != null && NodeCacheManager.withNode(nodeId,
                    node -> node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD),
                    Boolean.FALSE);
            writer.println("{\"status\": \"" + (ok ? "ok" : "fail") + "\"}");
        });
        IpcCommandRegistry.register("scroll_backward", (action, cmd, writer, service) -> {
            String nodeId = cmd.optString("node_id");
            boolean ok = nodeId != null && NodeCacheManager.withNode(nodeId,
                    node -> node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD),
                    Boolean.FALSE);
            writer.println("{\"status\": \"" + (ok ? "ok" : "fail") + "\"}");
        });
        IpcCommandRegistry.register("long_click_by_id", (action, cmd, writer, service) -> {
            String nodeId = cmd.optString("node_id");
            boolean fallback = cmd.optBoolean("fallback", false);
            NodeCacheManager.ActionResult result =
                    NodeCacheManager.longClickById(nodeId, service, fallback);
            if (result.ok) {
                writer.println("{\"status\":\"ok\",\"reason\":\"OK\",\"method\":\""
                        + result.method + "\"}");
            } else if (result.fallbackAllowed) {
                GestureManager.performLongPressForNode(result.x, result.y, 800, writer);
            } else {
                writer.println("{\"status\":\"fail\",\"reason\":\"" + result.reason
                        + "\",\"method\":\"" + result.method + "\"}");
            }
        });
        IpcCommandRegistry.register("current_package", (action, cmd, writer, service) -> {
            JSONObject response = new JSONObject();
            response.put("status", "ok");
            boolean fast = cmd.optBoolean("fast", false);
            if (fast) {
                AccessibilityNodeInfo root = service.getRootInActiveWindow();
                if (root != null) {
                    try {
                        if (root.getPackageName() != null) {
                            response.put("package", root.getPackageName().toString());
                        }
                    } finally {
                        AccessibilityNodes.recycle(root);
                    }
                }
            }
            if (!response.has("package")) {
                List<AccessibilityWindowInfo> windows = service.getWindows();
                try {
                    if (windows != null) {
                        for (int i = windows.size() - 1; i >= 0; i--) {
                            AccessibilityWindowInfo window = windows.get(i);
                            if (window == null) continue;
                            int type = window.getType();
                            if (type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY
                                    || type == AccessibilityWindowInfo.TYPE_INPUT_METHOD
                                    || type == AccessibilityWindowInfo.TYPE_SYSTEM) continue;
                            AccessibilityNodeInfo root = window.getRoot();
                            if (root == null) continue;
                            try {
                                if (root.getPackageName() != null) {
                                    response.put("package", root.getPackageName().toString());
                                    if (type == AccessibilityWindowInfo.TYPE_APPLICATION) break;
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
            writer.println(response.toString());
        });
        IpcCommandRegistry.register("key_code", (action, cmd, writer, service) -> {
            int code = cmd.optInt("code", 0);
            boolean ok = false;
            if (code > 0) {
                // 仅把明确的 Android KeyEvent code 映射到 GLOBAL_ACTION_*，不再把裸 code 当作 global_action id。
                int globalAction = 0;
                if (code == 3) globalAction = AccessibilityService.GLOBAL_ACTION_HOME;        // HOME(2)
                else if (code == 4) globalAction = AccessibilityService.GLOBAL_ACTION_BACK;   // BACK(1)
                else if (code == 187) globalAction = AccessibilityService.GLOBAL_ACTION_RECENTS; // RECENTS(3)
                else if (code == 82) globalAction = AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS; // NOTIFICATIONS(4)
                if (globalAction != 0) {
                    ok = service.performGlobalAction(globalAction);
                }
                if (!ok) {
                    // 兜底：shell 注入（Android 16 上普通 App 无 INJECT_EVENTS，通常会失败）
                    try {
                        Process p = Runtime.getRuntime().exec("input keyevent " + code);
                        boolean finished = ProcessCompat.waitFor(p, 1200);
                        ok = finished && p.exitValue() == 0;
                    } catch (Throwable ignored) {
                        ok = false;
                    }
                }
            }
            writer.println("{\"status\": \"" + (ok ? "ok" : "fail") + "\"}");
        });
        IpcCommandRegistry.register("wake_up", (action, cmd, writer, service) -> {
            try {
                android.os.PowerManager pm = (android.os.PowerManager) service.context()
                        .getSystemService(android.content.Context.POWER_SERVICE);
                if (pm != null) {
                    android.os.PowerManager.WakeLock wl = pm.newWakeLock(
                            android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK
                                    | android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP,
                            "wumin.auto:wake_up");
                    wl.acquire(1000);
                    wl.release();
                }
                writer.println("{\"status\": \"ok\"}");
            } catch (Exception e) {
                writer.println("{\"status\": \"fail\"}");
            }
        });
        IpcCommandRegistry.register("keep_screen_on", (action, cmd, writer, service) -> {
            boolean on = cmd.optBoolean("on", true);
            boolean ok;
            try {
                ok = setKeepScreenOn(service != null ? service.context() : null, on);
            } catch (Exception e) {
                ok = false;
            }
            writer.println("{\"status\": \"" + (ok ? "ok" : "fail") + "\"}");
        });
        IpcCommandRegistry.register("toast", (action, cmd, writer, service) -> {
            String msg = cmd.optString("message", "");
            int duration = cmd.optInt("duration", 0); // 0=short, 1=long
            final String toastMsg = msg;
            final int toastDur = duration == 1
                    ? android.widget.Toast.LENGTH_LONG : android.widget.Toast.LENGTH_SHORT;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
                android.widget.Toast.makeText(
                        service.context().getApplicationContext(), toastMsg, toastDur).show();
            });
            writer.println("{\"status\": \"ok\"}");
        });
        IpcCommandRegistry.register("take_screenshot", (action, cmd, writer, service) -> {
            String savePath = cmd.optString("save_path", "");
            boolean ok = false;
            if (!savePath.isEmpty()) {
                try {
                    byte[] png = ScreenCapture.capturePng(5000);
                    if (png != null && png.length > 0) {
                        java.io.File file = new java.io.File(savePath);
                        java.io.File parent = file.getParentFile();
                        if (parent != null) parent.mkdirs();
                        try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
                            out.write(png);
                        }
                        ok = file.length() > 0;
                    }
                } catch (Exception e) {
                    AppLog.e("IPC", "take_screenshot failed", e);
                }
            }
            writer.println("{\"status\": \"" + (ok ? "ok" : "fail") + "\"}");
        });
        IpcCommandRegistry.register("start_inspector", (action, cmd, writer, service) -> {
            boolean started = InspectorBridge.startAndWait(null, 3000);
            if (started) {
                writer.println("{\"status\": \"ok\"}");
            } else {
                writer.println("{\"status\": \""
                        + (InspectorBridge.isAvailable() ? "fail" : "unsupported") + "\"}");
            }
        });
        IpcCommandRegistry.register("stop_inspector", (action, cmd, writer, service) -> {
            boolean stopped = InspectorBridge.stopAndWait(3000);
            if (stopped) {
                writer.println("{\"status\": \"ok\"}");
            } else {
                writer.println("{\"status\": \""
                        + (InspectorBridge.isAvailable() ? "fail" : "unsupported") + "\"}");
            }
        });
        IpcCommandRegistry.register("is_inspector_active", (action, cmd, writer, service) -> {
            JSONObject response = new JSONObject();
            response.put("status", "ok");
            response.put("active", InspectorBridge.isInspecting());
            response.put("available", InspectorBridge.isAvailable());
            writer.println(response.toString());
        });
        IpcCommandRegistry.register("check_accessibility", (action, cmd, writer, service) -> {
            JSONObject response = new JSONObject();
            response.put("status", "ok");
            response.put("service_running", service != null);
            boolean enabled = false;
            if (service != null) {
                try {
                    String enabledServices = android.provider.Settings.Secure.getString(
                            service.context().getContentResolver(),
                            android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
                    if (enabledServices != null && enabledServices.toLowerCase(Locale.ROOT)
                            .contains("pythonaccessibilityservice")) {
                        enabled = true;
                    }
                } catch (Exception e) {
                    response.put("check_error", e.getMessage());
                }
            }
            response.put("enabled", enabled);
            writer.println(response.toString());
        });
        IpcCommandRegistry.register("open_accessibility_settings", (action, cmd, writer, service) -> {
            if (service != null) {
                try {
                    android.content.Intent intent = new android.content.Intent(
                            android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS);
                    intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK);
                    service.context().getApplicationContext().startActivity(intent);
                    writer.println("{\"status\": \"ok\"}");
                } catch (Exception e) {
                    JSONObject response = new JSONObject();
                    response.put("status", "fail");
                    response.put("msg", e.getMessage());
                    writer.println(response.toString());
                }
            } else {
                JSONObject response = new JSONObject();
                response.put("status", "fail");
                response.put("msg", "无障碍服务未运行");
                writer.println(response.toString());
            }
        });
    }
}
