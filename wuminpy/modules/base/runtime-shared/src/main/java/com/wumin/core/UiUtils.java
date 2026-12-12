package com.wumin.core;

import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;

public final class UiUtils {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private UiUtils() {}

    public static void runOnMainThread(Runnable action) {
        if (action == null) return;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            action.run();
        } else {
            MAIN.post(action);
        }
    }

    public static void showToast(String text) {
        showToast(text, Toast.LENGTH_SHORT);
    }

    public static void showToast(String text, int duration) {
        final String message = text == null ? "" : text;
        runOnMainThread(() -> Toast.makeText(AppContext.get(), message, duration).show());
    }
}
