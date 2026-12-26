package com.wumin.virtualui;

import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * 把虚拟屏上的 View 树 dump 成 JSON，并支持按路径 / 文本 / 资源名寻址。
 * 移植自 vdisplay-test 的 ViewTreeDumper（已验证的寻址语义）。
 */
final class ViewTreeDumper {

    private ViewTreeDumper() {
    }

    static JSONObject dump(View root, int maxDepth) throws Exception {
        return node(root, "0", 0, maxDepth);
    }

    private static JSONObject node(View v, String path, int depth, int maxDepth) throws Exception {
        JSONObject o = new JSONObject();
        o.put("path", path);
        o.put("cls", v.getClass().getSimpleName());
        String id = idName(v);
        if (id != null) {
            o.put("id", id);
        }
        if (v instanceof TextView) {
            TextView tv = (TextView) v;
            o.put("text", tv.getText() == null ? "" : tv.getText().toString());
            if (tv.getHint() != null && tv.getHint().length() > 0) {
                o.put("hint", tv.getHint().toString());
            }
        }
        if (v.getContentDescription() != null && v.getContentDescription().length() > 0) {
            o.put("desc", v.getContentDescription().toString());
        }

        int[] loc = new int[2];
        v.getLocationOnScreen(loc);
        JSONArray bounds = new JSONArray();
        bounds.put(loc[0]);
        bounds.put(loc[1]);
        bounds.put(loc[0] + v.getWidth());
        bounds.put(loc[1] + v.getHeight());
        o.put("bounds", bounds);
        JSONArray size = new JSONArray();
        size.put(v.getWidth());
        size.put(v.getHeight());
        o.put("size", size);
        o.put("visible", v.getVisibility() == View.VISIBLE);
        o.put("clickable", v.isClickable());
        o.put("enabled", v.isEnabled());
        o.put("focused", v.isFocused());
        if (v.getTag() != null) {
            o.put("tag", String.valueOf(v.getTag()));
        }

        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            o.put("childCount", g.getChildCount());
            if (depth < maxDepth) {
                JSONArray kids = new JSONArray();
                for (int i = 0; i < g.getChildCount(); i++) {
                    kids.put(node(g.getChildAt(i), path + "/" + i, depth + 1, maxDepth));
                }
                o.put("children", kids);
            } else if (g.getChildCount() > 0) {
                o.put("truncated", true);
            }
        }
        return o;
    }

    static String idName(View v) {
        if (v.getId() == View.NO_ID) {
            return null;
        }
        try {
            return v.getResources().getResourceEntryName(v.getId());
        } catch (Throwable t) {
            return "0x" + Integer.toHexString(v.getId());
        }
    }

    static View findByPath(View root, String path) {
        String[] segs = path.split("/");
        java.util.ArrayList<String> parts = new java.util.ArrayList<>();
        for (String s : segs) {
            if (!s.isEmpty()) {
                parts.add(s);
            }
        }
        if (parts.isEmpty()) {
            return root;
        }
        View cur = root;
        int start = "0".equals(parts.get(0)) ? 1 : 0;
        for (int i = start; i < parts.size(); i++) {
            Integer idx;
            try {
                idx = Integer.parseInt(parts.get(i));
            } catch (NumberFormatException e) {
                return null;
            }
            if (!(cur instanceof ViewGroup)) {
                return null;
            }
            ViewGroup g = (ViewGroup) cur;
            if (idx < 0 || idx >= g.getChildCount()) {
                return null;
            }
            cur = g.getChildAt(idx);
        }
        return cur;
    }

    static View findByIdName(View root, String name) {
        if (name.equals(idName(root))) {
            return root;
        }
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) {
                View found = findByIdName(g.getChildAt(i), name);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    static View findByText(View root, String needle) {
        if (root instanceof TextView) {
            CharSequence text = ((TextView) root).getText();
            if (text != null && text.toString().contains(needle)) {
                return root;
            }
        }
        CharSequence desc = root.getContentDescription();
        if (desc != null && desc.toString().contains(needle)) {
            return root;
        }
        if (root instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) root;
            for (int i = 0; i < g.getChildCount(); i++) {
                View found = findByText(g.getChildAt(i), needle);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /**
     * 统一寻址："0/1/0" 路径；"id:xxx" 资源名；"text:xxx" 文本/描述包含；
     * 裸串先按资源名再按文本。
     */
    static View resolve(View root, String target) {
        if (root == null || target == null) {
            return null;
        }
        String t = target.trim();
        if (t.isEmpty()) {
            return null;
        }
        if (t.startsWith("id:")) {
            return findByIdName(root, t.substring(3));
        }
        if (t.startsWith("text:")) {
            return findByText(root, t.substring(5));
        }
        if (t.contains("/") || t.matches("\\d+")) {
            return findByPath(root, t);
        }
        View byId = findByIdName(root, t);
        return byId != null ? byId : findByText(root, t);
    }
}
