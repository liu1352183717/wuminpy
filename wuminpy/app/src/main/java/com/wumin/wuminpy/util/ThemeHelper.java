package com.wumin.wuminpy.util;

import androidx.appcompat.app.AppCompatDelegate;

import com.wumin.core.AppConfig;

public class ThemeHelper {
    public static final int MODE_FOLLOW_SYSTEM = -1;  // 跟随系统
    public static final int MODE_LIGHT = 0;           // 日间模式
    public static final int MODE_DARK = 1;            // 夜间模式

    public static void setThemeMode(int mode) {
        int normalizedMode = normalizeMode(mode);
        AppConfig.INSTANCE.setThemeMode(normalizedMode);
        applyThemeMode(normalizedMode);
    }

    public static int getThemeMode() {
        return AppConfig.INSTANCE.getThemeMode();
    }

    private static int normalizeMode(int mode) {
        if (mode == MODE_LIGHT || mode == MODE_DARK || mode == MODE_FOLLOW_SYSTEM) {
            return mode;
        }
        return MODE_FOLLOW_SYSTEM;
    }

    private static void applyThemeMode(int mode) {
        switch (mode) {
            case MODE_LIGHT:
                AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_NO);
                break;
            case MODE_DARK:
                AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
                break;
            case MODE_FOLLOW_SYSTEM:
            default:
                AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
                break;
        }
    }
}
