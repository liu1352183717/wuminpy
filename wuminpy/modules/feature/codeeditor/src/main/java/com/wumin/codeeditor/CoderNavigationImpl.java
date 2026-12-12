package com.wumin.codeeditor;

import android.content.Context;
import com.wumin.logger.AppLog;

import androidx.lifecycle.LiveData;
import androidx.lifecycle.MediatorLiveData;

import com.wumin.core.CoderNavigation;
import com.wumin.core.ServiceRegistry;
import com.wumin.core.ScriptRuntime;
import com.wumin.core.TerminalNavigation;
import com.wumin.core.script.ScriptInfo;

import java.util.List;

/**
 * 完全依赖 ScriptManager 的 LiveData，不再自己维护状态
 */
public class CoderNavigationImpl implements CoderNavigation {

    private static final String TAG = "CoderNavigationImpl";

    private ScriptRuntime scriptRuntime;
    private String currentScriptId;                    // 只用于停止时查找
    private final MediatorLiveData<Boolean> isRunningLive = new MediatorLiveData<>();

    public CoderNavigationImpl() {
        isRunningLive.setValue(false);
    }

    public void init(Context context) {
        scriptRuntime = ServiceRegistry.INSTANCE.get(ScriptRuntime.class);
        isRunningLive.addSource(scriptRuntime.getScriptListLive(), this::onScriptListChanged);
    }

    private void onScriptListChanged(List<ScriptInfo> scripts) {
        boolean running = false;
        for (ScriptInfo info : scripts) {
            if (currentScriptId != null && currentScriptId.equals(info.id)
                    && info.state != ScriptInfo.State.FINISHED) {
                running = true;
                break;
            }
        }
        isRunningLive.setValue(running);

        if (!running && currentScriptId != null) {
            AppLog.i(TAG, "脚本已结束 id=" + currentScriptId);
            currentScriptId = null;
        }
    }

    public void runPythonFile(Context context, String filePath) {
        runPythonFile(context, filePath, false);
    }

    private boolean isCurrentScriptAlive() {
        if (currentScriptId == null || scriptRuntime == null) return false;
        try {
            List<ScriptInfo> scripts = scriptRuntime.getScriptListLive().getValue();
            if (scripts == null) return isScriptRunning();
            for (ScriptInfo info : scripts) {
                if (currentScriptId.equals(info.id) && info.state != ScriptInfo.State.FINISHED) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    public void runPythonFile(Context context, String filePath, boolean isDebug) {
        if (scriptRuntime == null) {
            scriptRuntime = ServiceRegistry.INSTANCE.get(ScriptRuntime.class);
        }
        // 上一次脚本还没完全停止时，忽略本次运行，避免两个脚本并发
        if (currentScriptId != null && isCurrentScriptAlive()) {
            AppLog.w(TAG, "上一次脚本仍在停止中，忽略本次运行 id=" + currentScriptId);
            return;
        }
        currentScriptId = scriptRuntime.runScript(filePath, isDebug);
        AppLog.i(TAG, (isDebug ? "调试脚本" : "启动脚本") + " id=" + currentScriptId);
    }

    public void stopCurrentScript() {
        if (currentScriptId != null) {
            AppLog.i(TAG, "请求停止脚本 id=" + currentScriptId);
            if (scriptRuntime != null) scriptRuntime.stopScript(currentScriptId);
            // 不要立即置 false：等脚本真正结束（LiveData 回调）再释放按钮，
            // 否则停止过程中还能点“运行”造成并发。
        }
    }

    public LiveData<Boolean> getIsRunningLive() {
        return isRunningLive;
    }

    public boolean isScriptRunning() {
        Boolean v = isRunningLive.getValue();
        return v != null && v;
    }

    public void navigateToB(Context context) {
        TerminalNavigation terminalNav = ServiceRegistry.INSTANCE.get(TerminalNavigation.class);
        terminalNav.startActivity(context);
    }

    @Override
    public void startActivity(Context context) { }

    public void destroy() {
        currentScriptId = null;
    }
}
