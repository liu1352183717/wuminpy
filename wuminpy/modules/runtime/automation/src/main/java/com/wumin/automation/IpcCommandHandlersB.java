package com.wumin.automation;

import com.wumin.host.core.util.ProcessCompat;

import com.wumin.logger.AppLog;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.PrintWriter;
import java.util.List;

/** IPC 命令处理器：IpcCommandHandlersB（由注册表按 action 分发）。 */
final class IpcCommandHandlersB {
    private IpcCommandHandlersB() {}

    static void install() {
        IpcCommandRegistry.register("launch_app", (action, cmd, writer, service) -> {
            String packageName = cmd.optString("package_name");
            boolean ok = false;
            if (packageName != null && !packageName.isEmpty()) {
            try {
            android.content.Intent launchIntent = service.context().getApplicationContext().getPackageManager().getLaunchIntentForPackage(packageName);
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
            if (windows != null) {
            for (int i = windows.size() - 1; i >= 0 && !ok; i--) {
            AccessibilityNodeInfo root = windows.get(i).getRoot();
            if (root != null) {
            AccessibilityNodeInfo focused = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
            if (focused != null) {
            android.os.Bundle args = new android.os.Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
            ok = focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
            focused.recycle();
            }
            }
            }
            }
            }
            writer.println("{\"status\": \"" + (ok ? "ok" : "fail") + "\"}");
        });
        IpcCommandRegistry.register("set_text", (action, cmd, writer, service) -> {
            String nodeId = cmd.optString("node_id");
            String text = cmd.optString("text");
            boolean ok = false;
            if (nodeId != null && text != null) {
            AccessibilityNodeInfo node = NodeCacheManager.getNode(nodeId);
            if (node != null) {
            android.os.Bundle args = new android.os.Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
            ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
            }
            }
            writer.println("{\"status\": \"" + (ok ? "ok" : "fail") + "\"}");
        });
        IpcCommandRegistry.register("paste", (action, cmd, writer, service) -> {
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
            ok = target.performAction(AccessibilityNodeInfo.ACTION_PASTE);
            }
            writer.println("{\"status\": \"" + (ok ? "ok" : "fail") + "\"}");
        });
        IpcCommandRegistry.register("scroll_forward", (action, cmd, writer, service) -> {
            String nodeId = cmd.optString("node_id");
            boolean ok = false;
            if (nodeId != null) {
            AccessibilityNodeInfo node = NodeCacheManager.getNode(nodeId);
            if (node != null) ok = node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
            }
            writer.println("{\"status\": \"" + (ok ? "ok" : "fail") + "\"}");
        });
        IpcCommandRegistry.register("scroll_backward", (action, cmd, writer, service) -> {
            String nodeId = cmd.optString("node_id");
            boolean ok = false;
            if (nodeId != null) {
            AccessibilityNodeInfo node = NodeCacheManager.getNode(nodeId);
            if (node != null) ok = node.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
            }
            writer.println("{\"status\": \"" + (ok ? "ok" : "fail") + "\"}");
        });
        IpcCommandRegistry.register("long_click_by_id", (action, cmd, writer, service) -> {
            String nodeId = cmd.optString("node_id");
            boolean ok = false;
            if (nodeId != null) {
            AccessibilityNodeInfo node = NodeCacheManager.getNode(nodeId);
            if (node != null) ok = node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK);
            }
            writer.println("{\"status\": \"" + (ok ? "ok" : "fail") + "\"}");
        });
        IpcCommandRegistry.register("current_package", (action, cmd, writer, service) -> {
            JSONObject response = new JSONObject();
            response.put("status", "ok");
            List<AccessibilityWindowInfo> windows = service.getWindows();
            if (windows != null) {
            for (int i = windows.size() - 1; i >= 0; i--) {
            AccessibilityNodeInfo root = windows.get(i).getRoot();
            if (root != null && root.getPackageName() != null) {
            response.put("package", root.getPackageName().toString());
            if (windows.get(i).getType() == AccessibilityWindowInfo.TYPE_APPLICATION) {
            break;
            }
            }
            }
            }
            writer.println(response.toString());
        });
        IpcCommandRegistry.register("key_code", (action, cmd, writer, service) -> {
            int code = cmd.optInt("code", 0);
            boolean ok = false;
            if (code > 0) {
            // Android 全局动作：1=back 2=home 3=recents 4=notifications 5=quick 6=power 7=split
            if (code <= 7) {
            ok = service.performGlobalAction(code);
            } else {
            // 常见按键 → 全局动作映射
            int mapped = 0;
            if (code == 4) mapped = 1;          // KEYCODE_BACK
            else if (code == 3) mapped = 2;     // KEYCODE_HOME
            else if (code == 187) mapped = 3;   // KEYCODE_APP_SWITCH
            else if (code == 82) mapped = 4;    // KEYCODE_MENU → 通知栏
            if (mapped > 0) {
            ok = service.performGlobalAction(mapped);
            }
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
            android.os.PowerManager pm = (android.os.PowerManager) service.context().getSystemService(android.content.Context.POWER_SERVICE);
            if (pm != null) {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
            android.os.PowerManager.WakeLock wl = pm.newWakeLock(
            android.os.PowerManager.SCREEN_BRIGHT_WAKE_LOCK
            | android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP,
            "wumin_auto:wake_up");
            wl.acquire(1000);
            wl.release();
            }
            }
            writer.println("{\"status\": \"ok\"}");
            } catch (Exception e) {
            writer.println("{\"status\": \"fail\"}");
            }
        });
        IpcCommandRegistry.register("keep_screen_on", (action, cmd, writer, service) -> {
            boolean on = cmd.optBoolean("on", true);
            final boolean keepOn = on;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            try {
            if (keepOn) {
            service.getWindows(); // trigger anything to keep alive
            }
            } catch (Exception ignored) {}
            });
            writer.println("{\"status\": \"ok\"}");
        });
        IpcCommandRegistry.register("toast", (action, cmd, writer, service) -> {
            String msg = cmd.optString("message", "");
            int duration = cmd.optInt("duration", 0); // 0=short, 1=long
            final String toastMsg = msg;
            final int toastDur = duration == 1 ? android.widget.Toast.LENGTH_LONG : android.widget.Toast.LENGTH_SHORT;
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> {
            android.widget.Toast.makeText(service.context().getApplicationContext(), toastMsg, toastDur).show();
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
            boolean requested = InspectorBridge.start(null);
            if (requested) {
            writer.println("{\"status\": \"ok\"}");
            } else {
            writer.println("{\"status\": \"" + (InspectorBridge.isAvailable() ? "fail" : "unsupported") + "\"}");
            }
        });
        IpcCommandRegistry.register("stop_inspector", (action, cmd, writer, service) -> {
            boolean stopped = InspectorBridge.stop();
            if (stopped) {
            writer.println("{\"status\": \"ok\"}");
            } else {
            writer.println("{\"status\": \"" + (InspectorBridge.isAvailable() ? "fail" : "unsupported") + "\"}");
            }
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
            if (enabledServices != null && enabledServices.toLowerCase()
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
            writer.println("{\"status\": \"fail\", \"msg\": \"" + e.getMessage() + "\"}");
            }
            } else {
            writer.println("{\"status\": \"fail\", \"msg\": \"无障碍服务未运行\"}");
            }
        });
    }
}
