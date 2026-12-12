package com.wumin.core;

import android.content.Context;

public interface PythonNavigation {

    void runPythonCode(Context context, String code);

    void startAIAgent(Context mAppContext, String filePath, String id);

    void clearLogs();

    void startPythonUIActivity(Context mAppContext, String filePath, String id, boolean isDebug);

    void startPythonScriptService(Context mAppContext, String filePath, String id, boolean isDebug);

    void registerFinishedReceiver(Context context);
}
