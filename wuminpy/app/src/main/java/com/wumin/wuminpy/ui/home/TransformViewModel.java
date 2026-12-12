package com.wumin.wuminpy.ui.home;

import android.app.Application;

import androidx.annotation.NonNull;

import com.wumin.core.AppConfig;
import com.wumin.wuminpy.ui.BaseFileBrowserViewModel;

import java.io.File;

public class TransformViewModel extends BaseFileBrowserViewModel {

    public TransformViewModel(@NonNull Application application) {
        super(application, "transform_prefs");
    }

    @Override
    protected File getRootDirectory(Application application) {
        File rootDir = AppConfig.ensureScriptDir();
        if (!rootDir.exists()) rootDir = application.getFilesDir();
        return rootDir;
    }
}
