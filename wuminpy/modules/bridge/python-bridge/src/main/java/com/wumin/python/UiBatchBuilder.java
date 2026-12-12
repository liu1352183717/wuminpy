package com.wumin.python;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import androidx.drawerlayout.widget.DrawerLayout;

import com.wumin.ui2.PythonUI2Control;
import com.wumin.ui2.PythonUI2ControlRegistry;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 一次性在 Java 侧构建整棵 View 树（替代 Python 逐节点逐属性过桥）。
 * Python 传入扁平 JSON：{"nodes":[{"t":"Text","p":{...},"c":[1,2]}, ...]}，按前序排列。
 */
public final class UiBatchBuilder {

    private static final ThreadLocal<List<View>> LAST_VIEWS = new ThreadLocal<>();

    private UiBatchBuilder() {}

    public static View build(String json, Context context) throws Exception {
        JSONObject spec = new JSONObject(json);
        JSONArray nodes = spec.getJSONArray("nodes");
        int n = nodes.length();
        View[] views = new View[n];
        List<View> ordered = new ArrayList<>(n);
        float density = context.getResources().getDisplayMetrics().density;

        for (int i = 0; i < n; i++) {
            JSONObject node = nodes.getJSONObject(i);
            String type = node.getString("t");
            JSONObject p = node.optJSONObject("p");
            views[i] = create(type, context, p, density);
            ordered.add(views[i]);
        }

        for (int i = 0; i < n; i++) {
            JSONObject node = nodes.getJSONObject(i);
            JSONArray ch = node.optJSONArray("c");
            if (ch == null || ch.length() == 0) continue;
            ViewGroup parent = (ViewGroup) views[i];
            for (int k = 0; k < ch.length(); k++) {
                int ci = ch.getInt(k);
                View child = views[ci];
                applyLayoutParams(child, parent, nodes.getJSONObject(ci).optJSONObject("p"), density);
                parent.addView(child);
            }
        }

        LAST_VIEWS.set(ordered);
        return views.length > 0 ? views[0] : null;
    }

    public static int size() {
        List<View> l = LAST_VIEWS.get();
        return l == null ? 0 : l.size();
    }

    public static View viewAt(int index) {
        List<View> l = LAST_VIEWS.get();
        return l == null ? null : l.get(index);
    }

