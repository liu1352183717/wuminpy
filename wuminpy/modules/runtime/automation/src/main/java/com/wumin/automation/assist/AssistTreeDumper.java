package com.wumin.automation.assist;

import java.util.ArrayList;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import android.app.assist.AssistStructure;
import android.graphics.Matrix;
import android.graphics.Rect;
import android.graphics.RectF;
import android.text.InputType;
import android.view.View;

/**
 * 把 Android AssistStructure 转成 JSON。
 *
 * <p>与 wumin_VIS 的 AssistDump 相比：
 * - bounds 改为按窗口偏移 + 父节点 left/top + transform/scroll 计算的屏幕坐标，另保留 localBounds；
 * - 补充 window 边界/标题、displayId、activity、hint/focused/checked/password 等字段；
 * - 限制节点数/递归深度，超限时 truncated=true，避免超大页面拖垮回调线程或 MCP 响应；
 * - 密码输入默认脱敏，不把 AssistStructure 原文直接暴露出去。</p>
 */
public final class AssistTreeDumper {
    public static final int DEFAULT_MAX_NODES = 1500;
    public static final int MAX_NODES_CAP = 5000;
    private static final int MAX_DEPTH = 80;
    private static final String REDACTED = "[REDACTED]";

    private AssistTreeDumper() {
    }

    public static JSONObject dumpDocument(AssistStructure structure, int maxNodes, boolean redactSensitive)
            throws JSONException {
        if (structure == null) throw new JSONException("assist structure is null");
        int limit = maxNodes <= 0 ? DEFAULT_MAX_NODES : Math.min(maxNodes, MAX_NODES_CAP);
        Dumper d = new Dumper(limit, redactSensitive);
        JSONArray windows = new JSONArray();
        int count = structure.getWindowNodeCount();
        for (int i = 0; i < count; i++) {
            AssistStructure.WindowNode window = structure.getWindowNodeAt(i);
            if (window == null) continue;
            JSONObject w = new JSONObject();
            w.put("index", i);
            w.put("title", safe(window.getTitle()));
            w.put("left", window.getLeft());
            w.put("top", window.getTop());
            w.put("width", window.getWidth());
            w.put("height", window.getHeight());
            w.put("displayId", window.getDisplayId());
            AssistStructure.ViewNode root = window.getRootViewNode();
            JSONObject rootJson = root == null ? null
                    : d.node(root, new ArrayList<>(), window.getLeft(), window.getTop());
            if (rootJson != null) w.put("root", rootJson);
            windows.put(w);
        }
        JSONObject out = new JSONObject();
        out.put("windowCount", windows.length());
        out.put("nodeCount", d.nodes);
        out.put("truncated", d.truncated);
        out.put("redacted", d.redacted);
        out.put("redactSensitive", redactSensitive);
        android.content.ComponentName activity = structure.getActivityComponent();
        out.put("activity", activity == null ? "" : activity.flattenToShortString());
        out.put("package", activity == null ? "" : activity.getPackageName());
        out.put("isHome", structure.isHomeActivity());
        out.put("windows", windows);
        return out;
    }

    private static final class Dumper {
        final int maxNodes;
        final boolean redactSensitive;
        int nodes;
        int redacted;
        boolean truncated;

        Dumper(int maxNodes, boolean redactSensitive) {
            this.maxNodes = maxNodes;
            this.redactSensitive = redactSensitive;
        }

