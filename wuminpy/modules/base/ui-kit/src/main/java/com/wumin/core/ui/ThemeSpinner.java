package com.wumin.core.ui;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.ArrayAdapter;
import android.widget.SpinnerAdapter;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatSpinner;

import java.util.List;

/**
 * 主题风格 Spinner：统一使用 {@code bg_theme_popup} 圆角弹层底板和
 * {@code view_theme_spinner_item/dropdown}，深色叠层下文字与边界同样可读。
 */
public class ThemeSpinner extends AppCompatSpinner {

    public ThemeSpinner(@NonNull Context context) {
        super(context);
        init();
    }

    public ThemeSpinner(@NonNull Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public ThemeSpinner(@NonNull Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        setPopupBackgroundResource(R.drawable.bg_theme_popup);
    }

    @Override
    public void setAdapter(@Nullable SpinnerAdapter adapter) {
        if (adapter instanceof ArrayAdapter) {
            ((ArrayAdapter<?>) adapter).setDropDownViewResource(R.layout.view_theme_spinner_dropdown);
        }
        super.setAdapter(adapter);
    }

    public static <T> ArrayAdapter<T> createAdapter(@NonNull Context context, @NonNull T[] items) {
        ArrayAdapter<T> adapter = new ArrayAdapter<>(context, R.layout.view_theme_spinner_item, items);
        adapter.setDropDownViewResource(R.layout.view_theme_spinner_dropdown);
        return adapter;
    }

    public static <T> ArrayAdapter<T> createAdapter(@NonNull Context context, @NonNull List<T> items) {
        ArrayAdapter<T> adapter = new ArrayAdapter<>(context, R.layout.view_theme_spinner_item, items);
        adapter.setDropDownViewResource(R.layout.view_theme_spinner_dropdown);
        return adapter;
    }
}
