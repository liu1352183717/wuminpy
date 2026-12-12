package com.wumin.core.ui.accent;

import java.util.HashSet;
import java.util.Set;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

public class AccentPresetTest {

    @Test
    public void idsAreUniqueAndLowercase() {
        Set<String> seen = new HashSet<>();
        for (AccentPreset p : AccentPreset.values()) {
            String id = p.id();
            assertEquals(id.toLowerCase(), id);
            assertTrue("duplicate id: " + id, seen.add(id));
        }
        assertEquals(10, AccentPreset.values().length);
    }

    @Test
    public void fromIdFallsBackToRose() {
        assertEquals(AccentPreset.ROSE, AccentPreset.fromId(null));
        assertEquals(AccentPreset.ROSE, AccentPreset.fromId("nope"));
        assertEquals(AccentPreset.ROSE, AccentPreset.fromId(""));
        assertEquals(AccentPreset.TEAL, AccentPreset.fromId("teal"));
    }

    @Test
    public void everyPresetHasOverlayAndLabel() {
        for (AccentPreset p : AccentPreset.values()) {
            assertNotEquals("overlay missing for " + p.id(), 0, p.overlayRes());
            assertNotEquals("label missing for " + p.id(), 0, p.labelRes());
            assertNotEquals("preview missing for " + p.id(), 0, p.previewColorRes());
        }
    }
}
