package com.wumin.python;

import com.wumin.core.PythonNavigation;
import com.wumin.plugin.sdk.IPluginCallback;
import com.wumin.python.runtime.PythonRuntimeManager;
import com.wumin.ui.PythonUIActivity;

import android.content.Context;
import android.content.Intent;
import android.util.Log;

public class PythonNavigationImpl implements PythonNavigation {
    private static String TAG = "PythonNavigationImpl";
    public static final String EXTRA_SCRIPT_ID = "script_id";

    @Override
    public void runPythonCode(Context context, String code) {
        PythonRunner.Result result = PythonRunner.execute(context, PythonRunner.Request.code(code));
        if (!result.succeeded()) throw new IllegalStateException(result.error());
    }

    @Override
    public void startPythonUIActivity(Context mAppContext, String filePath, String id, boolean isDebug) {
        Intent intent = new Intent(mAppContext, PythonUIActivity.class);
        intent.putExtra("script_path", filePath);
        intent.putExtra(EXTRA_SCRIPT_ID, id);
        intent.putExtra("is_debug", isDebug);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        PythonRuntimeManager.getInstance().startDedicated(mAppContext, intent, "ui_script");
        Log.i(TAG, "启动 UI 脚本 id=" + id);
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

    /**
     * 按任务类型启动脚本服务。
     *
     * @return null 表示已受理（启动或排队）；否则为拒绝原因：BUSY / QUEUE_FULL / DUPLICATE。
     */
    public String startPythonScriptServiceTyped(Context mAppContext, String filePath, String id,
                                                boolean isDebug, IPluginCallback callback,
                                                String taskType) {
        return PythonRuntimeManager.getInstance().executeTyped(
                mAppContext, filePath, id, isDebug, callback, null, taskType);
    }

    @Override
    public void startAIAgent(Context mAppContext, String filePath, String id) {
        Intent intent = new Intent(mAppContext, PythonAIAgentService.class);
        intent.putExtra("script_path", filePath);
        intent.putExtra(PythonRunner.EXTRA_SCRIPT_ID, id);
        PythonRuntimeManager.getInstance().startDedicated(mAppContext, intent, "ai_service");
        Log.i("PythonNavigationImpl", "启动 AI Agent id=" + id);
    }

    @Override
    public void clearLogs() {
        PythonRunner.cleanup();
    }

    @Override
    public void registerFinishedReceiver(Context context) {
        // 结束广播的统一接收器在 PythonRuntimeManager.init 里注册（带 generation 校验）。
        PythonRuntimeManager.getInstance().init(context);
    }
}
