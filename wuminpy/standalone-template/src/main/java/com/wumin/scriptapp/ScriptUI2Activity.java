package com.wumin.scriptapp;

import android.content.Intent;
import android.os.Bundle;

import com.wumin.python.PythonRunner;
import com.wumin.ui2.PythonUI2Activity;

import java.io.File;

/** Standalone wrapper for declarative .ui2.py scripts. */
public class ScriptUI2Activity extends PythonUI2Activity {
    private static final String SCRIPT_ID = "standalone_ui2";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        Intent intent = getIntent();
        File scriptFile = new File(getFilesDir(), "script/main.py");
        intent.putExtra("script_path", scriptFile.getAbsolutePath());
        intent.putExtra(PythonRunner.EXTRA_SCRIPT_ID, SCRIPT_ID);
        super.onCreate(savedInstanceState);
    }
}
