package com.wumin.ui;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** One bridge call per common initialization. No cached views or Activity references. */
public final class PythonViewFactory {
    private static final int TREE_STRIDE = 15;
    private static final int TREE_KIND = 0, TREE_PARENT = 1, TREE_WIDTH = 2, TREE_HEIGHT = 3;
    private static final int TREE_COLOR = 4, TREE_BACKGROUND = 5;
    private static final int TREE_RADIUS = 6, TREE_STROKE_WIDTH = 7, TREE_STROKE_COLOR = 8;
    private static final int TREE_PAD_LEFT = 9, TREE_PAD_TOP = 10;
    private static final int TREE_PAD_RIGHT = 11, TREE_PAD_BOTTOM = 12;
    private static final int TREE_SPACING = 13, TREE_ORIENTATION = 14;
    private PythonViewFactory() {}

    private static View leaf(Context context, int kind, String text, int color,
                             int background, String hint) {
        switch (kind) {
            case 0: return label(context, text, color);
            case 1: return button(context, text, color, background);
            case 2: return input(context, text, color, hint);
            case 3: return new FrameLayout(context);
            default: throw new IllegalArgumentException("Unknown leaf kind");
        }
    }

    static void addLinearChild(LinearLayout parent, View child, LinearLayout.LayoutParams lp,
                               int spacing) {
        if (spacing != 0 && parent.getChildCount() > 0) {
            if (parent.getOrientation() == LinearLayout.VERTICAL) lp.topMargin += spacing;
            else lp.leftMargin += spacing;
        }
        parent.addView(child, lp);
    }

    public static LinearLayout linear(Context context, int orientation) {
        LinearLayout result = new LinearLayout(context);
        result.setOrientation(orientation);
        return result;
    }

    public static void append(LinearLayout parent, View child, int width, int height) {
        parent.addView(child, new LinearLayout.LayoutParams(width, height));
    }

    public static void cardBackground(View view, int radius, int color, int width, int stroke) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setCornerRadius(radius);
        drawable.setColor(color);
        if (width > 0) drawable.setStroke(width, stroke);
        view.setBackground(drawable);
    }

    /**
     * One group of simple siblings. Each record contains kind, width, height,
     * text color and button background. The matching string pair is text/hint.
     * Keep parent mutation atomic if a constructor or addView fails.
     */
    public static View[] appendLeaves(LinearLayout parent, int[] specs, String[] strings, int spacing) {
        final int stride = 5;
        int count = specs.length / stride;
        if (specs.length != count * stride || strings.length != count * 2) {
            throw new IllegalArgumentException("Invalid leaf batch lengths");
        }
        int start = parent.getChildCount();
        Context context = parent.getContext();
        View[] views = new View[count];
        try {
            for (int i = 0; i < count; i++) {
                int offset = i * stride;
                View child = leaf(context, specs[offset], strings[2 * i], specs[offset + 3],
                        specs[offset + 4], strings[2 * i + 1]);
                addLinearChild(parent, child, new LinearLayout.LayoutParams(
                        specs[offset + 1], specs[offset + 2]), spacing);
                views[i] = child;
            }
        } catch (RuntimeException failure) {
            parent.removeViews(start, parent.getChildCount() - start);
            throw failure;
        }
        return views;
    }

    /**
     * One pre-order tree of built-in controls and linear containers. Each record
     * points at an earlier parent record, or -1 for a child of {@code parent}.
     * Records store dimensions, colors, Card style, padding, spacing and
     * orientation; the paired strings are text and hint. Existing children and
     * unsupported props stay on the per-widget path. If any node fails, all
     * roots added by this call are removed, including their detached subtrees.
     */
    public static View[] appendTree(LinearLayout parent, int[] specs, String[] strings,
                                    int spacing) {
        int count = specs.length / TREE_STRIDE;
        if (count < 1 || specs.length != count * TREE_STRIDE || strings.length != count * 2) {
            throw new IllegalArgumentException("Invalid tree batch lengths");
        }
        int start = parent.getChildCount();
        Context context = parent.getContext();
        View[] views = new View[count];
        try {
            for (int i = 0; i < count; i++) {
                int offset = i * TREE_STRIDE;
                int kind = specs[offset + TREE_KIND];
                int parentIndex = specs[offset + TREE_PARENT];
                int width = specs[offset + TREE_WIDTH];
                int height = specs[offset + TREE_HEIGHT];
                View child;
                if (kind >= 4 && kind <= 6) {
                    LinearLayout layout = linear(context, specs[offset + TREE_ORIENTATION]);
                    layout.setPadding(specs[offset + TREE_PAD_LEFT], specs[offset + TREE_PAD_TOP],
                            specs[offset + TREE_PAD_RIGHT], specs[offset + TREE_PAD_BOTTOM]);
                    if (kind == 6) {
                        cardBackground(layout, specs[offset + TREE_RADIUS],
                                specs[offset + TREE_COLOR], specs[offset + TREE_STROKE_WIDTH],
                                specs[offset + TREE_STROKE_COLOR]);
                    }
                    child = layout;
                } else {
                    child = leaf(context, kind, strings[2 * i], specs[offset + TREE_COLOR],
                            specs[offset + TREE_BACKGROUND], strings[2 * i + 1]);
                }
                LinearLayout target = parent;
                int childSpacing = spacing;
                if (parentIndex != -1) {
                    if (parentIndex < 0 || parentIndex >= i || !(views[parentIndex] instanceof LinearLayout)) {
                        throw new IllegalArgumentException("Invalid tree parent index");
                    }
                    target = (LinearLayout) views[parentIndex];
                    childSpacing = specs[parentIndex * TREE_STRIDE + TREE_SPACING];
                }
                addLinearChild(target, child, new LinearLayout.LayoutParams(width, height), childSpacing);
                views[i] = child;
            }
        } catch (RuntimeException failure) {
            int added = parent.getChildCount() - start;
            if (added > 0) parent.removeViews(start, added);
            throw failure;
        }
        return views;
    }

    public static TextView label(Context context, String text, int color) {
        TextView result = new TextView(context);
        result.setText(text);
        result.setTextColor(color);
        return result;
    }

    /** Styled built-in label without reflective JavaClass construction or per-prop JNI calls. */
    public static TextView styledLabel(Context context, String text, int color, float textSizeSp,
                                       int background, int hasBackground,
                                       int left, int top, int right, int bottom) {
        TextView result = label(context, text, color);
        if (!Float.isNaN(textSizeSp)) {
            result.setTextSize(TypedValue.COMPLEX_UNIT_SP, textSizeSp);
        }
        if (hasBackground != 0) result.setBackgroundColor(background);
        result.setPadding(left, top, right, bottom);
        return result;
    }

    public static Button button(Context context, String text, int color, int background) {
        Button result = new Button(context);
        result.setBackgroundColor(background);
        result.setTextColor(color);
        result.setText(text);
        return result;
    }

    public static EditText input(Context context, String text, int color, String hint) {
        EditText result = new EditText(context);
        if (hint != null) result.setHint(hint);
        if (!text.contentEquals(result.getText())) result.setText(text);
        result.setTextColor(color);
        return result;
    }
}
