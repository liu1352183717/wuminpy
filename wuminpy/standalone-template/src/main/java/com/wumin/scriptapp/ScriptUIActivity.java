package com.wumin.scriptapp;

import android.content.Intent;
import android.os.Bundle;

import com.wumin.python.PythonRunner;
import com.wumin.ui.PythonUIActivity;

import java.io.File;

/** Standalone wrapper that runs packaged .ui.py scripts through PythonUIActivity. */
public class ScriptUIActivity extends PythonUIActivity {
    private static final String STANDALONE_UI_SCRIPT_ID = "standalone_ui";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Intent intent = getIntent();
        File scriptFile = new File(getFilesDir(), "script/main.py");
        intent.putExtra("script_path", scriptFile.getAbsolutePath());
        intent.putExtra(PythonRunner.EXTRA_SCRIPT_ID, STANDALONE_UI_SCRIPT_ID);
        super.onCreate(savedInstanceState);
        StandalonePermissions.requestNotificationPermission(this);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
    }
}
