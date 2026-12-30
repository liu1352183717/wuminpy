package com.wumin.ui;

import android.util.Log;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Apply one ordered group of plain native property setters without a Python/JNI
 * transition per entry. No retained state and no custom widget dispatch.
 */
public final class PythonPropertyBatch {
    public static final int TEXT = 1, TEXT_COLOR = 2, BACKGROUND = 3, ALPHA = 4;
    public static final int VISIBILITY = 5, PADDING = 6, WIDTH = 7, HEIGHT = 8, MARGIN = 9;

    private PythonPropertyBatch() {}

    /**
     * All per-entry arrays have the same length; {@code insets} has four ints
     * per entry (left, top, right, bottom) for padding and margins. Layout
     * updates mutate the existing LinearLayout params of built-in containers
     * so weight, gravity and sibling spacing remain intact.
     */
    public static void update(View[] views, int[] ops, int[] values, float[] floats,
                              String[] texts, int[] insets) {
        int count = views.length;
        if (ops.length != count || values.length != count || floats.length != count
                || texts.length != count || insets.length != count * 4) {
            throw new IllegalArgumentException("Invalid property batch lengths");
        }
        for (int i = 0; i < count; i++) {
            try {
                View view = views[i];
                switch (ops[i]) {
                    case TEXT: {
                        TextView text = (TextView) view;
                        text.setText(texts[i]);
                        text.requestLayout();
                        text.invalidate();
                        break;
                    }
                    case TEXT_COLOR:
                        ((TextView) view).setTextColor(values[i]);
                        break;
                    case BACKGROUND:
                        view.setBackgroundColor(values[i]);
                        break;
                    case ALPHA:
                        view.setAlpha(floats[i]);
                        break;
                    case VISIBILITY:
                        view.setVisibility(values[i]);
                        break;
                    case PADDING: {
                        int offset = i * 4;
                        view.setPadding(insets[offset], insets[offset + 1],
                                insets[offset + 2], insets[offset + 3]);
                        break;
                    }
                    case WIDTH: {
                        LinearLayout.LayoutParams lp = layoutParams(view);
                        lp.width = values[i];
                        view.setLayoutParams(lp);
                        break;
                    }
                    case HEIGHT: {
                        LinearLayout.LayoutParams lp = layoutParams(view);
                        lp.height = values[i];
                        view.setLayoutParams(lp);
                        break;
                    }
                    case MARGIN: {
                        int offset = i * 4;
                        LinearLayout.LayoutParams lp = layoutParams(view);
                        lp.setMargins(insets[offset], insets[offset + 1],
                                insets[offset + 2], insets[offset + 3]);
                        view.setLayoutParams(lp);
                        break;
                    }
                    default:
                        throw new IllegalArgumentException("Unknown property batch op");
                }
            } catch (RuntimeException failure) {
                // Preserve per-property failure isolation. Never replay successful writes.
                Log.w("PythonPropertyBatch", "Failed to update entry " + i, failure);
            }
        }
    }

    private static LinearLayout.LayoutParams layoutParams(View view) {
        android.view.ViewGroup.LayoutParams raw = view.getLayoutParams();
        if (raw instanceof LinearLayout.LayoutParams) return (LinearLayout.LayoutParams) raw;
        throw new IllegalStateException("Property layout batch requires linear layout params");
    }
}
