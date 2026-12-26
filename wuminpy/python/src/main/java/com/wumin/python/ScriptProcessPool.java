package com.wumin.python;

import com.wumin.plugin.sdk.IPluginCallback;
import com.wumin.plugin.sdk.IPluginHost;
import com.wumin.python.runtime.PythonRuntimeManager;

import android.content.Context;
import android.os.Bundle;

/**
 * 兼容门面：脚本进程池的具体实现已经迁到 {@link PythonRuntimeManager}。
 *
 * <p>保留全部旧静态入口，供旧调用方 / 插件 / 诊断工具继续使用；
 * 新代码应直接使用 {@link PythonRuntimeManager#getInstance()}。</p>
 */
public class ScriptProcessPool {
    private static final String TAG = "ScriptProcessPool";

    /** Callback invoked after successful bind. */
    public interface BindCallback extends PythonRuntimeManager.BindCallback {
    }

    /**
     * Execute a Python script in a free process slot, then bind to get IPluginHost.
     * 默认按 user 任务类型（可排队）。
     */
    public static void execute(Context context, String filePath, String scriptId,
                               boolean isDebug, IPluginCallback hostCallback,
                               BindCallback callback) {
        executeTyped(context, filePath, scriptId, isDebug, hostCallback, callback,
                com.wumin.python.api.PythonExec.TYPE_USER);
    }

    /**
     * 按任务类型执行脚本。
     *
     * @return null 表示已受理（启动或排队）；否则为拒绝原因：BUSY / QUEUE_FULL / DUPLICATE。
     */
    public static String executeTyped(Context context, String filePath, String scriptId,
                                      boolean isDebug, IPluginCallback hostCallback,
                                      BindCallback callback, String taskType) {
        return PythonRuntimeManager.getInstance().executeTyped(
                context, filePath, scriptId, isDebug, hostCallback, callback, taskType);
    }

    /** Get IPluginHost for a running script. */
    public static IPluginHost getHost(String scriptId) {
        return PythonRuntimeManager.getInstance().getHost(scriptId);
    }

    /** Call an RPC method on a running script. */
    public static Bundle callScript(String scriptId, String method, Bundle params) {
        return PythonRuntimeManager.getInstance().callScript(scriptId, method, params);
    }

    /** Send an event to a running script. */
    public static void sendEventToScript(String scriptId, String eventType, Bundle data) {
        PythonRuntimeManager.getInstance().sendEventToScript(scriptId, eventType, data);
    }

    /** 旧结束广播入口：只标记结束，等进程退出后释放槽位。 */
    public static void release(String scriptId) {
        PythonRuntimeManager.getInstance().release(scriptId);
    }

    /** 强制重置所有槽位：停止脚本进程并清空状态（用于卡死恢复）。 */
    public static void forceReset(Context context) {
        PythonRuntimeManager.getInstance().forceReset(context);
    }

    /** 当前池状态（含 slots/busy/free/running/queued/slots_detail/tasks）。 */
    public static Bundle status() {
        return PythonRuntimeManager.getInstance().status();
    }
}
