package com.wumin.floating;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.util.TypedValue;

import androidx.core.content.ContextCompat;
import androidx.core.graphics.ColorUtils;

import com.wumin.wuminpy.R;

/**
 * 悬浮 HUD 的主题派生色：玻璃/面板表面跟随当前主题背景的明暗与底色，
 * 描边和图标保留当前 Accent 的色相；浅底自动压深文字与图标，深底提亮为霓虹色，
 * 五个操作取主色附近的小角度类似色。
 */
final class FloatingHudPalette {
    // 0 工具箱 / 1 AI / 2 节点检查 / 3 终端 / 4 脚本列表。
    private static final float[] ACTION_HUE_OFFSETS = {0f, 26f, 56f, -26f, -52f};
    private static final float[] ACTION_BRIGHTNESS = {1f, 0.96f, 0.96f, 0.94f, 0.98f};

    final boolean light;
    final int primary;
    /** 辉光/描边用霓虹色；深底同时作为图标色，浅底图标改用压深的 iconAccent。 */
    final int accent;
    final int iconAccent;
    /** 图标与文字用色：深底为亮霓虹，浅底为同色相深饱和色。 */
    final int[] actionAccents;
    /** 圆形按钮描边/辉光用色。 */
    final int[] actionRings;
    final int glassTop;
    final int glassBottom;
    final int panelTop;
    final int panelBottom;
    final int titleText;
    final int softText;
    final int mutedText;

    private FloatingHudPalette(int primary, int surface, int container, int containerHigh,
                               int onSurface, int onSurfaceVariant, int mutedBase) {
        this.primary = primary;
        this.light = ColorUtils.calculateLuminance(surface) > 0.5;

        float[] primaryHsv = new float[3];
        Color.colorToHSV(primary, primaryHsv);
        boolean neutral = primaryHsv[1] < 0.25f;
        if (light) {
            // 浅色背景上自动降亮度，保持主题色相的同时保证文字/图标对比度。
            this.iconAccent = primary;
            this.accent = neutral
                    ? Color.HSVToColor(new float[]{primaryHsv[0], Math.min(0.30f, primaryHsv[1] + 0.10f), 0.42f})
                    : neonize(primary);
            this.titleText = neutral ? primary : ColorUtils.blendARGB(primary, onSurface, 0.22f);
            this.softText = onSurface;
            this.mutedText = onSurfaceVariant;
        } else {
            this.accent = neonize(primary);
            this.iconAccent = accent;
            this.titleText = ColorUtils.blendARGB(accent, Color.WHITE, 0.36f);
            this.softText = ColorUtils.blendARGB(accent, Color.WHITE, 0.64f);
            this.mutedText = ColorUtils.blendARGB(accent, mutedBase, 0.55f);
        }

        float[] base = new float[3];
        Color.colorToHSV(accent, base);
        this.actionAccents = new int[ACTION_HUE_OFFSETS.length];
        this.actionRings = new int[ACTION_HUE_OFFSETS.length];
        for (int i = 0; i < actionAccents.length; i++) {
            float hue = (base[0] + ACTION_HUE_OFFSETS[i] + 360f) % 360f;
            if (light) {
                float ringSat = neutral ? 0.26f : Math.max(0.72f, primaryHsv[1]);
                float ringValue = neutral ? 0.52f : 1.0f;
                actionRings[i] = Color.HSVToColor(new float[]{hue, ringSat, ringValue});
                float inkSat = neutral ? 0.26f : Math.max(0.70f, primaryHsv[1] + 0.08f);
                actionAccents[i] = Color.HSVToColor(new float[]{hue, inkSat, 0.58f});
            } else {
                int color = Color.HSVToColor(new float[]{
                        hue, base[1], Math.max(base[2] * 0.92f, ACTION_BRIGHTNESS[i])});
                actionAccents[i] = color;
                actionRings[i] = color;
            }
        }

        if (light) {
            // 浅底：米白/浅灰系玻璃，混入少量主题色；面板底略深以区分层次。
            this.glassTop = ColorUtils.blendARGB(containerHigh, primary, 0.08f);
            this.glassBottom = ColorUtils.blendARGB(container, primary, 0.16f);
            this.panelTop = ColorUtils.blendARGB(surface, primary, 0.04f);
            this.panelBottom = ColorUtils.blendARGB(container, primary, 0.10f);
        } else {
            // 深底：沿用主题深色表面混入主题色，形成暗色玻璃。
            this.glassTop = ColorUtils.blendARGB(containerHigh, primary, 0.16f);
            this.glassBottom = ColorUtils.blendARGB(surface, primary, 0.06f);
            this.panelTop = ColorUtils.blendARGB(containerHigh, primary, 0.12f);
            this.panelBottom = ColorUtils.blendARGB(surface, primary, 0.05f);
        }
    }

