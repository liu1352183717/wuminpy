package com.wumin.ui;

import android.util.Log;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Mount a consecutive run of ordinary labels on the UI thread. No retained state. */
public final class PythonTextBatch {
    private PythonTextBatch() {}

    /** Avoid marshalling six per-label arrays when every style is identical. */
    public static TextView[] appendPlain(LinearLayout parent, String[] labels, int color,
                                         int width, int height, int spacing) {
        int start = parent.getChildCount();
        TextView[] result = new TextView[labels.length];
        try {
            for (int i = 0; i < labels.length; i++) {
                TextView text = PythonViewFactory.label(parent.getContext(), labels[i], color);
                text.setPadding(0, 0, 0, 0);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(width, height);
                PythonViewFactory.addLinearChild(parent, text, lp, spacing);
                result[i] = text;
            }
        } catch (RuntimeException failure) {
            parent.removeViews(start, parent.getChildCount() - start);
            throw failure;
        }
        return result;
    }

    /** Each entry is one ordered setter. Null marks a color write, never a text value. */
    public static void update(TextView[] views, String[] text, int[] colors) {
        if (views.length != text.length || views.length != colors.length) {
            throw new IllegalArgumentException("Invalid label update lengths");
        }
        for (int i = 0; i < views.length; i++) {
            try {
                if (text[i] == null) {
                    views[i].setTextColor(colors[i]);
                } else {
                    views[i].setText(text[i]);
                    views[i].requestLayout();
                    views[i].invalidate();
                }
            } catch (RuntimeException failure) {
                // Preserve per-property failure isolation. Never replay successful writes.
                Log.w("PythonTextBatch", "Failed to update entry " + i, failure);
            }
        }
    }

    public static TextView[] append(LinearLayout parent, String[] labels, int[] colors,
                                    float[] sizesSp, int[] widths, int[] heights,
                                    int[] paddings, int[] margins, int spacing) {
        int count = labels.length;
        if (colors.length != count || sizesSp.length != count
                || widths.length != count || heights.length != count
                || paddings.length != count * 4 || margins.length != count * 4) {
            throw new IllegalArgumentException("Text batch arrays must have the same length");
        }
        int start = parent.getChildCount();
        TextView[] result = new TextView[count];
        try {
            for (int i = 0; i < count; i++) {
                int p = i * 4;
                TextView text = PythonViewFactory.styledLabel(parent.getContext(), labels[i],
                        colors[i], sizesSp[i], 0, 0, paddings[p], paddings[p + 1],
                        paddings[p + 2], paddings[p + 3]);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(widths[i], heights[i]);
                lp.setMargins(margins[p], margins[p + 1], margins[p + 2], margins[p + 3]);
                PythonViewFactory.addLinearChild(parent, text, lp, spacing);
                result[i] = text;
            }
        } catch (RuntimeException failure) {
            parent.removeViews(start, parent.getChildCount() - start);
            throw failure;
        }
        return result;
    }
}
