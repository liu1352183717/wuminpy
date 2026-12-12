package com.wumin.core;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.os.Looper;

import com.hjq.permissions.XXPermissions;
import com.hjq.permissions.permission.PermissionLists;
import com.hjq.permissions.permission.base.IPermission;
import com.hjq.permissions.permission.dangerous.StandardDangerousPermission;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public final class PermissionUtils {
    private PermissionUtils() {}

    public static boolean checkAll(Context context, String[] permissions) {
        List<IPermission> list = toPermissionList(permissions);
        return list.isEmpty() || XXPermissions.isGrantedPermissions(context, list);
    }

    public static boolean checkAny(Context context, String[] permissions) {
        List<IPermission> list = toPermissionList(permissions);
        if (list.isEmpty()) return true;
        for (IPermission permission : list) {
            if (XXPermissions.isGrantedPermission(context, permission)) {
                return true;
            }
        }
        return false;
    }

    public static String[] missing(Context context, String[] permissions) {
        List<IPermission> denied = XXPermissions.getDeniedPermissions(context, toPermissionList(permissions));
        String[] result = new String[denied.size()];
        for (int i = 0; i < denied.size(); i++) {
            result[i] = denied.get(i).getPermissionName();
        }
        return result;
    }

    public static boolean request(Activity activity, String[] permissions) {
        return request(activity, permissions, false, 0L);
    }

    public static boolean requestSync(Activity activity, String[] permissions, long timeoutMs) {
        return request(activity, permissions, true, timeoutMs);
    }

    public static void openSettings(Context context) {
        XXPermissions.startPermissionActivity(context);
    }

    public static void openSettings(Activity activity, String[] permissions) {
        XXPermissions.startPermissionActivity(activity, toPermissionList(permissions));
    }

    public static String toPermissionName(String permission) {
        IPermission value = toPermission(permission);
        return value == null ? "" : value.getPermissionName();
    }

    private static boolean request(Activity activity, String[] permissions, boolean wait, long timeoutMs) {
        List<IPermission> list = toPermissionList(permissions);
        if (list.isEmpty() || XXPermissions.isGrantedPermissions(activity, list)) {
            return true;
        }
        if (wait && Looper.myLooper() == Looper.getMainLooper()) {
            activity.runOnUiThread(() -> XXPermissions.with(activity).permissions(list).request((granted, denied) -> {}));
            return false;
        }
        if (!wait) {
            activity.runOnUiThread(() -> XXPermissions.with(activity).permissions(list).request((granted, denied) -> {}));
            return true;
        }

        final boolean[] grantedAll = new boolean[]{false};
        CountDownLatch latch = new CountDownLatch(1);
        activity.runOnUiThread(() -> XXPermissions.with(activity).permissions(list).request((granted, denied) -> {
            grantedAll[0] = denied == null || denied.isEmpty();
            latch.countDown();
        }));
        try {
            if (timeoutMs <= 0) {
                latch.await();
            } else if (!latch.await(timeoutMs, TimeUnit.MILLISECONDS)) {
                return false;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        return grantedAll[0];
    }

    private static List<IPermission> toPermissionList(String[] permissions) {
        if (permissions == null || permissions.length == 0) {
            return Collections.emptyList();
        }
        List<IPermission> result = new ArrayList<>();
        for (String permission : permissions) {
            IPermission converted = toPermission(permission);
            if (converted != null) {
                result.add(converted);
            }
        }
        return result;
    }

    private static IPermission toPermission(String permission) {
        if (permission == null) return null;
        String raw = permission.trim();
        if (raw.isEmpty()) return null;
        String key = raw.toLowerCase(Locale.US).replace("-", "_").replace(" ", "_");
        if (key.startsWith("android.permission.")) {
            key = key.substring("android.permission.".length()).toLowerCase(Locale.US);
        }

        switch (key) {
            case "camera":
                return PermissionLists.getCameraPermission();
            case "record_audio":
            case "microphone":
                return PermissionLists.getRecordAudioPermission();
            case "read_external_storage":
            case "storage_read":
                return PermissionLists.getReadExternalStoragePermission();
            case "write_external_storage":
            case "storage_write":
            case "storage":
                return PermissionLists.getWriteExternalStoragePermission();
            case "manage_external_storage":
            case "all_files":
                return PermissionLists.getManageExternalStoragePermission();
            case "post_notifications":
            case "notification":
            case "notifications":
                return PermissionLists.getPostNotificationsPermission();
            case "system_alert_window":
            case "overlay":
            case "draw_overlays":
                return PermissionLists.getSystemAlertWindowPermission();
            case "write_settings":
                return PermissionLists.getWriteSettingsPermission();
            case "ignore_battery_optimizations":
            case "request_ignore_battery_optimizations":
            case "battery":
                return PermissionLists.getRequestIgnoreBatteryOptimizationsPermission();
            case "access_fine_location":
            case "fine_location":
                return PermissionLists.getAccessFineLocationPermission();
            case "access_coarse_location":
            case "coarse_location":
                return PermissionLists.getAccessCoarseLocationPermission();
            case "access_background_location":
            case "background_location":
                return PermissionLists.getAccessBackgroundLocationPermission();
            case "read_contacts":
                return PermissionLists.getReadContactsPermission();
            case "write_contacts":
                return PermissionLists.getWriteContactsPermission();
            case "call_phone":
                return PermissionLists.getCallPhonePermission();
            case "read_phone_state":
                return PermissionLists.getReadPhoneStatePermission();
            case "send_sms":
                return PermissionLists.getSendSmsPermission();
            case "read_sms":
                return PermissionLists.getReadSmsPermission();
            case "receive_sms":
                return PermissionLists.getReceiveSmsPermission();
            case "vibrate":
                return new StandardDangerousPermission(Manifest.permission.VIBRATE, 1);
            default:
                if (raw.startsWith("android.permission.")) {
                    return new StandardDangerousPermission(raw, 1);
                }
                return new StandardDangerousPermission("android.permission." + raw.toUpperCase(Locale.US), 1);
        }
    }
}
