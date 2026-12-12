package com.wumin.wuminpy.apkbuilder;

import android.content.Context;
import android.content.Intent;

import com.wumin.core.ApkBuildNavigation;

public class ApkBuildNavigationImpl implements ApkBuildNavigation {

    @Override
    public void open(Context context, String scriptPath, String projectPath) {
        Intent intent = new Intent(context, BuildApkActivity.class);
        if (projectPath != null) {
            intent.putExtra("project_path", projectPath);
        } else if (scriptPath != null) {
            intent.putExtra("script_path", scriptPath);
        }
        context.startActivity(intent);
    }
}
