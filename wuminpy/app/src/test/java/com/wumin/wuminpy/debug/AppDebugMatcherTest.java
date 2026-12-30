package com.wumin.wuminpy.debug;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AppDebugMatcherTest {
    @Test
    public void textMatchesExactOrContains() {
        assertTrue(AppDebugMatcher.matchesText("无障碍权限", "无障碍权限", false));
        assertFalse(AppDebugMatcher.matchesText("无障碍权限", "无障碍", false));
        assertTrue(AppDebugMatcher.matchesText("无障碍权限", "无障碍", true));
        assertFalse(AppDebugMatcher.matchesText(null, "无障碍", true));
        assertFalse(AppDebugMatcher.matchesText("x", "", false));
    }

    @Test
    public void idMatchesEntryNameAndFullResourceName() {
        assertTrue(AppDebugMatcher.matchesId("tv_title", "tv_title"));
        assertTrue(AppDebugMatcher.matchesId("tv_title", "com.wumin.wuminpy:id/tv_title"));
        assertTrue(AppDebugMatcher.matchesId("TV_Title", "tv_title"));
        assertFalse(AppDebugMatcher.matchesId("sw_item", "tv_title"));
        assertEquals("tv_title", AppDebugMatcher.normalizeId("pkg:id/tv_title"));
        assertEquals("", AppDebugMatcher.normalizeId(null));
    }

    @Test
    public void classMatchesFullOrSimpleName() {
        assertTrue(AppDebugMatcher.matchesClass(
                "android.widget.TextView", "android.widget.TextView"));
        assertTrue(AppDebugMatcher.matchesClass(
                "android.widget.TextView", "TextView"));
        assertTrue(AppDebugMatcher.matchesClass(
                "com.google.android.material.materialswitch.MaterialSwitch", "MaterialSwitch"));
        assertFalse(AppDebugMatcher.matchesClass("android.widget.TextView", "MaterialSwitch"));
        assertFalse(AppDebugMatcher.matchesClass("android.widget.TextView", ""));
        assertFalse(AppDebugMatcher.matchesClass(
                "android.widget.TextView", "android.widget.TextView$Inner"));
    }

    @Test
    public void pathMatchesTrimmedText() {
        assertTrue(AppDebugMatcher.matchesPath("0/0/1", " 0/0/1 "));
        assertFalse(AppDebugMatcher.matchesPath("0/0/1", "0/1/0"));
    }
}
