package com.wumin.automation.tool;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.List;
import java.util.Map;

import org.json.JSONArray;
import org.json.JSONObject;

import static com.wumin.automation.tool.AgentShellRuntime.*;
import static com.wumin.automation.tool.AgentUiTree.*;

import com.wumin.automation.AutoRuntime;
import com.wumin.automation.AccessibilityBridge;
import com.wumin.automation.AccessibilityBridges;
import com.wumin.automation.ScreenCapture;
import com.wumin.core.plugin.IPluginManager;
import com.wumin.core.plugin.PluginDescriptor;
import com.wumin.core.ServiceRegistry;
import com.wumin.logger.LogEntry;
import com.wumin.logger.LogManager;
import com.wumin.wuminpy.components.ComponentManager;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ClipboardManager;
import android.content.ClipData;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.os.Build;
import android.os.Bundle;
import com.wumin.logger.AppLog;
import android.view.accessibility.AccessibilityNodeInfo;

/**
 * App 工具集（MCP）。
 *
 * 设计要点：
 * - 所有工具返回 JSON；长任务走 job_* 异步接口，避免请求线程被卡住；
 * - 同步工具有硬超时上限；参数校验失败返回 -32602，内部错误 -32603；
 * - 统一通过 {@link #call} 分发，旧 REST 端点也复用同一实现，避免两套逻辑。
 */


import static com.wumin.automation.tool.AgentTools.*;

/**
 * UI 树：无障碍节点树的读取、裁剪、查找与输入动作。
 *
 * 从 AgentTools 拆出（原 3064 行）。这一族只处理「屏幕上的节点树」，
 * 不涉及截屏/OCR/视觉模型 —— 那些在 AgentVisionRuntime。
 *
 * 两者互不依赖：本族用到的 area() 是节点面积计算，只在本族内使用。
 */
final class AgentUiTree {

    private AgentUiTree() {
    }

    static JSONObject uiDump(String mode, int maxNodes, String packageFilter) throws Exception {
        boolean[] truncated = new boolean[]{false};
        JSONArray result = AutoRuntime.dumpAgentWindowsPruned(
                "interactive".equals(mode), Math.max(1, maxNodes), packageFilter, truncated);
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("foreground", safeForeground());
        o.put("mode", mode);
        o.put("windows", result);
        o.put("truncated", truncated[0]);
        return o;
    }

    static JSONObject uiText(String packageFilter) throws Exception {
        JSONArray lines = AutoRuntime.collectAgentText(packageFilter);
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("count", lines.length());
        o.put("lines", lines);
        return o;
    }

    static JSONObject uiFind(JSONObject a) throws Exception {
        String text = a.optString("text", "");
        if (text.isEmpty()) throw new ParamException("需要 text");
        boolean exact = a.optBoolean("exact", false);
        boolean click = a.optBoolean("click", false);
        boolean preferClickable = a.optBoolean("prefer_clickable", true);
        int index = Math.max(0, a.optInt("index", 0));
        String packageFilter = resolvePackageFilter(a.optString("package", "foreground"));
        long timeout = Math.min(MAX_FIND_WAIT_MS, Math.max(0, a.optLong("timeout_ms", 0)));
        long deadline = System.currentTimeMillis() + timeout;
        while (true) {
            JSONObject result = AutoRuntime.findAgentHit(text, exact, index, packageFilter);
            JSONObject hitNode = result == null ? null : result.optJSONObject("node");
            if (hitNode != null) {
                JSONObject hitClick = result.optJSONObject("clickable");
                Hit hit = new Hit(hitNode, hitClick == null ? hitNode : hitClick);
                JSONObject o = new JSONObject();
                o.put("ok", true);
                o.put("node", hit.node);
                JSONObject clickTarget = pickClickTarget(hit, preferClickable);
                if (clickTarget != hit.node) {
                    o.put("clickableNode", clickTarget);
                }
                JSONObject b = clickTarget.optJSONObject("bounds");
                if (b != null) {
                    int x = (b.optInt("left") + b.optInt("right")) / 2;
                    int y = (b.optInt("top") + b.optInt("bottom")) / 2;
                    o.put("x", x);
                    o.put("y", y);
                    if (click) {
                        AutoRuntime.performClick(x, y);
                        o.put("clicked", true);
                    }
                }
                return o;
            }
            if (System.currentTimeMillis() >= deadline) {
                JSONObject o = new JSONObject();
                o.put("ok", false);
                o.put("error", "not found: " + text);
                o.put("timeout_ms", timeout);
                return o;
            }
            Thread.sleep(200);
        }
    }

    static JSONObject uiWaitStable(long timeout, long stableMs) throws Exception {
        long deadline = System.currentTimeMillis() + Math.max(500, Math.min(MAX_FIND_WAIT_MS, timeout));
        String last = "";
        long stableSince = System.currentTimeMillis();
        while (System.currentTimeMillis() < deadline) {
            String hash = treeSignature();
            if (!hash.equals(last)) {
                last = hash;
                stableSince = System.currentTimeMillis();
            } else if (System.currentTimeMillis() - stableSince >= Math.max(100, stableMs)) {
                JSONObject o = new JSONObject();
                o.put("ok", true);
                o.put("stable", true);
                o.put("waited_ms", System.currentTimeMillis() - (deadline - timeout));
                return o;
            }
            Thread.sleep(100);
        }
        JSONObject o = new JSONObject();
        o.put("ok", false);
        o.put("stable", false);
        o.put("timeout_ms", timeout);
        return o;
    }

    private static String treeSignature() throws Exception {
        JSONArray lines = AutoRuntime.collectAgentText("");
        return lines.toString().hashCode() + ":" + (lines == null ? 0 : lines.length());
    }

