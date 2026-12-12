package com.wumin.python;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.IBinder;
import android.os.RemoteException;
import android.util.Log;
import android.widget.Toast;

import com.wumin.plugin.sdk.IPluginCallback;
import com.wumin.plugin.sdk.IPluginHost;
import com.wumin.python.pool.ScriptService1;
import com.wumin.python.pool.ScriptService2;
import com.wumin.python.pool.ScriptService3;
import com.wumin.python.pool.ScriptService4;
import com.wumin.python.pool.ScriptService5;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Process pool for Python scripts. Each script gets its own process.
 *
 * After startService, also binds to the service to get an IPluginHost
 * proxy for RPC calls and event delivery.
 */
public class ScriptProcessPool {
    private static final String TAG = "ScriptProcessPool";

    private static final Class<?>[] SERVICE_CLASSES = {
            ScriptService1.class, ScriptService2.class, ScriptService3.class,
            ScriptService4.class, ScriptService5.class
    };

    // scriptId → pool slot index
    private static final Map<String, Integer> runningScripts = new HashMap<>();
    private static final boolean[] isBusy = new boolean[SERVICE_CLASSES.length];

    // scriptId → AIDL host proxy (set after bind)
    private static final ConcurrentHashMap<String, IPluginHost> sScriptHosts = new ConcurrentHashMap<>();
    // scriptId → ServiceConnection (for unbind)
    private static final ConcurrentHashMap<String, ServiceConnection> sScriptBindings = new ConcurrentHashMap<>();

    /** Callback invoked after successful bind. */
    public interface BindCallback {
        void onBound(String scriptId, IPluginHost host);
        void onBindFailed(String scriptId, String error);
    }

