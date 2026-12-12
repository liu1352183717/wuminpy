package com.wumin.wuminpy.theme;

import org.junit.Test;

import com.wumin.core.ui.accent.AccentStore;
import com.wumin.core.ui.accent.BgPreset;

import static org.junit.Assert.assertEquals;

public class BgPresetModeTest {

    @Test
    public void default_cream_by_day_ink_by_night() {
        assertEquals(BgPreset.CREAM, BgPreset.defaultFor(false));
        assertEquals(BgPreset.INK, BgPreset.defaultFor(true));
    }

    @Test
    public void keys_are_per_mode() {
        assertEquals("bg_day", AccentStore.bgKey(false));
        assertEquals("bg_night", AccentStore.bgKey(true));
    }

    @Test
    public void resolveBg_accepts_known_id_in_both_modes() {
        assertEquals(BgPreset.INK, AccentStore.resolveBg("ink", true));
        assertEquals(BgPreset.INK, AccentStore.resolveBg("ink", false));
    }

    @Test
    public void resolveBg_falls_back_to_mode_default() {
        assertEquals(BgPreset.INK, AccentStore.resolveBg("bogus", true));
        assertEquals(BgPreset.CREAM, AccentStore.resolveBg("bogus", false));
        assertEquals(BgPreset.INK, AccentStore.resolveBg(null, true));
    }
}
