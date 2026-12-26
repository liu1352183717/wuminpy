package com.wumin.scriptapp;

import android.Manifest;
import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Build;

/** Runtime permissions required by standalone pages on Android 13+. */
final class StandalonePermissions {
    private static final int REQUEST_NOTIFICATIONS = 0x5701;

    private StandalonePermissions() {}

    static void requestNotificationPermission(Activity activity) {
        if (Build.VERSION.SDK_INT < 33) return;
        if (activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED) return;
        activity.requestPermissions(
                new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQUEST_NOTIFICATIONS);
    }
}
