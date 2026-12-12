package com.wumin.core.ui.accent;

import com.wumin.core.ui.R;

import androidx.annotation.NonNull;

/** 背景预设：每档对应一个 ThemeOverlay（覆盖 colorSurface 一族）。 */
public enum BgPreset {
    CREAM("cream", R.string.bg_cream, R.style.ThemeOverlay_Wuminpy_Bg_Cream, R.color.bg_cream_preview),
    GREY("grey", R.string.bg_grey, R.style.ThemeOverlay_Wuminpy_Bg_Grey, R.color.bg_grey_preview),
    LAVENDER("lavender", R.string.bg_lavender, R.style.ThemeOverlay_Wuminpy_Bg_Lavender, R.color.bg_lavender_preview),
    INK("ink", R.string.bg_ink, R.style.ThemeOverlay_Wuminpy_Bg_Ink, R.color.bg_ink_preview),
    NAVY("navy", R.string.bg_navy, R.style.ThemeOverlay_Wuminpy_Bg_Navy, R.color.bg_navy_preview);

    private final String id;
    private final int labelRes;
    private final int overlayRes;
    private final int previewColorRes;

    BgPreset(String id, int labelRes, int overlayRes, int previewColorRes) {
        this.id = id;
        this.labelRes = labelRes;
        this.overlayRes = overlayRes;
        this.previewColorRes = previewColorRes;
    }

    public String id() {
        return id;
    }

    public int labelRes() {
        return labelRes;
    }

    public int overlayRes() {
        return overlayRes;
    }

    public int previewColorRes() {
        return previewColorRes;
    }

    /** 该档背景是不是深色：决定对话框/菜单等框架资源走夜间还是日间。 */
    public boolean isDark() {
        return this == INK || this == NAVY;
    }

    /** 该模式的默认背景档：日间明亮、夜间深色。首次使用或存值不合法时用它。 */
    @NonNull
    public static BgPreset defaultFor(boolean night) {
        return night ? INK : CREAM;
    }

    @NonNull
    public static BgPreset fromId(String id) {
        if (id != null) {
            for (BgPreset p : values()) {
                if (p.id.equals(id)) {
                    return p;
                }
            }
        }
        return LAVENDER;
    }
}
