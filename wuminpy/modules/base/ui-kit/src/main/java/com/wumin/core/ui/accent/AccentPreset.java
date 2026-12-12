package com.wumin.core.ui.accent;

import com.wumin.core.ui.R;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

/**
 * 预设主色。每档编译成一个 ThemeOverlay，只覆盖 colorPrimary/Container/onContainer/outlineVariant；
 * 未知或空 id 一律回落到 {@link #ROSE}（默认档，与历史视觉一致）。
 */
public enum AccentPreset {
    ROSE("rose", R.string.accent_rose, R.style.ThemeOverlay_Wuminpy_Accent_Rose, R.color.accent_rose_preview),
    TEAL("teal", R.string.accent_teal, R.style.ThemeOverlay_Wuminpy_Accent_Teal, R.color.accent_teal_preview),
    INDIGO("indigo", R.string.accent_indigo, R.style.ThemeOverlay_Wuminpy_Accent_Indigo, R.color.accent_indigo_preview),
    AMBER("amber", R.string.accent_amber, R.style.ThemeOverlay_Wuminpy_Accent_Amber, R.color.accent_amber_preview),
    VIOLET("violet", R.string.accent_violet, R.style.ThemeOverlay_Wuminpy_Accent_Violet, R.color.accent_violet_preview),
    SLATE("slate", R.string.accent_slate, R.style.ThemeOverlay_Wuminpy_Accent_Slate, R.color.accent_slate_preview),
    MOSS("moss", R.string.accent_moss, R.style.ThemeOverlay_Wuminpy_Accent_Moss, R.color.accent_moss_preview),
    OCEAN("ocean", R.string.accent_ocean, R.style.ThemeOverlay_Wuminpy_Accent_Ocean, R.color.accent_ocean_preview),
    CLAY("clay", R.string.accent_clay, R.style.ThemeOverlay_Wuminpy_Accent_Clay, R.color.accent_clay_preview),
    GRAPHITE("graphite", R.string.accent_graphite, R.style.ThemeOverlay_Wuminpy_Accent_Graphite, R.color.accent_graphite_preview);

    private final String id;
    private final int labelRes;
    private final int overlayRes;
    private final int previewColorRes;

    AccentPreset(String id, int labelRes, int overlayRes, int previewColorRes) {
        this.id = id;
        this.labelRes = labelRes;
        this.overlayRes = overlayRes;
        this.previewColorRes = previewColorRes;
    }

    @NonNull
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

    @NonNull
    public static AccentPreset fromId(@Nullable String id) {
        if (id == null || id.isEmpty()) {
            return ROSE;
        }
        for (AccentPreset preset : values()) {
            if (preset.id.equals(id)) {
                return preset;
            }
        }
        return ROSE;
    }
}
