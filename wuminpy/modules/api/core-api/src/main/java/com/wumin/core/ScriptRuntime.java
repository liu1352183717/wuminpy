package com.wumin.core;

import androidx.lifecycle.LiveData;

import com.wumin.core.script.ScriptInfo;

import java.util.List;

public interface ScriptRuntime {
    String runScript(String filePath, boolean isDebug);

    void stopScript(String id);

    boolean isRunning(String id);

    int getRunningScriptCount();

    void refreshScriptList();

    LiveData<List<ScriptInfo>> getScriptListLive();
}
