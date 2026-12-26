package com.wumin.scriptapp;

import android.app.Activity;
import android.Manifest;
import android.content.pm.PackageManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import com.wumin.scriptapp.R;

import androidx.core.view.WindowCompat;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.ByteArrayOutputStream;

public class ScriptLaunchActivity extends Activity {
    private static final int REQUEST_ALL_FILES = 0x5710;
    private static final int REQUEST_LEGACY_STORAGE = 0x5711;
    private boolean storageChecked;
    private boolean launchStarted;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        setContentView(R.layout.activity_launch);
        StandaloneInsets.applySystemBarPadding(findViewById(R.id.launch_root));
        continueStartup();
    }

    /**
     * Shared-storage scripts rely on legacy/special access. Request it once on
     * this short-lived launcher, then continue even if the user declines.
     */
    private void continueStartup() {
        if (launchStarted) return;
        if (!storageChecked) {
            storageChecked = true;
            if (Build.VERSION.SDK_INT >= 30) {
                if (!Environment.isExternalStorageManager() && requestAllFilesAccess()) return;
            } else if (checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED
                    || checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{
                        Manifest.permission.READ_EXTERNAL_STORAGE,
                        Manifest.permission.WRITE_EXTERNAL_STORAGE
                }, REQUEST_LEGACY_STORAGE);
                return;
            }
        }
        launchWhenAssetsReady();
    }

    private boolean requestAllFilesAccess() {
        Intent app = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:" + getPackageName()));
        try {
            startActivityForResult(app, REQUEST_ALL_FILES);
            return true;
        } catch (RuntimeException ignored) {
            try {
                startActivityForResult(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
                        REQUEST_ALL_FILES);
                return true;
            } catch (RuntimeException failed) {
                android.util.Log.w("ScriptLaunchActivity", "all-files settings unavailable", failed);
                return false;
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_ALL_FILES) launchWhenAssetsReady();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_LEGACY_STORAGE) launchWhenAssetsReady();
    }

    private void launchWhenAssetsReady() {
        if (launchStarted) return;
        launchStarted = true;
        new Thread(() -> {
            Class<?> target = isUiScript() ? ScriptUIActivity.class : ScriptTerminalActivity.class;
            new Handler(Looper.getMainLooper()).post(() -> launch(target));
        }).start();
    }

    private void launch(Class<?> target) {
        Intent intent = new Intent(this, target);
        intent.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        startActivity(intent);
        finish();
        overridePendingTransition(0, 0);
    }

    private boolean isUiScript() {
        try {
            ApkOwnApp.getAssetsReadyLatch().await();
            File infoFile = new File(getFilesDir(), "script/script-info.json");
            if (infoFile.exists()) {
                JSONObject info = new JSONObject(readText(infoFile));
                if (info.has("ui")) return info.optBoolean("ui", false);
                String originalName = info.optString("originalName", "");
                return originalName.endsWith(".ui.py");
            }
        } catch (Exception e) {
            android.util.Log.w("ScriptLaunchActivity", "script type detection failed", e);
        }
        return false;
    }

    private static String readText(File file) throws Exception {
        try (FileInputStream in = new FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return out.toString("UTF-8");
        }
    }
}
