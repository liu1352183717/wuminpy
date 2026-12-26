package com.wumin.core.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.util.AttributeSet;
import android.widget.EditText;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.graphics.ColorUtils;

import com.google.android.material.color.MaterialColors;
import com.google.android.material.textfield.TextInputLayout;

/**
 * 跟随背景/效果/主色 overlay 的输入框。
 *
 * <p>Material 的 {@code boxStrokeColor} 通过 XML 引用主题属性时，在夜间/墨黑等叠层主题下
 * 可能仍取到接近背景的默认描边（实测墨黑下为 #080809），导致输入框在暗色底上看不见。
 * 这里在构造完成时直接从 View 的 Context 主题解析颜色，并设置成显式 ColorStateList，
 * 同时统一 EditText 的文字/提示色，绕开该取值问题。布局统一使用本类替代
 * {@code com.google.android.material.textfield.TextInputLayout}。</p>
 */
public class ThemeInputLayout extends TextInputLayout {

    private static final int UNFOCUSED_STROKE_ALPHA = 0xB8;

    public ThemeInputLayout(@NonNull Context context) {
        super(context);
        applyThemeColors();
    }

    public ThemeInputLayout(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        applyThemeColors();
    }

    public ThemeInputLayout(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        applyThemeColors();
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        applyEditTextColors();
    }

    private void applyThemeColors() {
        int onSurfaceVariant = MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnSurfaceVariant);
        int primary = MaterialColors.getColor(this, androidx.appcompat.R.attr.colorPrimary);

        int unfocused = ColorUtils.setAlphaComponent(onSurfaceVariant, UNFOCUSED_STROKE_ALPHA);
        int[][] states = new int[][] {
                new int[] {android.R.attr.state_focused},
                new int[] {android.R.attr.state_hovered},
                new int[0]
        };
        int[] colors = new int[] {primary, primary, unfocused};
        setBoxStrokeColorStateList(new ColorStateList(states, colors));

        ColorStateList hintColors = ColorStateList.valueOf(onSurfaceVariant);
        setHintTextColor(hintColors);
        setDefaultHintTextColor(hintColors);
    }

    private void applyEditTextColors() {
        EditText editText = getEditText();
        if (editText == null) {
            return;
        }
        int onSurface = MaterialColors.getColor(this, com.google.android.material.R.attr.colorOnSurface);
        int onSurfaceVariant = MaterialColors.getColor(this,
                com.google.android.material.R.attr.colorOnSurfaceVariant);
        editText.setTextColor(onSurface);
        editText.setHintTextColor(onSurfaceVariant);
    }
}
