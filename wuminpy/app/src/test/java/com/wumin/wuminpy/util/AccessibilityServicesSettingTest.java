package com.wumin.wuminpy.util;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class AccessibilityServicesSettingTest {
    private static final String PKG = "com.wumin.wuminpy";
    private static final String SERVICE = "com.wumin.automation.PythonAccessibilityService";
    private static final String COMPONENT = PKG + "/" + SERVICE;
    private static final String OTHER = "com.other/.OtherService";

    @Test
    public void componentFormatsFullAndRelativeClassNames() {
        assertEquals(COMPONENT, AccessibilityServicesSetting.component(PKG, SERVICE));
        assertEquals("com.wumin.wuminpy/com.wumin.wuminpy.Svc",
                AccessibilityServicesSetting.component(PKG, ".Svc"));
        assertEquals("", AccessibilityServicesSetting.component(null, SERVICE));
    }

    @Test
    public void isEnabledMatchesFullRelativeAndColonSeparatedEntries() {
        assertFalse(AccessibilityServicesSetting.isEnabled(null, COMPONENT));
        assertFalse(AccessibilityServicesSetting.isEnabled("", COMPONENT));
        assertFalse(AccessibilityServicesSetting.isEnabled(OTHER, COMPONENT));
        assertTrue(AccessibilityServicesSetting.isEnabled(COMPONENT, COMPONENT));
        assertTrue(AccessibilityServicesSetting.isEnabled(
                OTHER + ":" + COMPONENT + ":com.third/.Svc", COMPONENT));
        assertTrue(AccessibilityServicesSetting.isEnabled(
                " " + OTHER + " : " + COMPONENT + " ", COMPONENT));
        assertTrue(AccessibilityServicesSetting.isEnabled(
                "com.example/.Svc", "com.example/com.example.Svc"));
        assertTrue(AccessibilityServicesSetting.isEnabled(
                "com.example/com.example.Svc", "com.example/com.example.Svc"));
        assertFalse(AccessibilityServicesSetting.isEnabled(
                "com.example/.Other", "com.example/com.example.Svc"));
    }

    @Test
    public void setEnabledAppendsWithoutDroppingOtherServices() {
        assertEquals(COMPONENT,
                AccessibilityServicesSetting.setEnabled(null, COMPONENT, true));
        assertEquals(OTHER + ":" + COMPONENT,
                AccessibilityServicesSetting.setEnabled(OTHER, COMPONENT, true));
        assertEquals(OTHER + ":" + COMPONENT,
                AccessibilityServicesSetting.setEnabled(OTHER + ":" + COMPONENT,
                        COMPONENT, true));
        String shortEntry = "com.example/.Svc";
        assertEquals("com.example/other.Other:" + shortEntry,
                AccessibilityServicesSetting.setEnabled(
                        "com.example/other.Other:" + shortEntry,
                        "com.example/com.example.Svc", true));
    }

    @Test
    public void setEnabledRemovesOnlyOurComponent() {
        assertEquals(OTHER, AccessibilityServicesSetting.setEnabled(
                OTHER + ":" + COMPONENT, COMPONENT, false));
        assertEquals("", AccessibilityServicesSetting.setEnabled(
                COMPONENT, COMPONENT, false));
        assertEquals(OTHER, AccessibilityServicesSetting.setEnabled(
                OTHER, COMPONENT, false));
        assertEquals("com.third/.Svc", AccessibilityServicesSetting.setEnabled(
                COMPONENT + ":com.third/.Svc", COMPONENT, false));
        assertEquals("com.example/other.Other", AccessibilityServicesSetting.setEnabled(
                "com.example/other.Other:com.example/.Svc",
                "com.example/com.example.Svc", false));
    }

    @Test
    public void shellCommandsEnableAndDisableCorrectly() {
        String[] enable = AccessibilityServicesSetting.shellCommands(
                COMPONENT, OTHER, true);
        assertArrayEquals(new String[]{
                "settings put secure enabled_accessibility_services '"
                        + OTHER + ":" + COMPONENT + "'",
                "settings put secure accessibility_enabled 1"
        }, enable);

        // Disabling while another service remains must not toggle the global flag.
        String[] disableOther = AccessibilityServicesSetting.shellCommands(
                COMPONENT, OTHER + ":" + COMPONENT, false);
        assertArrayEquals(new String[]{
                "settings put secure enabled_accessibility_services '" + OTHER + "'"
        }, disableOther);

        String[] disableLast = AccessibilityServicesSetting.shellCommands(
                COMPONENT, COMPONENT, false);
        assertArrayEquals(new String[]{
                "settings put secure enabled_accessibility_services ''",
                "settings put secure accessibility_enabled 0"
        }, disableLast);
    }

    @Test
    public void shellQuotingAndGrantCommand() {
        assertEquals("'plain'", AccessibilityServicesSetting.shellQuote("plain"));
        assertEquals("'a'\\''b'", AccessibilityServicesSetting.shellQuote("a'b"));
        assertEquals("''", AccessibilityServicesSetting.shellQuote(null));
        assertEquals("pm grant 'com.wumin.wuminpy' "
                        + "android.permission.WRITE_SECURE_SETTINGS",
                AccessibilityServicesSetting.grantCommand(PKG));
    }
}