    private static View create(String type, Context ctx, JSONObject p, float density) {
        PythonUI2Control builtin = PythonUI2ControlRegistry.getBuiltin(type);
        if (builtin != null) {
            View builtinView = builtin.create(ctx);
            builtin.update(builtinView, p == null ? new JSONObject() : p, new JSONObject());
            if (p != null) applyCommon(builtinView, p, density, ctx, type);
            return builtinView;
        }
        View v;
        switch (type) {
            case "FAB": {
                android.widget.Button b = new android.widget.Button(ctx);
                b.setText(optString(p, "text", "+"));
                if (p != null) {
                    GradientDrawable d = new GradientDrawable();
                    d.setColor(parseColor(p.optString("fabColor", ""), themeColor(ctx, "colorPrimary", 0xFF0B5D56)));
                    double size = p.optDouble("fabSize", 56);
                    d.setCornerRadius(dp(size / 2, density));
                    b.setBackground(d);
                    b.setGravity(android.view.Gravity.CENTER);
                }
                v = b;
                break;
            }
            case "Drawer": {
                v = new DrawerLayout(ctx);
                break;
            }
            case "Progress": {
                boolean horizontal = p != null && p.optBoolean("horizontal", false);
                if (horizontal) {
                    v = new ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal);
                } else {
                    v = new ProgressBar(ctx);
                }
                ProgressBar pb = (ProgressBar) v;
                pb.setIndeterminate(p != null && p.optBoolean("indeterminate", false));
                pb.setProgress(p == null ? 0 : p.optInt("progress", 0));
                break;
            }
            case "Card": {
                LinearLayout ll = new LinearLayout(ctx);
                ll.setOrientation("h".equals(optString(p, "ori", "v"))
                        ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
                if (p != null) {
                    GradientDrawable d = new GradientDrawable();
                    d.setColor(parseColor(p.optString("cardColor", ""), themeColor(ctx, "colorSurface", 0xFFFFFFFF)));
                    d.setCornerRadius(dp(p.optDouble("radius", 8), density));
                    d.setStroke((int) dp(1, density), themeColor(ctx, "colorOutline", 0x14000000));
                    ll.setBackground(d);
                }
                v = ll;
                break;
            }
            case "ScrollView": {
                ScrollView sv = new ScrollView(ctx);
                sv.setFillViewport(p != null && p.optBoolean("fill", false));
                v = sv;
                break;
            }
            case "Linear":
            default: {
                LinearLayout ll = new LinearLayout(ctx);
                ll.setOrientation("h".equals(optString(p, "ori", "v"))
                        ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
                v = ll;
                break;
            }
        }

        if (p != null) applyCommon(v, p, density, ctx, type);
        return v;
    }

    private static void applyCommon(View v, JSONObject p, float density, Context ctx, String type) {
        if (p.has("text") && v instanceof TextView) {
            ((TextView) v).setText(p.optString("text"));
        }
        if (v instanceof TextView) {
            TextView t = (TextView) v;
            if (p.has("ts")) t.setTextSize(TypedValue.COMPLEX_UNIT_SP, (float) p.optDouble("ts"));
            if (p.has("tc")) t.setTextColor(parseColor(p.optString("tc"), themeColor(ctx, "colorOnSurface", 0xFF000000)));
            if (p.has("tgrav")) t.setGravity(p.optInt("tgrav"));
            if (p.has("maxlines")) t.setMaxLines(p.optInt("maxlines"));
            if (p.has("single")) t.setSingleLine(p.optBoolean("single"));
        }
        if (p.has("bg") && !(v instanceof LinearLayout && "Card".equals(type))) {
            v.setBackgroundColor(parseColor(p.optString("bg"), 0));
        }
        if (p.has("vis") && !p.optBoolean("vis", true)) v.setVisibility(View.GONE);
        if (p.has("en") && !p.optBoolean("en", true)) v.setEnabled(false);
        if (p.has("alpha")) v.setAlpha((float) p.optDouble("alpha", 1.0));
        if (p.has("pad")) {
            JSONArray a = p.optJSONArray("pad");
            if (a != null && a.length() == 4) {
                v.setPadding(
                        (int) dp(a.optDouble(0), density),
                        (int) dp(a.optDouble(1), density),
                        (int) dp(a.optDouble(2), density),
                        (int) dp(a.optDouble(3), density));
            }
        }
    }

    private static void applyLayoutParams(View child, ViewGroup parent, JSONObject p, float density) {
        int w = sizePx(p, "w", density);
        int h = sizePx(p, "h", density);
        float weight = p == null ? 0f : (float) p.optDouble("wt", 0);
        boolean linear = parent instanceof LinearLayout;
        boolean horizontal = linear && ((LinearLayout) parent).getOrientation() == LinearLayout.HORIZONTAL;

        if (weight > 0 && linear) {
            if (horizontal && (w == ViewGroup.LayoutParams.WRAP_CONTENT
                    || w == ViewGroup.LayoutParams.MATCH_PARENT)) {
                w = 0;
            } else if (!horizontal && (h == ViewGroup.LayoutParams.WRAP_CONTENT
                    || h == ViewGroup.LayoutParams.MATCH_PARENT)) {
                h = 0;
            }
        }

        ViewGroup.LayoutParams lp;
        if (linear) {
            LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(w, h, weight);
            if (p != null && p.has("grav")) llp.gravity = p.optInt("grav");
            lp = llp;
        } else if (parent instanceof DrawerLayout) {
            DrawerLayout.LayoutParams dlp = new DrawerLayout.LayoutParams(w, h);
            if (p != null && p.has("grav")) dlp.gravity = p.optInt("grav");
            lp = dlp;
        } else if (parent instanceof FrameLayout) {
            FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(w, h);
            if (p != null && p.has("grav")) flp.gravity = p.optInt("grav");
            lp = flp;
        } else {
            lp = new ViewGroup.MarginLayoutParams(w, h);
        }

        if (p != null && p.has("mar")) {
            JSONArray a = p.optJSONArray("mar");
            if (a != null && a.length() == 4) {
                int l = (int) dp(a.optDouble(0), density);
                int t = (int) dp(a.optDouble(1), density);
                int r = (int) dp(a.optDouble(2), density);
                int b = (int) dp(a.optDouble(3), density);
                if (lp instanceof ViewGroup.MarginLayoutParams) {
                    ((ViewGroup.MarginLayoutParams) lp).setMargins(l, t, r, b);
                }
            }
        }
        child.setLayoutParams(lp);
    }

    private static int sizePx(JSONObject p, String key, float density) {
        if (p == null || !p.has(key)) return ViewGroup.LayoutParams.WRAP_CONTENT;
        double val = p.optDouble(key, -2);
        if (val == -1 || val == -2) return (int) val;
        return (int) dp(val, density);
    }

    private static float dp(double value, float density) {
        return (float) (value * density + 0.5);
    }

    private static String optString(JSONObject p, String key, String def) {
        if (p == null) return def;
        String s = p.optString(key, def);
        return s == null ? def : s;
    }

    /** 主题属性优先，解析失败才用调用方给的字面量兜底。 */
    private static int themeColor(Context context, String attr, int fallback) {
        if (context == null) return fallback;
        android.util.TypedValue tv = new android.util.TypedValue();
        int resId = context.getResources().getIdentifier(attr, "attr", context.getPackageName());
        if (resId == 0 || !context.getTheme().resolveAttribute(resId, tv, true)) return fallback;
        if (tv.type >= android.util.TypedValue.TYPE_FIRST_COLOR_INT
                && tv.type <= android.util.TypedValue.TYPE_LAST_COLOR_INT) {
            return tv.data;
        }
        try {
            return androidx.core.content.ContextCompat.getColor(context, tv.resourceId);
        } catch (Exception e) {
            return fallback;
        }
    }

    private static int parseColor(String color, int def) {
        if (color == null || color.isEmpty()) return def;
        try {
            String c = color.startsWith("#") ? color.substring(1) : color;
            long v = Long.parseLong(c, 16);
            if (c.length() == 6) v |= 0xFF000000L;
            return (int) v;
        } catch (Throwable t) {
            return def;
        }
    }
}
