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
import java.util.Locale;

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
        JSONObject tree = AutoRuntime.dumpFullTreeForVSCode();
        JSONArray windows = tree == null ? new JSONArray() : tree.optJSONArray("windows");
        JSONArray result = new JSONArray();
        int[] budget = new int[]{Math.max(1, maxNodes)};
        if (windows != null) {
            for (int i = 0; i < windows.length(); i++) {
                JSONObject w = windows.optJSONObject(i);
                if (w == null) continue;
                JSONObject pruned = prune(w.optJSONObject("root"), "interactive".equals(mode), budget);
                if (pruned == null) continue;
                if (!packageFilter.isEmpty()
                        && !packageFilter.equals(pruned.optString("packageName", ""))) {
                    continue;
                }
                JSONObject item = new JSONObject();
                item.put("windowType", w.optInt("windowType"));
                item.put("root", pruned);
                result.put(item);
            }
        }
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("foreground", safeForeground());
        o.put("mode", mode);
        o.put("windows", result);
        o.put("truncated", budget[0] <= 0);
        return o;
    }

    static JSONObject prune(JSONObject node, boolean interactiveOnly, int[] budget) throws Exception {
        if (node == null || budget[0] <= 0) return null;
        budget[0]--;
        String text = node.optString("text", "");
        String desc = node.optString("contentDescription", "");
        boolean clickable = node.optBoolean("clickable", false);
        boolean keep = !interactiveOnly || clickable || !text.isEmpty() || !desc.isEmpty();

        JSONArray kept = new JSONArray();
        JSONArray children = node.optJSONArray("children");
        if (children != null) {
            for (int i = 0; i < children.length(); i++) {
                JSONObject child = prune(children.optJSONObject(i), interactiveOnly, budget);
                if (child != null) kept.put(child);
            }
        }
        if (!keep && kept.length() == 0) return null;

        JSONObject out = new JSONObject();
        out.put("nodeId", node.optString("nodeId", ""));
        out.put("className", node.optString("className", ""));
        out.put("text", text);
        out.put("contentDescription", desc);
        out.put("resourceId", node.optString("resourceId", ""));
        out.put("packageName", node.optString("packageName", ""));
        out.put("clickable", clickable);
        out.put("scrollable", node.optBoolean("scrollable", false));
        out.put("editable", node.optBoolean("editable", false));
        JSONObject bounds = node.optJSONObject("bounds");
        if (bounds != null) out.put("bounds", bounds);
        if (kept.length() > 0) out.put("children", kept);
        return out;
    }

    static JSONObject uiText(String packageFilter) throws Exception {
        JSONArray lines = new JSONArray();
        collectText(AutoRuntime.dumpFullTreeForVSCode(), lines, packageFilter);
        JSONObject o = new JSONObject();
        o.put("ok", true);
        o.put("count", lines.length());
        o.put("lines", lines);
        return o;
    }

    private static void collectText(JSONObject tree, JSONArray out) throws Exception {
        collectText(tree, out, "");
    }

    private static void collectText(JSONObject tree, JSONArray out, String packageFilter) throws Exception {
        if (tree == null) return;
        JSONArray windows = tree.optJSONArray("windows");
        if (windows == null) return;
        for (int i = 0; i < windows.length(); i++) {
            JSONObject w = windows.optJSONObject(i);
            if (w != null) collectTextFrom(w.optJSONObject("root"), out, packageFilter);
        }
    }

    private static void collectTextFrom(JSONObject node, JSONArray out) throws Exception {
        collectTextFrom(node, out, "");
    }

    private static void collectTextFrom(JSONObject node, JSONArray out, String packageFilter)
            throws Exception {
        if (node == null) return;
        String pkg = node.optString("packageName", "");
        boolean match = packageFilter.isEmpty() || packageFilter.equals(pkg);
        String shown = node.optString("text", "");
        if (shown.isEmpty()) shown = node.optString("contentDescription", "");
        if (!shown.isEmpty() && match) {
            JSONObject o = new JSONObject();
            o.put("text", shown);
            o.put("package", pkg);
            JSONObject b = node.optJSONObject("bounds");
            if (b != null) {
                o.put("x", (b.optInt("left") + b.optInt("right")) / 2);
                o.put("y", (b.optInt("top") + b.optInt("bottom")) / 2);
            }
            o.put("clickable", node.optBoolean("clickable", false));
            out.put(o);
        }
        JSONArray children = node.optJSONArray("children");
        if (children != null) {
            for (int i = 0; i < children.length(); i++) {
                collectTextFrom(children.optJSONObject(i), out, packageFilter);
            }
        }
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
            JSONObject tree = AutoRuntime.dumpFullTreeForVSCode();
            if (!packageFilter.isEmpty()) {
                tree = filterTreeByPackage(tree, packageFilter);
            }
            Hit hit = findHit(tree, text, exact, index);
            if (hit != null) {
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
        JSONObject tree = AutoRuntime.dumpFullTreeForVSCode();
        JSONArray lines = new JSONArray();
        collectText(tree, lines);
        return lines.toString().hashCode() + ":" + (lines == null ? 0 : lines.length());
    }

    /** 只保留指定包名的窗口，避免匹配到其它应用的界面。 */
    static JSONObject filterTreeByPackage(JSONObject tree, String packageFilter) throws Exception {
        if (tree == null) return null;
        JSONArray windows = tree.optJSONArray("windows");
        if (windows == null) return tree;
        JSONArray kept = new JSONArray();
        for (int i = 0; i < windows.length(); i++) {
            JSONObject w = windows.optJSONObject(i);
            if (w == null) continue;
            JSONObject root = w.optJSONObject("root");
            if (root == null) continue;
            if (packageFilter.equals(root.optString("packageName", ""))) kept.put(w);
        }
        JSONObject out = new JSONObject();
        out.put("windows", kept);
        return out;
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

    private static Hit findHit(JSONObject tree, String needle, boolean exact, int index) {
        if (tree == null) return null;
        JSONArray windows = tree.optJSONArray("windows");
        if (windows == null) return null;
        String target = needle.toLowerCase(Locale.ROOT);
        int[] counter = new int[]{index};
        for (int i = 0; i < windows.length(); i++) {
            JSONObject w = windows.optJSONObject(i);
            if (w == null) continue;
            Hit hit = findHitIn(w.optJSONObject("root"), target, exact, null, counter);
            if (hit != null) return hit;
        }
        return null;
    }

    private static Hit findHitIn(JSONObject node, String target, boolean exact,
                                 JSONObject lastClickable, int[] counter) {
        if (node == null) return null;
        JSONObject clickable = node.optBoolean("clickable", false) ? node : lastClickable;
        boolean matched = false;
        for (String k : new String[]{"text", "contentDescription", "resourceId"}) {
            String v = node.optString(k, "").toLowerCase(Locale.ROOT);
            if (v.isEmpty()) continue;
            if (exact ? v.equals(target) : v.contains(target)) {
                matched = true;
                break;
            }
        }
        if (matched) {
            if (counter[0] <= 0) {
                return new Hit(node, clickable == null ? node : clickable);
            }
            counter[0]--;
        }
        JSONArray children = node.optJSONArray("children");
        if (children != null) {
            for (int i = 0; i < children.length(); i++) {
                Hit hit = findHitIn(children.optJSONObject(i), target, exact, clickable, counter);
                if (hit != null) return hit;
            }
        }
        return null;
    }

    static JSONObject findNodeIn(JSONObject node, String target, boolean exact) {
        if (node == null) return null;
        for (String k : new String[]{"text", "contentDescription", "resourceId"}) {
            String v = node.optString(k, "").toLowerCase(Locale.ROOT);
            if (v.isEmpty()) continue;
            if (exact ? v.equals(target) : v.contains(target)) return node;
        }
        JSONArray children = node.optJSONArray("children");
        if (children != null) {
            for (int i = 0; i < children.length(); i++) {
                JSONObject hit = findNodeIn(children.optJSONObject(i), target, exact);
                if (hit != null) return hit;
            }
        }
        return null;
    }

    static JSONObject uiNodeAt(int px, int py) throws Exception {
        JSONObject tree = AutoRuntime.dumpFullTreeForVSCode();
        JSONArray windows = tree == null ? null : tree.optJSONArray("windows");
        JSONObject best = null;
        if (windows != null) {
            for (int i = 0; i < windows.length(); i++) {
                JSONObject w = windows.optJSONObject(i);
                if (w == null) continue;
                best = deeperNodeAt(w.optJSONObject("root"), px, py, best);
            }
        }
        JSONObject o = new JSONObject();
        o.put("ok", best != null);
        if (best != null) o.put("node", best);
        else o.put("error", "该坐标没有节点");
        return o;
    }

    static JSONObject deeperNodeAt(JSONObject node, int px, int py, JSONObject best) {
        if (node == null) return best;
        JSONObject b = node.optJSONObject("bounds");
        if (b != null) {
            int l = b.optInt("left"), t = b.optInt("top"), r = b.optInt("right"), bt = b.optInt("bottom");
            if (px >= l && px <= r && py >= t && py <= bt) best = node;
        }
        JSONArray children = node.optJSONArray("children");
        if (children != null) {
            for (int i = 0; i < children.length(); i++) {
                best = deeperNodeAt(children.optJSONObject(i), px, py, best);
            }
        }
        return best;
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
                JSONObject hit = findNode(AutoRuntime.dumpFullTreeForVSCode(), until, false);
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

    static JSONObject findNode(JSONObject tree, String needle, boolean exact) {
        Hit hit = findHit(tree, needle, exact, 0);
        return hit == null ? null : hit.node;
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
