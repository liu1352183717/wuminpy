package com.wumin.wuminpy.util;

import com.wumin.automation.AutoRuntime;
import com.wumin.core.ShizukuApi;

import android.content.ContentResolver;
import android.content.Context;
import android.content.pm.PackageManager;
import android.Manifest;
import android.provider.Settings;

/**
 * Silent enable/disable for WuminPy's accessibility service.
 *
 * <p>Android only lets an app change {@code Settings.Secure}'s accessibility
 * list with the privileged {@code WRITE_SECURE_SETTINGS} permission (the same
 * one Auto.js-style apps are granted through ADB) or through a shell identity
 * such as Shizuku. When neither is available callers must send the user to the
 * system accessibility screen.</p>
 */
public final class AccessibilitySwitchHelper {
    private static final int COMMAND_TIMEOUT_SECONDS = 15;

    private AccessibilitySwitchHelper() {
    }

    public static String serviceComponent(Context context) {
        return AccessibilityServicesSetting.component(
                context.getPackageName(), AutoRuntime.accessibilityServiceClass().getName());
    }

    /** True when our service is listed as enabled in secure settings. */
    public static boolean isEnabled(Context context) {
        String enabled = Settings.Secure.getString(
                context.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return AccessibilityServicesSetting.isEnabled(enabled, serviceComponent(context));
    }

    public static boolean hasWriteSecureSettings(Context context) {
        return context.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static boolean canUseShizuku() {
        try {
            return ShizukuApi.isReady();
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Toggle our accessibility service without user interaction.
     *
     * <p>Call from a background thread: the first Shizuku UserService bind
     * waits for main-looper callbacks and fails fast on the main thread.
     * Returns true when secure settings end up in the requested state.</p>
     */
    public static boolean setEnabledSilently(Context context, boolean enabled) {
        String component = serviceComponent(context);
        ContentResolver resolver = context.getContentResolver();
        String current = Settings.Secure.getString(
                resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (AccessibilityServicesSetting.isEnabled(current, component) == enabled) {
            return true;
        }
        if (hasWriteSecureSettings(context)
                && writeDirect(resolver, current, component, enabled)) {
            return isEnabled(context) == enabled;
        }
        if (!canUseShizuku()) return false;

        // Upgrade the app once so later toggles keep working without Shizuku.
        if (!hasWriteSecureSettings(context)) {
            try {
                ShizukuApi.runCommand(
                        AccessibilityServicesSetting.grantCommand(context.getPackageName()),
                        COMMAND_TIMEOUT_SECONDS);
            } catch (Throwable ignored) {
            }
            if (hasWriteSecureSettings(context)) {
                current = Settings.Secure.getString(
                        resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
                if (writeDirect(resolver, current, component, enabled)) {
                    return isEnabled(context) == enabled;
                }
            }
        }

        // Fallback: let Shizuku's shell identity write the settings directly.
        current = Settings.Secure.getString(
                resolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        try {
            for (String command : AccessibilityServicesSetting.shellCommands(
                    component, current, enabled)) {
                ShizukuApi.runCommand(command, COMMAND_TIMEOUT_SECONDS);
            }
        } catch (Throwable ignored) {
            return false;
        }
        return isEnabled(context) == enabled;
    }

    private static boolean writeDirect(ContentResolver resolver, String current,
                                       String component, boolean enabled) {
        try {
            String target = AccessibilityServicesSetting.setEnabled(current, component, enabled);
            if (!Settings.Secure.putString(resolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, target)) {
                return false;
            }
            if (enabled || target.isEmpty()) {
                Settings.Secure.putInt(resolver, Settings.Secure.ACCESSIBILITY_ENABLED,
                        enabled ? 1 : 0);
            }
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