        JSONObject node(AssistStructure.ViewNode n, List<AssistStructure.ViewNode> ancestors,
                        int windowLeft, int windowTop) throws JSONException {
            if (n == null) return null;
            if (nodes >= maxNodes || ancestors.size() >= MAX_DEPTH) {
                truncated = true;
                return null;
            }
            nodes++;
            JSONObject o = new JSONObject();
            String className = n.getClassName();
            String text = safe(n.getText());
            String hint = safe(n.getHint());
            int inputType = n.getInputType();
            boolean password = isPassword(inputType);
            if (password && redactSensitive) {
                if (!text.isEmpty()) {
                    text = REDACTED;
                    redacted++;
                }
                if (!hint.isEmpty()) hint = REDACTED;
            }

            o.put("class", safe(className));
            o.put("text", text);
            o.put("hint", hint);
            o.put("id", safe(n.getIdEntry()));
            o.put("idPackage", safe(n.getIdPackage()));
            o.put("idType", safe(n.getIdType()));
            o.put("desc", safe(n.getContentDescription()));
            o.put("pkg", safe(n.getIdPackage()));
            o.put("webDomain", safe(n.getWebDomain()));
            o.put("inputType", inputType);
            o.put("isPassword", password);
            o.put("isEnabled", n.isEnabled());
            o.put("isFocusable", n.isFocusable());
            o.put("isFocused", n.isFocused());
            o.put("isSelected", n.isSelected());
            o.put("isCheckable", n.isCheckable());
            o.put("isChecked", n.isChecked());
            o.put("isClickable", n.isClickable());
            o.put("isLongClickable", n.isLongClickable());
            o.put("isActivated", n.isActivated());
            o.put("visibility", n.getVisibility());
            o.put("isVisible", n.getVisibility() == View.VISIBLE);
            o.put("getScrollX", n.getScrollX());
            o.put("getScrollY", n.getScrollY());
            o.put("alpha", n.getAlpha());
            o.put("elevation", n.getElevation());
            int left = n.getLeft();
            int top = n.getTop();
            int width = n.getWidth();
            int height = n.getHeight();
            JSONArray local = new JSONArray();
            local.put(left);
            local.put(top);
            local.put(left + Math.max(0, width));
            local.put(top + Math.max(0, height));
            o.put("localBounds", local);
            o.put("bounds", screenBounds(n, ancestors, windowLeft, windowTop));

            JSONArray children = new JSONArray();
            int childCount = n.getChildCount();
            if (childCount > 0) {
                ancestors.add(n);
                for (int i = 0; i < childCount; i++) {
                    if (nodes >= maxNodes) {
                        truncated = true;
                        break;
                    }
                    JSONObject child = node(n.getChildAt(i), ancestors, windowLeft, windowTop);
                    if (child != null) children.put(child);
                }
                ancestors.remove(ancestors.size() - 1);
            }
            o.put("children", children);
            return o;
        }
    }

    /**
     * ViewNode.getLeft()/getTop() 是相对父节点的；WindowNode.getLeft()/getTop() 才是屏幕坐标。
     * 先把节点本地矩形经过自身 matrix + left/top 映射到父坐标系，再逐级经过祖先的 scroll/matrix/left/top，
     * 最后加窗口偏移。这样嵌套布局不再返回错误的“局部右下角”。
     */
    static JSONArray screenBounds(AssistStructure.ViewNode n, List<AssistStructure.ViewNode> ancestors,
                                  int windowLeft, int windowTop) throws JSONException {
        RectF r = new RectF(0f, 0f, Math.max(0, n.getWidth()), Math.max(0, n.getHeight()));
        mapAndOffset(r, n);
        for (int i = ancestors.size() - 1; i >= 0; i--) {
            AssistStructure.ViewNode parent = ancestors.get(i);
            r.offset(-parent.getScrollX(), -parent.getScrollY());
            mapAndOffset(r, parent);
        }
        r.offset(windowLeft, windowTop);
        Rect out = new Rect();
        r.roundOut(out);
        JSONArray bounds = new JSONArray();
        bounds.put(out.left);
        bounds.put(out.top);
        bounds.put(out.right);
        bounds.put(out.bottom);
        return bounds;
    }

    private static void mapAndOffset(RectF r, AssistStructure.ViewNode node) {
        Matrix matrix = node.getTransformation();
        if (matrix != null) matrix.mapRect(r);
        r.offset(node.getLeft(), node.getTop());
    }

    static boolean isPassword(int inputType) {
        if (inputType == 0) return false;
        int cls = inputType & InputType.TYPE_MASK_CLASS;
        int variation = inputType & InputType.TYPE_MASK_VARIATION;
        if (cls == InputType.TYPE_CLASS_TEXT) {
            return variation == InputType.TYPE_TEXT_VARIATION_PASSWORD
                    || variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                    || variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD;
        }
        return cls == InputType.TYPE_CLASS_NUMBER
                && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD;
    }

    private static String safe(CharSequence value) {
        return value == null ? "" : value.toString();
    }
}
