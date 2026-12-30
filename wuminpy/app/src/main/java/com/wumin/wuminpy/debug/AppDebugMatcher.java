package com.wumin.wuminpy.debug;

import java.util.Locale;

/** 纯 Java 的通用 View 选择器匹配逻辑，便于电脑端单测。 */
public final class AppDebugMatcher {
    private AppDebugMatcher() {
    }

    public static boolean matchesText(String actual, String expected, boolean contains) {
        if (actual == null || expected == null || expected.isEmpty()) return false;
        return contains ? actual.contains(expected) : actual.equals(expected);
    }

    public static boolean matchesId(String actualEntryName, String expected) {
        String a = normalizeId(actualEntryName);
        String b = normalizeId(expected);
        return !a.isEmpty() && a.equals(b);
    }

    public static boolean matchesClass(String actualFullName, String expected) {
        if (actualFullName == null || expected == null || expected.isEmpty()) return false;
        if (actualFullName.equals(expected)) return true;
        if (expected.indexOf('.') >= 0) return false;
        int dot = Math.max(actualFullName.lastIndexOf('.'), actualFullName.lastIndexOf('$'));
        String simple = dot >= 0 ? actualFullName.substring(dot + 1) : actualFullName;
        return simple.equals(expected);
    }

    public static boolean matchesPath(String actualPath, String expected) {
        return actualPath != null && expected != null
                && actualPath.trim().equals(expected.trim());
    }

    public static String normalizeId(String value) {
        if (value == null) return "";
        String s = value.trim();
        int slash = s.lastIndexOf('/');
        if (slash >= 0) s = s.substring(slash + 1);
        int colon = s.lastIndexOf(':');
        if (colon >= 0) s = s.substring(colon + 1);
        return s.toLowerCase(Locale.ROOT);
    }
}
