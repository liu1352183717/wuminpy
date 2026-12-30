package com.wumin.wuminpy.util;

import java.util.ArrayList;
import java.util.List;

/**
 * Pure string handling for the accessibility service list stored in
 * {@code Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES}.
 *
 * <p>Android stores enabled services as colon-separated component names such
 * as {@code com.example/.AutoService}. Keeping the parsing and command
 * construction free of Android framework calls makes it unit-testable.</p>
 */
public final class AccessibilityServicesSetting {
    private AccessibilityServicesSetting() {
    }

    /** Canonical {@code package/fully.qualified.Service} component string. */
    public static String component(String packageName, String serviceClassName) {
        if (packageName == null || serviceClassName == null) return "";
        String cls = serviceClassName.startsWith(".")
                ? packageName + serviceClassName : serviceClassName;
        return packageName + "/" + cls;
    }

    public static boolean isEnabled(String enabledList, String component) {
        for (String entry : entries(enabledList)) {
            if (sameComponent(entry, component)) return true;
        }
        return false;
    }

    /**
     * Add or remove {@code component} while preserving the order and original
     * spelling of every other service.
     */
    public static String setEnabled(String enabledList, String component, boolean enabled) {
        StringBuilder out = new StringBuilder();
        boolean present = false;
        for (String entry : entries(enabledList)) {
            if (sameComponent(entry, component)) {
                present = true;
                if (!enabled) continue;
            }
            if (out.length() > 0) out.append(':');
            out.append(entry);
        }
        if (enabled && !present) {
            if (out.length() > 0) out.append(':');
            out.append(component);
        }
        return out.toString();
    }

    /**
     * Shell commands for the Shizuku path. Enabling always sets the global
     * accessibility flag; disabling only clears it when no service remains,
     * so other accessibility services keep their current state.
     */
    public static String[] shellCommands(String component, String enabledList, boolean enabled) {
        String target = setEnabled(enabledList, component, enabled);
        List<String> commands = new ArrayList<>();
        commands.add("settings put secure enabled_accessibility_services "
                + shellQuote(target));
        if (enabled || target.isEmpty()) {
            commands.add("settings put secure accessibility_enabled "
                    + (enabled ? "1" : "0"));
        }
        return commands.toArray(new String[0]);
    }

    /** Commands that grant the app direct write access through Shizuku. */
    public static String grantCommand(String packageName) {
        return "pm grant " + shellQuote(packageName)
                + " android.permission.WRITE_SECURE_SETTINGS";
    }

    public static String shellQuote(String value) {
        if (value == null) value = "";
        return "'" + value.replace("'", "'\\''") + "'";
    }

    private static List<String> entries(String list) {
        List<String> result = new ArrayList<>();
        if (list == null) return result;
        for (String entry : list.split(":")) {
            String trimmed = entry.trim();
            if (!trimmed.isEmpty()) result.add(trimmed);
        }
        return result;
    }

    private static boolean sameComponent(String entry, String component) {
        if (entry == null || component == null) return false;
        String normalized = normalize(entry);
        return !normalized.isEmpty() && normalized.equals(normalize(component));
    }

    private static String normalize(String value) {
        int slash = value.indexOf('/');
        if (slash <= 0 || slash == value.length() - 1) return value.trim();
        String pkg = value.substring(0, slash).trim();
        String cls = value.substring(slash + 1).trim();
        if (cls.startsWith(".")) cls = pkg + cls;
        return pkg + "/" + cls;
    }
}