    static FloatingHudPalette from(Context themedContext) {
        int fallbackPrimary = ContextCompat.getColor(
                themedContext, R.color.palette_float_hud_fallback_primary);
        int fallbackSurface = ContextCompat.getColor(
                themedContext, R.color.palette_float_hud_panel_bottom);
        int fallbackContainer = ContextCompat.getColor(
                themedContext, R.color.palette_float_hud_glass_bottom);
        int fallbackHigh = ContextCompat.getColor(
                themedContext, R.color.palette_float_hud_glass_top);
        int fallbackOnSurface = Color.WHITE;
        int fallbackVariant = ContextCompat.getColor(
                themedContext, R.color.palette_float_hud_muted);
        return new FloatingHudPalette(
                resolveColor(themedContext, "colorPrimary", fallbackPrimary),
                resolveColor(themedContext, "colorSurface", fallbackSurface),
                resolveColor(themedContext, "colorSurfaceContainer", fallbackContainer),
                resolveColor(themedContext, "colorSurfaceContainerHigh", fallbackHigh),
                resolveColor(themedContext, "colorOnSurface", fallbackOnSurface),
                resolveColor(themedContext, "colorOnSurfaceVariant", fallbackVariant),
                ContextCompat.getColor(themedContext, R.color.palette_float_hud_muted));
    }

    /** 保持主题色相；有彩色主题提亮并提升饱和度，低饱和中性色成为银白/冰银 HUD。 */
    private static int neonize(int color) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        if (hsv[1] < 0.25f) {
            hsv[1] = Math.min(0.30f, hsv[1] + 0.10f);
            hsv[2] = 0.94f;
        } else {
            hsv[1] = Math.max(0.72f, hsv[1]);
            hsv[2] = 1.0f;
        }
        return Color.HSVToColor(hsv);
    }

    /** 圆形 HUD：主题色径向辉光 + 主题背景同系玻璃内盘 + 霓虹描边（可选细内环）。 */
    Drawable circleDrawable(Context context, int tint, float glowRadiusDp,
                            float insetDp, float strokeDp, boolean innerRing) {
        float density = context.getResources().getDisplayMetrics().density;
        int glowAlpha = light ? 0x66 : 0x98;
        int glowMidAlpha = light ? 0x2E : 0x40;
        GradientDrawable glow = new GradientDrawable();
        glow.setShape(GradientDrawable.OVAL);
        glow.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        glow.setGradientRadius(glowRadiusDp * density);
        glow.setGradientCenter(0.5f, 0.5f);
        glow.setColors(new int[]{
                ColorUtils.setAlphaComponent(tint, glowAlpha),
                ColorUtils.setAlphaComponent(tint, glowMidAlpha),
                ColorUtils.setAlphaComponent(tint, 0x00),
        });

        GradientDrawable body = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{glassTop, glassBottom});
        body.setShape(GradientDrawable.OVAL);
        body.setStroke(Math.max(1, Math.round(strokeDp * density)), tint);

        int inset = Math.max(1, Math.round(insetDp * density));
        if (!innerRing) {
            LayerDrawable layers = new LayerDrawable(new Drawable[]{glow, body});
            layers.setLayerInset(1, inset, inset, inset, inset);
            return layers;
        }
        GradientDrawable ring = new GradientDrawable();
        ring.setShape(GradientDrawable.OVAL);
        ring.setStroke(Math.max(1, Math.round(density)),
                ColorUtils.setAlphaComponent(tint, light ? 0x55 : 0x66));
        LayerDrawable layers = new LayerDrawable(new Drawable[]{glow, body, ring});
        layers.setLayerInset(1, inset, inset, inset, inset);
        int ringInset = inset + Math.round(4f * density);
        layers.setLayerInset(2, ringInset, ringInset, ringInset, ringInset);
        return layers;
    }

    static int themeColor(Context ctx, String attr, int fallback) {
        return resolveColor(ctx, attr, fallback);
    }

    private static int resolveColor(Context ctx, String attr, int fallback) {
        TypedValue tv = new TypedValue();
        int resId = ctx.getResources().getIdentifier(attr, "attr", ctx.getPackageName());
        if (resId == 0 || !ctx.getTheme().resolveAttribute(resId, tv, true)) return fallback;
        if (tv.type >= TypedValue.TYPE_FIRST_COLOR_INT && tv.type <= TypedValue.TYPE_LAST_COLOR_INT) {
            return tv.data;
        }
        try {
            return androidx.core.content.ContextCompat.getColor(ctx, tv.resourceId);
        } catch (Exception e) {
            return fallback;
        }
    }
}
