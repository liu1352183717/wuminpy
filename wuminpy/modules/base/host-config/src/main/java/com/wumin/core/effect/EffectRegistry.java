package com.wumin.core.effect;

import com.wumin.core.AppConfig;
import com.wumin.core.R;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 效果注册表——效果系统的**唯一事实来源**。
 *
 * <p>抽屉里的「界面效果」菜单项由 {@link #all()} 循环生成，开关状态由
 * {@link #indexOf(String)} 反查，所以新增一个效果只需要在这里加一条 +
 * 补颜色/样式资源，不需要改菜单、开关分发或任何页面代码。</p>
 *
 * <p>顺序有意义：第一条必须是默认效果，它在 UI 上排最前，
 * 也是配置读不到时的兜底。</p>
 */
public final class EffectRegistry {

    private EffectRegistry() {
    }

    public static final String ID_DEFAULT = "default";
    public static final String ID_GLASS = "glass";
    public static final String ID_HIGH_CONTRAST = "high_contrast";

    /** 现在的样子：实底，不做任何磨砂。 */
    public static final EffectSpec DEFAULT = new EffectSpec(
            ID_DEFAULT, "默认",
            R.drawable.ic_effect_default,
            0,                      // 不覆盖任何颜色
            R.drawable.effect_backdrop_default,
            R.drawable.effect_backdrop_default,   // 日夜差异由 @color/theme_frost_* 承担
            EffectSpec.FROST_NONE,
            0, 0,
            1f, 1f, 0);

    /**
     * 玻璃：页内按配方 A，抽屉/弹层按配方 B（抓帧磨砂）。
     * 参数来自 docs/archive/effect-system-plan.md §4.1b，改动前先改文档。
     */
    public static final EffectSpec GLASS = new EffectSpec(
            ID_GLASS, "玻璃",
            R.drawable.ic_effect_glass,
            R.style.ThemeOverlay_Wuminpy_Effect_Glass,
            R.drawable.effect_backdrop_glass,
            R.drawable.effect_backdrop_glass,     // 日夜靠 drawable-night 区分
            EffectSpec.FROST_CAPTURE,
            R.color.effect_glass_panel_tint,
            R.color.effect_glass_capture_base,
            1.70f, 1.06f, 3);

    /**
     * 高对比：不透明纯色面 + 加深描边，去掉一切渐变与半透明。
     *
     * <p>这个效果同时是抽象是否成立的证明：它只靠"颜色资源 + ThemeOverlay"
     * 就改变整个界面，与玻璃共用同一套菜单、切换与背景注入逻辑，
     * 没有为它写过一行页面代码。</p>
     *
     * <p>它刻意保持"表面亮度不变"——只把表面做纯、描边做深，
     * 所以文字颜色（onSurface）不需要跟着改，日夜仍然正交。</p>
     */
    public static final EffectSpec HIGH_CONTRAST = new EffectSpec(
            ID_HIGH_CONTRAST, "高对比",
            R.drawable.ic_effect_contrast,
            R.style.ThemeOverlay_Wuminpy_Effect_HighContrast,
            R.drawable.effect_backdrop_contrast,
            R.drawable.effect_backdrop_contrast,
            EffectSpec.FROST_NONE,
            0, R.color.effect_contrast_base,
            1f, 1f, 0);

    /** 效果池上限（抽屉里的 id 槽位数）。超出的效果不会显示，但不会崩。 */
    public static final int MAX_SLOTS = 6;

    private static final List<EffectSpec> ALL;

    static {
        List<EffectSpec> list = new ArrayList<>();
        list.add(DEFAULT);
        list.add(GLASS);
        list.add(HIGH_CONTRAST);
        ALL = Collections.unmodifiableList(list);
    }

    public static List<EffectSpec> all() {
        return ALL;
    }

    public static int size() {
        return Math.min(ALL.size(), MAX_SLOTS);
    }

    public static EffectSpec get(String id) {
        for (EffectSpec spec : ALL) {
            if (spec.id.equals(id)) return spec;
        }
        return DEFAULT;
    }

    /** 按槽位取效果；越界返回默认。 */
    public static EffectSpec getByIndex(int index) {
        if (index < 0 || index >= size()) return DEFAULT;
        return ALL.get(index);
    }

    /** 按字符串 id 反查槽位；未知返回 -1。 */
    public static int indexOf(String id) {
        for (int i = 0; i < size(); i++) {
            if (ALL.get(i).id.equals(id)) return i;
        }
        return -1;
    }

    /** 当前生效的效果的槽位。 */
    public static int currentIndex() {
        int index = indexOf(readId());
        return index < 0 ? 0 : index;
    }

    /** 指定槽位是不是当前生效的效果。 */
    public static boolean isActive(int index) {
        return currentIndex() == index;
    }

    /** 当前生效的效果；未初始化时为默认。 */
    public static EffectSpec current() {
        return get(readId());
    }

    public static void setCurrent(String id) {
        AppConfig.INSTANCE.setEffectId(get(id).id);
    }

    public static void setCurrentByIndex(int index) {
        setCurrent(getByIndex(index).id);
    }

    public static boolean isGlass() {
        return current().usesCaptureFrost();
    }

    private static String readId() {
        try {
            return AppConfig.INSTANCE.getEffectId();
        } catch (Throwable t) {
            // AppConfig 未 init（例如某些进程）时不要崩，退回默认
            return ID_DEFAULT;
        }
    }
}
