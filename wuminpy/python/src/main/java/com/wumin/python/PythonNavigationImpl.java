package com.wumin.python;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.util.Log;

import androidx.core.content.ContextCompat;

import com.wumin.core.PythonNavigation;
import com.wumin.plugin.sdk.IPluginCallback;
import com.wumin.ui.PythonUIActivity;
import com.wumin.ui2.PythonUI2Activity;

public class PythonNavigationImpl implements PythonNavigation {
    private static String TAG = "PythonNavigationImpl";
    public static final String EXTRA_SCRIPT_ID = "script_id";

    @Override
    public void runPythonCode(Context context, String code) {
        PythonRunner.runCode(context, code);
    }

    @Override
    public void startPythonUIActivity(Context mAppContext, String filePath, String id, boolean isDebug) {
        Intent intent = new Intent(mAppContext, PythonUIActivity.class);
        intent.putExtra("script_path", filePath);
        intent.putExtra(EXTRA_SCRIPT_ID, id);
        intent.putExtra("is_debug", isDebug);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        mAppContext.startActivity(intent);
        Log.i(TAG, "启动 UI 脚本 id=" + id);
    }

    public void startPythonUI2Activity(Context context, String filePath, String id, boolean isDebug) {
        Intent intent = new Intent(context, PythonUI2Activity.class);
        intent.putExtra("script_path", filePath);
        intent.putExtra(EXTRA_SCRIPT_ID, id);
        intent.putExtra("is_debug", isDebug);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
        Log.i(TAG, "Start declarative UI script id=" + id);
    }

    @Override
    public void startPythonScriptService(Context mAppContext, String filePath, String id, boolean isDebug) {
        // Legacy path: start without AIDL bind (for backward compat)
        startPythonScriptService(mAppContext, filePath, id, isDebug, null);
    }

    /** Start a Python script with AIDL callback for bidirectional communication. */
    public void startPythonScriptService(Context mAppContext, String filePath, String id,
                                         boolean isDebug, IPluginCallback callback) {
        ScriptProcessPool.execute(mAppContext, filePath, id, isDebug, callback, null);
    }

    @Override
    public void startAIAgent(Context mAppContext, String filePath, String id) {
        Intent intent = new Intent(mAppContext, PythonAIAgentService.class);
        intent.putExtra("script_path", filePath);
        intent.putExtra(PythonRunner.EXTRA_SCRIPT_ID, id);
        mAppContext.startService(intent);
        Log.i("PythonNavigationImpl", "启动 AI Agent id=" + id);
    }

    @Override
    public void clearLogs() {
        PythonRunner.cleanup();
    }

    @Override
    public void registerFinishedReceiver(Context context) {
        BroadcastReceiver receiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                if (PythonRunner.ACTION_SCRIPT_FINISHED.equals(intent.getAction())) {
                    String scriptId = intent.getStringExtra(PythonRunner.EXTRA_SCRIPT_ID);
                    ScriptProcessPool.release(scriptId);
                }
            }
        };

        IntentFilter filter = new IntentFilter(PythonRunner.ACTION_SCRIPT_FINISHED);
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED);
    }
}
