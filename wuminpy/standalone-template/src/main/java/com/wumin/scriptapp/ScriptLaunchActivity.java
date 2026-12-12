package com.wumin.scriptapp;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import com.wumin.scriptapp.R;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.ByteArrayOutputStream;

public class ScriptLaunchActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_launch);
        new Thread(() -> {
            Class<?> target = isUi2Script()
                    ? ScriptUI2Activity.class
                    : isUiScript() ? ScriptUIActivity.class : ScriptTerminalActivity.class;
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
                return originalName.endsWith(".ui.py") || originalName.endsWith(".ui2.py");
            }
        } catch (Exception e) {
            android.util.Log.w("ScriptLaunchActivity", "script type detection failed", e);
        }
        return false;
    }

    private boolean isUi2Script() {
        try {
            ApkOwnApp.getAssetsReadyLatch().await();
            File infoFile = new File(getFilesDir(), "script/script-info.json");
            if (!infoFile.exists()) return false;
            JSONObject info = new JSONObject(readText(infoFile));
            if (info.has("ui2")) return info.optBoolean("ui2", false);
            return info.optString("originalName", "").endsWith(".ui2.py");
        } catch (Exception e) {
            android.util.Log.w("ScriptLaunchActivity", "UI2 script detection failed", e);
            return false;
        }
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
