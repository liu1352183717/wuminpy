package com.wumin.ui;

import android.content.Context;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** One bridge call per common initialization. No cached views or Activity references. */
public final class PythonViewFactory {
    private PythonViewFactory() {}

    public static LinearLayout linear(Context context, int orientation) {
        LinearLayout result = new LinearLayout(context);
        result.setOrientation(orientation);
        return result;
    }

    public static void append(LinearLayout parent, View child, int width, int height) {
        parent.addView(child, new LinearLayout.LayoutParams(width, height));
    }

    public static TextView label(Context context, String text, int color) {
        TextView result = new TextView(context);
        result.setText(text);
        result.setTextColor(color);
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