    /** 选中点击目标：可点击祖先面积远大于文字节点时，改为点文字节点自身。 */
    static JSONObject pickClickTarget(Hit hit, boolean preferClickable) {
        if (!preferClickable || hit.click == null) return hit.node;
        double nodeArea = area(hit.node);
        double clickArea = area(hit.click);
        if (nodeArea > 0 && clickArea > nodeArea * 4) return hit.node;
        return hit.click;
    }

    private static double area(JSONObject node) {
        if (node == null) return 0;
        JSONObject b = node.optJSONObject("bounds");
        if (b == null) return 0;
        double w = b.optInt("right") - b.optInt("left");
        double h = b.optInt("bottom") - b.optInt("top");
        return Math.max(0, w) * Math.max(0, h);
    }

    static JSONObject uiNodeAt(int px, int py) throws Exception {
        JSONObject best = AutoRuntime.dumpAgentNodeAt(px, py);
        JSONObject o = new JSONObject();
        o.put("ok", best != null);
        if (best != null) o.put("node", best);
        else o.put("error", "该坐标没有节点");
        return o;
    }

    static JSONObject scroll(Context context, JSONObject a) throws Exception {
        String direction = a.optString("direction", "down");
        int ms = a.optInt("ms", 300);
        String until = a.optString("until_text", "");
        int maxTimes = Math.max(1, Math.min(20, a.optInt("max_times", 5)));

        android.util.DisplayMetrics dm = context.getResources().getDisplayMetrics();
        int w = dm.widthPixels, h = dm.heightPixels;
        int cx = w / 2, cy = h / 2;

        for (int i = 0; i < maxTimes; i++) {
            // 语义：direction 表示"要看哪个方向的内容"
            // down = 往下翻（手指上滑），up = 往上翻（手指下滑）
            int dx = 0, dy = 0;
            switch (direction) {
                case "up":
                    dy = h / 3;
                    break;
                case "left":
                    dx = w / 3;
                    break;
                case "right":
                    dx = -w / 3;
                    break;
                case "down":
                default:
                    dy = -h / 3;
            }
            AutoRuntime.performSwipe(cx, cy, cx + dx, cy + dy, Math.max(100, ms));
            Thread.sleep(350);
            if (!until.isEmpty()) {
                JSONObject result = AutoRuntime.findAgentHit(until, false, 0, "");
                JSONObject hit = result == null ? null : result.optJSONObject("node");
                if (hit != null) {
                    JSONObject o = ok("scrolled");
                    o.put("found", true);
                    o.put("times", i + 1);
                    o.put("node", hit);
                    return o;
                }
            }
        }
        JSONObject o = ok("scrolled");
        o.put("direction", direction);
        o.put("times", maxTimes);
        o.put("found", until.isEmpty());
        if (!until.isEmpty()) o.put("error", "滚动 " + maxTimes + " 次未找到: " + until);
        return o;
    }

    static JSONObject input(JSONObject a) throws Exception {
        String text = a.optString("text", "");
        boolean clear = a.optBoolean("clear", false);
        boolean submit = a.optBoolean("submit", false);
        String nodeText = a.optString("node_text", "");

        AccessibilityBridge service = AccessibilityBridges.require();
        AccessibilityNodeInfo root = service.getRootInActiveWindow();
        if (root == null) throw new IllegalStateException("拿不到活动窗口");

        AccessibilityNodeInfo target = null;
        if (!nodeText.isEmpty()) {
            java.util.List<AccessibilityNodeInfo> hits = root.findAccessibilityNodeInfosByText(nodeText);
            for (AccessibilityNodeInfo hit : hits) {
                if (target == null) {
                    AccessibilityNodeInfo editable = findEditable(hit, 0);
                    if (editable != null && editable != hit) {
                        target = editable;
                    } else if (editable == hit) {
                        target = hit;
                        hit = null; // 复用，不回收
                    }
                }
                if (hit != null) {
                    try {
                        hit.recycle();
                    } catch (Exception ignored) {
                    }
                }
            }
        }
        if (target == null) {
            target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT);
        }
        if (target == null) {
            root.recycle();
            throw new IllegalStateException("没有找到可输入的输入框");
        }

        boolean done;
        if (clear) {
            setText(target, "");
            Thread.sleep(80);
        }
        done = setText(target, text);
        boolean submitted = false;
        if (submit) {
            if (Build.VERSION.SDK_INT >= 30) {
                submitted = target.performAction(
                        AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.getId());
            }
        }
        target.recycle();
        root.recycle();
        return ok("input").put("done", done).put("submitted", submitted);
    }

    private static boolean setText(AccessibilityNodeInfo node, String text) {
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
        try {
            return node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
        } catch (Exception e) {
            return false;
        }
    }

    private static AccessibilityNodeInfo findEditable(AccessibilityNodeInfo node, int depth) {
        if (node == null || depth > 5) return null;
        if (node.isEditable()) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            AccessibilityNodeInfo found = findEditable(child, depth + 1);
            if (found != null) return found;
        }
        return null;
    }

    private static final class Hit {
        final JSONObject node;
        final JSONObject click;

        Hit(JSONObject node, JSONObject click) {
            this.node = node;
            this.click = click;
        }
    }

    static String resolvePackageFilter(String value) {
        if (value == null || value.isEmpty() || "all".equalsIgnoreCase(value)) return "";
        if ("foreground".equalsIgnoreCase(value)) return safeForeground();
        return value;
    }

    static JSONObject globalAction(int action, String name) throws Exception {
        AccessibilityBridge service = AccessibilityBridges.require();
        boolean done = service.performGlobalAction(action);
        return ok(name).put("done", done);
    }
}