    /**
     * Execute a Python script in a free process slot, then bind to get IPluginHost.
     */
    public static synchronized void execute(Context context, String filePath, String scriptId,
                                            boolean isDebug, IPluginCallback hostCallback,
                                            BindCallback callback) {
        reapStale();
        // 1. Find free slot
        int targetIndex = -1;
        for (int i = 0; i < isBusy.length; i++) {
            if (!isBusy[i]) {
                targetIndex = i;
                break;
            }
        }

        if (targetIndex == -1) {
            Log.e(TAG, "进程池已满，无法运行脚本: " + filePath);
            Toast.makeText(context, "进程池已满，无法运行脚本: " + filePath, Toast.LENGTH_SHORT).show();
            if (callback != null) callback.onBindFailed(scriptId, "Pool full");
            return;
        }

        isBusy[targetIndex] = true;
        runningScripts.put(scriptId, targetIndex);
        Log.i(TAG, "脚本 " + scriptId + " 分配到进程池索引: " + targetIndex);

        Class<?> serviceClass = SERVICE_CLASSES[targetIndex];

        // 2. Start the service
        Intent intent = new Intent(context, serviceClass);
        intent.putExtra("script_path", filePath);
        intent.putExtra("is_debug", isDebug);
        intent.putExtra(PythonRunner.EXTRA_SCRIPT_ID, scriptId);
        try {
            context.startService(intent);
        } catch (Exception e) {
            Log.e(TAG, "startService failed for " + scriptId, e);
            cleanupFailedStart(context, intent, scriptId, null);
            if (callback != null) callback.onBindFailed(scriptId, e.getMessage());
            return;
        }

        // 3. Bind to get IPluginHost, then activate
        final ServiceConnection[] connHolder = new ServiceConnection[1];
        connHolder[0] = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
                IPluginHost host = IPluginHost.Stub.asInterface(service);
                sScriptHosts.put(scriptId, host);
                sScriptBindings.put(scriptId, connHolder[0]);

                // Activate the script with host callback
                Bundle config = new Bundle();
                if (hostCallback != null) {
                    config.putBinder(com.wumin.plugin.sdk.PluginConstants.KEY_HOST_CALLBACK,
                            hostCallback.asBinder());
                }
                config.putInt(com.wumin.plugin.sdk.PluginConstants.KEY_PROTOCOL_VERSION,
                        com.wumin.plugin.sdk.PluginConstants.PROTOCOL_VERSION);
                try {
                    host.onActivate(config);
                    Log.i(TAG, "脚本已激活: " + scriptId);
                    if (callback != null) callback.onBound(scriptId, host);
                } catch (RemoteException e) {
                    Log.e(TAG, "onActivate failed: " + scriptId, e);
                    cleanupFailedStart(context, intent, scriptId, connHolder[0]);
                    if (callback != null) callback.onBindFailed(scriptId, e.getMessage());
                }
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                sScriptHosts.remove(scriptId);
                sScriptBindings.remove(scriptId);
                Log.w(TAG, "Service disconnected: " + scriptId);
            }
        };

        boolean bound = context.bindService(intent, connHolder[0], Context.BIND_AUTO_CREATE);
        if (!bound) {
            Log.e(TAG, "bindService failed for " + scriptId);
            cleanupFailedStart(context, intent, scriptId, null);
            if (callback != null) callback.onBindFailed(scriptId, "bindService returned false");
        }
    }

    /** Get IPluginHost for a running script. */
    public static IPluginHost getHost(String scriptId) {
        return sScriptHosts.get(scriptId);
    }

    /** Call an RPC method on a running script. */
    public static Bundle callScript(String scriptId, String method, Bundle params) {
        IPluginHost host = sScriptHosts.get(scriptId);
        if (host == null) {
            Bundle error = new Bundle();
            error.putString("error", "Script not bound: " + scriptId);
            return error;
        }
        try {
            return host.call(method, params != null ? params : new Bundle());
        } catch (RemoteException e) {
            Bundle error = new Bundle();
            error.putString("error", e.getMessage());
            return error;
        }
    }

    /** Send an event to a running script. */
    public static void sendEventToScript(String scriptId, String eventType, Bundle data) {
        IPluginHost host = sScriptHosts.get(scriptId);
        if (host != null) {
            try {
                host.onEvent(eventType, data);
            } catch (RemoteException ignored) {}
        }
    }

    /** Release slot when script finishes. Unbinds and cleans up. */
    /** 回收已结束但未释放的槽位（防止池账目泄漏）。 */
    private static void reapStale() {
        Iterator<Map.Entry<String, Integer>> it = runningScripts.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Integer> e = it.next();
            boolean alive;
            try {
                alive = ScriptManager.getInstance().isRunning(e.getKey());
            } catch (Throwable t) {
                alive = true;
            }
            if (alive) continue;
            int idx = e.getValue();
            if (idx >= 0 && idx < isBusy.length) isBusy[idx] = false;
            sScriptHosts.remove(e.getKey());
            ServiceConnection conn = sScriptBindings.remove(e.getKey());
            if (conn != null) {
                try {
                    Context c = PythonRunner.getAppContext();
                    if (c != null) c.unbindService(conn);
                } catch (Exception ignored) {
                }
            }
            Log.w(TAG, "回收失效槽位 " + idx + " (" + e.getKey() + ")");
            it.remove();
        }
    }

    /** 强制重置所有槽位：停止 5 个脚本进程并清空状态（用于卡死恢复）。 */
    public static synchronized void forceReset(Context context) {
        Log.w(TAG, "强制重置脚本进程池");
        for (Map.Entry<String, ServiceConnection> e : sScriptBindings.entrySet()) {
            try {
                if (context != null) context.unbindService(e.getValue());
            } catch (Exception ignored) {
            }
        }
        sScriptBindings.clear();
        sScriptHosts.clear();
        runningScripts.clear();
        for (int i = 0; i < SERVICE_CLASSES.length; i++) {
            isBusy[i] = false;
            try {
                if (context != null) {
                    context.stopService(new Intent(context, SERVICE_CLASSES[i]));
                }
            } catch (Exception ignored) {
            }
        }
    }

    /** 当前池状态。 */
    public static synchronized Bundle status() {
        reapStale();
        Bundle b = new Bundle();
        int busy = 0;
        for (boolean v : isBusy) if (v) busy++;
        b.putInt("slots", isBusy.length);
        b.putInt("busy", busy);
        b.putInt("free", isBusy.length - busy);
        b.putInt("running", runningScripts.size());
        return b;
    }

    public static synchronized void release(String scriptId) {
        if (scriptId == null) {
            return;
        }

        // Unbind
        ServiceConnection conn = sScriptBindings.remove(scriptId);
        if (conn != null) {
            try {
                Context appContext = PythonRunner.getAppContext();
                if (appContext != null) {
                    appContext.unbindService(conn);
                }
            } catch (Exception ignored) {}
        }
        sScriptHosts.remove(scriptId);

        // Free slot
        if (runningScripts.containsKey(scriptId)) {
            int index = runningScripts.remove(scriptId);
            isBusy[index] = false;
            Log.i(TAG, "进程池释放索引 " + index + " (脚本 " + scriptId + " 已结束)");
        }
    }

    /** Cleanup any resources reserved before a script was fully activated. */
    private static synchronized void cleanupFailedStart(Context context, Intent intent,
                                                        String scriptId,
                                                        ServiceConnection conn) {
        if (scriptId == null) {
            return;
        }

        ServiceConnection storedConn = sScriptBindings.remove(scriptId);
        ServiceConnection connToUnbind = storedConn != null ? storedConn : conn;
        if (connToUnbind != null) {
            try {
                context.unbindService(connToUnbind);
            } catch (Exception ignored) {}
        }

        sScriptHosts.remove(scriptId);

        Integer index = runningScripts.remove(scriptId);
        if (index != null && index >= 0 && index < isBusy.length) {
            isBusy[index] = false;
            Log.i(TAG, "Released process pool slot after failed start: " + index
                    + " (script " + scriptId + ")");
        }

        try {
            context.stopService(intent);
        } catch (Exception ignored) {}
    }
}
