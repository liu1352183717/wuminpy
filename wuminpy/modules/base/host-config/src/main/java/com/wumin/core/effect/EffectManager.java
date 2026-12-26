package com.wumin.core.effect;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.content.ContextCompat;

/**
 * 效果的应用管线。见 docs/archive/effect-system-plan.md §3.3 与 §4.1b。
 *
 * <p>职责只有三件：铺背景层、抓帧磨砂、判定日夜。
 * 页面里不需要知道任何效果细节。</p>
 */
public final class EffectManager {

    /** 抓帧缩略比例。1/8 已经足够模糊，再大只是浪费内存。 */
    private static final int CAPTURE_SCALE = 8;

    private EffectManager() {
    }

    /**
     * 当前生效的日/夜。
     *
     * <p>先看 {@link AppCompatDelegate}：{@code App.onCreate} 已按 theme_mode 调过
     * setDefaultNightMode，这里读的是用户意志，和系统设置无关。</p>
     *
     * <p>为什么不能只读 {@code Configuration.uiMode}：页面在 {@code super.onCreate} 之前就要
     * 决定叠哪一档 overlay，而那时 AppCompat 还没把夜间模式应用到本页的资源上，冷启动会读到
     * 系统值（例如系统是日间、App 选了夜间），于是叠出「日间背景 + 夜间文字」。跟随系统时
     * 两边一致，才回落到 Configuration。</p>
     */
    public static boolean isNight(Context context) {
        switch (AppCompatDelegate.getDefaultNightMode()) {
            case AppCompatDelegate.MODE_NIGHT_YES:
                return true;
            case AppCompatDelegate.MODE_NIGHT_NO:
                return false;
            default:
                return (context.getResources().getConfiguration().uiMode
                        & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        }
    }

    /**
     * 把当前效果的背景层铺满整个窗口。
     * 默认效果不做任何事，页面保留自己的背景——这是"零视觉回归"的保证。
     *
     * <p>为什么铺在 window 而不是页面根容器上：页面根容器（DrawerLayout）带
     * {@code fitsSystemWindows}，它的背景从状态栏下方才开始绘制，上面那圈露出来的是
     * windowBackground 的实色，于是玻璃效果下会在顶部断出一条与页面不同的色带
     * （实测 y=0..110 恒为 #FEFCF8）。整屏连续只有一个办法：让 window 背景负责渐变，
     * 页面根容器透明、状态栏和导航栏也透明，三者之间不再有实色夹层。</p>
     */
    public static void installBackdrop(Activity activity, View root) {
        installBackdrop(activity, root, EffectRegistry.current());
    }

    /** 指定效果的背景层；页面声明"不参与效果"时传 {@link EffectRegistry#DEFAULT}。 */
    public static void installBackdrop(Activity activity, View root, EffectSpec spec) {
        if (activity == null || root == null || spec == null) return;
        if (spec.backdrop == 0) return;
        int res = isNight(activity) && spec.backdropNight != 0
                ? spec.backdropNight : spec.backdrop;

        Window window = activity.getWindow();
        // decorFitsSystemWindows(false) 由 BaseEffectActivity 无条件设置，这里只管配色。
        window.setBackgroundDrawableResource(res);
        // 主题里这两个是 @color/theme_surface 实色，会把窗口背景挡住
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        // 根容器透明，渐变由窗口背景统一提供，避免两层渐变错位
        root.setBackgroundColor(Color.TRANSPARENT);
    }

    /**
     * 抓一帧 {@code source}（跳过 {@code exclude} 自己）→ 缩小 → 模糊 → 提饱和提亮 → 叠白，
     * 返回一张可以直接当磨砂面板背景的缩略位图（不需要放大，交给 BitmapDrawable 拉伸）。
     *
     * <p>只在打开遮罩时调一次，不进每帧渲染，这是本机（API 29 无 RenderEffect）能做到
     * "真玻璃"的唯一路径。</p>
     */
    @Nullable
    public static Bitmap frostBehind(Activity activity, ViewGroup source, View exclude,
                                     EffectSpec spec) {
        if (activity == null || source == null || spec == null) return null;
        int w = source.getWidth();
        int h = source.getHeight();
        if (w <= 0 || h <= 0) return null;

        int sw = Math.max(1, w / CAPTURE_SCALE);
        int sh = Math.max(1, h / CAPTURE_SCALE);

        Bitmap small;
        try {
            small = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
        } catch (OutOfMemoryError e) {
            return null;
        }

        Canvas canvas = new Canvas(small);
        canvas.scale(1f / CAPTURE_SCALE, 1f / CAPTURE_SCALE);
        if (spec.captureBaseColor != 0) {
            canvas.drawColor(ContextCompat.getColor(activity, spec.captureBaseColor));
        }
        for (int i = 0; i < source.getChildCount(); i++) {
            View child = source.getChildAt(i);
            if (child == exclude || child.getVisibility() != View.VISIBLE) continue;
            int save = canvas.save();
            canvas.translate(child.getLeft(), child.getTop());
            child.draw(canvas);
            canvas.restoreToCount(save);
        }

        blur(small, Math.max(1, spec.blurRadius));

        int tintAlpha = spec.panelTintColor == 0 ? 0
                : Color.alpha(ContextCompat.getColor(activity, spec.panelTintColor));
        tint(small, spec.saturate, spec.brighten, tintAlpha);
        return small;
    }

    // ── 内部：模糊与调色 ──

    /** 四次一维盒式模糊近似高斯，1/8 缩略图上足够快。 */
    private static void blur(Bitmap bitmap, int radius) {
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        int[] a = new int[w * h];
        int[] b = new int[w * h];
        bitmap.getPixels(a, 0, w, 0, 0, w, h);
        for (int pass = 0; pass < 2; pass++) {
            boxPass(a, b, w, h, radius, true);
            boxPass(b, a, w, h, radius, false);
        }
        bitmap.setPixels(a, 0, w, 0, 0, w, h);
    }

    private static void boxPass(int[] in, int[] out, int w, int h, int r, boolean horizontal) {
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                int sa = 0, sr = 0, sg = 0, sb = 0, n = 0;
                for (int k = -r; k <= r; k++) {
                    int xx = horizontal ? clamp(x + k, 0, w - 1) : x;
                    int yy = horizontal ? y : clamp(y + k, 0, h - 1);
                    int c = in[yy * w + xx];
                    sa += (c >>> 24) & 0xFF;
                    sr += (c >> 16) & 0xFF;
                    sg += (c >> 8) & 0xFF;
                    sb += c & 0xFF;
                    n++;
                }
                out[y * w + x] = ((sa / n) << 24) | ((sr / n) << 16)
                        | ((sg / n) << 8) | (sb / n);
            }
        }
    }

    /** 提饱和 + 提亮 + 叠白。模糊会洗掉颜色，不补这一步玻璃会发灰。 */
    private static void tint(Bitmap bitmap, float saturate, float brighten, int whiteAlpha) {
        if (saturate == 1f && brighten == 1f && whiteAlpha == 0) return;
        int w = bitmap.getWidth();
        int h = bitmap.getHeight();
        int[] p = new int[w * h];
        bitmap.getPixels(p, 0, w, 0, 0, w, h);
        float white = whiteAlpha / 255f;
        for (int i = 0; i < p.length; i++) {
            int c = p[i];
            int a = (c >>> 24) & 0xFF;
            int r = (c >> 16) & 0xFF;
            int g = (c >> 8) & 0xFF;
            int b = c & 0xFF;

            int gray = (int) (0.299f * r + 0.587f * g + 0.114f * b);
            r = clampByte(gray + (int) ((r - gray) * saturate));
            g = clampByte(gray + (int) ((g - gray) * saturate));
            b = clampByte(gray + (int) ((b - gray) * saturate));

            r = clampByte((int) (r * brighten));
            g = clampByte((int) (g * brighten));
            b = clampByte((int) (b * brighten));

            if (white > 0f) {
                r = clampByte((int) (r + (255 - r) * white));
                g = clampByte((int) (g + (255 - g) * white));
                b = clampByte((int) (b + (255 - b) * white));
            }
            p[i] = (a << 24) | (r << 16) | (g << 8) | b;
        }
        bitmap.setPixels(p, 0, w, 0, 0, w, h);
    }

    private static int clamp(int v, int min, int max) {
        return v < min ? min : (v > max ? max : v);
    }

    private static int clampByte(int v) {
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }
}
