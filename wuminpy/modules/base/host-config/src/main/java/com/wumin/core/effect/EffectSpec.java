package com.wumin.core.effect;

import androidx.annotation.ColorRes;
import androidx.annotation.DrawableRes;
import androidx.annotation.StyleRes;

/**
 * 一条界面效果的完整描述。见 docs/archive/effect-system-plan.md §3.2。
 *
 * <p>整个效果系统只有这一个数据结构是"效果的形状"。新增效果 = 加资源 + 在
 * {@link EffectRegistry} 里加一条，页面代码、抽屉菜单、开关分发都不需要动。</p>
 */
public final class EffectSpec {

    /** 不磨砂：就是现在的实底界面。 */
    public static final int FROST_NONE = 0;
    /** 配方 A：页内磨砂面，背后是设计好的背景层。 */
    public static final int FROST_PANEL = 1;
    /** 配方 B：抓帧磨砂，背后是真实内容（抽屉 / 弹层 / 顶栏）。 */
    public static final int FROST_CAPTURE = 2;

    public final String id;
    public final String label;
    /** 抽屉「界面效果」里显示的图标。 */
    @DrawableRes public final int iconRes;

    /** 覆盖 ?attr/color* 的主题样式；0 表示不覆盖。 */
    @StyleRes public final int overlay;

    /** 背景层 drawable；0 表示沿用页面原有背景（默认效果就是这种）。 */
    @DrawableRes public final int backdrop;
    @DrawableRes public final int backdropNight;

    public final int frostMode;

    /** 抓帧磨砂叠白颜色（配方 B，10–20% 白）。 */
    @ColorRes public final int panelTintColor;
    /** 抓帧失败时的兜底底色。 */
    @ColorRes public final int captureBaseColor;

    /** 模糊后提饱和，抵消模糊带来的发灰。 */
    public final float saturate;
    /** 提亮，别超过 1.12。 */
    public final float brighten;
    /** 1/8 缩略图上的模糊半径（像素）。 */
    public final int blurRadius;

    public EffectSpec(String id, String label, int iconRes, int overlay,
                      int backdrop, int backdropNight, int frostMode,
                      int panelTintColor, int captureBaseColor,
                      float saturate, float brighten, int blurRadius) {
        this.id = id;
        this.label = label;
        this.iconRes = iconRes;
        this.overlay = overlay;
        this.backdrop = backdrop;
        this.backdropNight = backdropNight;
        this.frostMode = frostMode;
        this.panelTintColor = panelTintColor;
        this.captureBaseColor = captureBaseColor;
        this.saturate = saturate;
        this.brighten = brighten;
        this.blurRadius = blurRadius;
    }

    /** 需要抓帧磨砂吗。 */
    public boolean usesCaptureFrost() {
        return frostMode == FROST_CAPTURE;
    }

    /** 需要铺自己的背景层吗。 */
    public boolean hasBackdrop() {
        return backdrop != 0;
    }
}
