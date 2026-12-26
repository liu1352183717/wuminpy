package com.wumin.core.ui.accent;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatDelegate;

/**
 * 资源的深浅选择。
 *
 * <p>为什么需要这一步：配色方案允许「日间模式 + 深色背景档」（例如 ink / navy）。
 * 这时页面表面是深色，但如果 AppCompatDelegate 还停在日间，框架给的对话框、
 * 弹出菜单、列表项文字仍是浅色资源里的深字，结果是「深底深字」。</p>
 *
 * <p>所以深浅资源不能只看 theme_mode，要看<b>实际背景档的明暗</b>：
 * 背景档深就用夜间资源，主色槽位仍按 theme_mode 取（日/夜各一档互不干扰）。</p>
 */
public final class ThemeRuntime {

    /** 与 app 侧 ThemeHelper 的三个模式值保持一致。 */
    public static final int MODE_FOLLOW_SYSTEM = -1;
    public static final int MODE_LIGHT = 0;
    public static final int MODE_DARK = 1;

    private ThemeRuntime() {
    }

    /**
     * 配色档位取日间还是夜间（决定用 AccentPreset / BgPreset 的哪一侧）。
     *
     * <p>只看用户的主题模式和真实的系统夜间状态；不能用 Activity 的
     * {@code resources.uiMode}——深色背景档会把资源强制切到夜间，那时它已经
     * 不代表用户选的是日间还是夜间档了。</p>
     */
    public static boolean nightPalette(int themeMode) {
        if (themeMode == MODE_DARK) {
            return true;
        }
        if (themeMode == MODE_LIGHT) {
            return false;
        }
        return (Resources.getSystem().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
    }

    /**
     * 实际绘制该用深色资源吗。
     *
     * <p>先按主题模式确定取日间还是夜间背景档（跟随系统时取系统当前那档），
     * 再看这一档背景本身是不是深色。不能只看系统 uiMode：日间 + 墨黑/深蓝
     * 时系统仍是浅色，框架的弹出菜单/Spinner/对话框会拿到浅色资源里的深字，
     * 落在深色背景上就是「深底深字」；反过来夜间选了浅色背景档也一样。</p>
     */
    public static boolean darkSurfaces(@NonNull Context context, int themeMode) {
        return AccentStore.getBg(context, nightPalette(themeMode)).isDark();
    }

    /**
     * 把深浅意图同步给 AppCompatDelegate，对话框/菜单/控件都靠它选资源。
     *
     * @return 是否真的改变了模式（改变时 AppCompat 会自己重建在活的 Activity）
     */
    public static boolean applyNightMode(@NonNull Context context, int themeMode) {
        int want = darkSurfaces(context, themeMode)
                ? AppCompatDelegate.MODE_NIGHT_YES
                : AppCompatDelegate.MODE_NIGHT_NO;
        if (AppCompatDelegate.getDefaultNightMode() == want) {
            return false;
        }
        AppCompatDelegate.setDefaultNightMode(want);
        return true;
    }
}
