package com.wumin.core;

import java.util.List;

import com.wumin.core.script.ScriptInfo;

import androidx.lifecycle.LiveData;

public interface ScriptRuntime {
    String runScript(String filePath, boolean isDebug);

    /**
     * 带任务类型的执行入口（任务类型见 PythonExec.TYPE_*）。
     * 默认实现退化为两参版本，方便旧实现兼容。
     */
    default String runScript(String filePath, boolean isDebug, String taskType) {
        return runScript(filePath, isDebug);
    }

    /** UI 脚本编辑器打开时提前预热 UI 解释器（默认无操作）。 */
    default void hintUiWarmup(android.content.Context context) {
    }

    void stopScript(String id);

    boolean isRunning(String id);

    int getRunningScriptCount();

    void refreshScriptList();

    LiveData<List<ScriptInfo>> getScriptListLive();
}
