package com.wumin.ui;

import android.util.TypedValue;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.Arrays;

/** Mount a consecutive run of ordinary labels on the UI thread. No retained state. */
public final class PythonTextBatch {
    private PythonTextBatch() {}

    /** Avoid marshalling six per-label arrays when every style is identical. */
    public static TextView[] appendPlain(LinearLayout parent, String[] labels, int color,
                                         int width, int height, int spacing) {
        int n = labels.length;
        int[] colors = new int[n], widths = new int[n], heights = new int[n];
        float[] sizes = new float[n];
        Arrays.fill(colors, color);
        Arrays.fill(widths, width);
        Arrays.fill(heights, height);
        Arrays.fill(sizes, Float.NaN);
        int[] zeroInsets = new int[4 * n];
        return append(parent, labels, colors, sizes, widths, heights, zeroInsets, zeroInsets, spacing);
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
        boolean vertical = parent.getOrientation() == LinearLayout.VERTICAL;
        TextView[] result = new TextView[count];
        try {
            for (int i = 0; i < count; i++) {
                TextView text = new TextView(parent.getContext());
                text.setText(labels[i]);
                text.setTextColor(colors[i]);
                if (!Float.isNaN(sizesSp[i])) {
                    text.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizesSp[i]);
                }
                int p = i * 4;
                text.setPadding(paddings[p], paddings[p + 1], paddings[p + 2], paddings[p + 3]);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(widths[i], heights[i]);
                int left = margins[p];
                int top = margins[p + 1];
                int right = margins[p + 2];
                int bottom = margins[p + 3];
                if (start + i > 0 && spacing != 0) {
                    if (vertical) top += spacing;
                    else left += spacing;
                }
                lp.setMargins(left, top, right, bottom);
                parent.addView(text, lp);
                result[i] = text;
            }
        } catch (RuntimeException failure) {
            parent.removeViews(start, parent.getChildCount() - start);
            throw failure;
        }
        return result;
    }
}
