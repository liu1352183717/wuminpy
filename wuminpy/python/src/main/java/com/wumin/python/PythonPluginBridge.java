package com.wumin.python;

import android.content.Context;
import android.os.Bundle;
import android.os.RemoteException;
import android.util.Log;

import com.wumin.core.ServiceRegistry;
import com.wumin.core.plugin.IPluginManager;
import com.wumin.plugin.sdk.IPluginCallback;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Bridge called from Python scripts via wumin.bridge JavaClass.
 *
 * Communication model:
 *   Host → Script: IPluginHost.call() / onEvent() → queueIncomingEvent → Python SDK poll
 *   Script → Host: sendEvent() / updateStatus() → IPluginCallback (AIDL, preferred)
 *                   or PluginManager.broadcastEvent (fallback)
 */
public class PythonPluginBridge {

    // Volatile — set before each script's tick.
    private static volatile String sPluginId;

    // Incoming event queue for in-process delivery
    private static final ConcurrentLinkedQueue<String> sIncomingEvents = new ConcurrentLinkedQueue<>();
    private static final int MAX_INCOMING_EVENTS = 200;

    // Activation config
    private static volatile String sActivationConfig;

    // AIDL callback to host (set by PythonScriptService when onActivate is called)
    private static volatile IPluginCallback sHostCallback;

    // In-process synchronous call result mechanism
    private static final ConcurrentHashMap<String, Bundle> sCallResults = new ConcurrentHashMap<>();
    private static final Object sCallLock = new Object();

    // ---- Plugin ID ----

    public static void setPluginId(String pluginId) {
        sPluginId = pluginId;
    }

    public static String getPluginId() {
        return sPluginId;
    }

    // ---- Host callback (AIDL) ----

    /** Set by PythonScriptService when the host binds and activates this script. */
    public static void setHostCallback(IPluginCallback callback) {
        sHostCallback = callback;
    }

    public static IPluginCallback getHostCallback() {
        return sHostCallback;
    }

    // ---- Context / PluginManager ----

    private static IPluginManager getPluginManager() {
        return ServiceRegistry.INSTANCE.get(IPluginManager.class);
    }

    private static Context getContext() {
        Context ctx = PythonRunner.getAppContext();
        if (ctx == null) {
            android.util.Log.w("PythonPluginBridge", "getContext returned null");
        }
        return ctx;
    }

    // ---- Activation config ----

    public static void setActivationConfig(String configJson) {
        sActivationConfig = configJson;
    }

    public static String getActivationConfig() {
        String cfg = sActivationConfig;
        sActivationConfig = null;
        return cfg != null ? cfg : "{}";
    }

    // ---- Event queuing (host → script) ----

    /** Queue an event for consumption by the Python SDK poll loop. */
    public static void queueIncomingEvent(String eventType, String jsonData) {
        try {
            org.json.JSONObject event = new org.json.JSONObject();
            event.put("type", eventType);
            if (jsonData != null && !jsonData.isEmpty()) {
                event.put("data", new org.json.JSONObject(jsonData));
            } else {
                event.put("data", new org.json.JSONObject());
            }
            sIncomingEvents.add(event.toString());
            while (sIncomingEvents.size() > MAX_INCOMING_EVENTS) {
                sIncomingEvents.poll();
            }
        } catch (Exception e) {
            // ignore malformed events
        }
    }

    /** Poll accumulated events as a JSON array. Called from Python SDK main loop. */
    public static String pollEvents() {
        if (sIncomingEvents.isEmpty()) return "[]";
        org.json.JSONArray arr = new org.json.JSONArray();
        String item;
        while ((item = sIncomingEvents.poll()) != null) {
            try {
                arr.put(new org.json.JSONObject(item));
            } catch (Exception e) {
                // skip malformed
            }
        }
        return arr.toString();
    }

    // ---- sendEvent (script → host) ----

    /** Send an event to the host. Uses AIDL callback if available, falls back to PluginManager. */
    public static void sendEvent(String eventType, String jsonData) {
        IPluginCallback cb = sHostCallback;
        if (cb != null) {
            try {
                Bundle data = new Bundle();
                data.putString("json", jsonData);
                data.putString("pluginId", getPluginId());
                cb.sendEvent(eventType, data);
                return;
            } catch (RemoteException e) {
                android.util.Log.e("PythonPluginBridge", "sendEvent via callback failed: " + e.getMessage());
            }
        }

        // Fallback: PluginManager broadcast (for scripts not bound via AIDL)
        IPluginManager pm = getPluginManager();
        if (pm != null) {
            Bundle data = new Bundle();
            data.putString("json", jsonData);
            data.putString("pluginId", getPluginId());
            try {
                pm.broadcastEvent(eventType, data);
            } catch (Exception e) {
                android.util.Log.e("PythonPluginBridge", "sendEvent failed: " + e.getMessage());
            }
        }
    }

    // ---- Status update (script → host) ----

    public static void updateStatus(int statusCode, String message) {
        IPluginCallback cb = sHostCallback;
        if (cb != null) {
            try {
                cb.onStatusChanged(statusCode, message);
                return;
            } catch (RemoteException e) {
                android.util.Log.e("PythonPluginBridge", "updateStatus via callback failed: " + e.getMessage());
            }
        }

        // Fallback
        Bundle data = new Bundle();
        data.putInt("statusCode", statusCode);
        data.putString("message", message);
        data.putString("pluginId", getPluginId());
        sendEvent("_plugin_status", bundleToJson(data));
    }

    // ---- Synchronous call result (in-process, script → host) ----

    /**
     * Called by Python SDK after handling a _python_plugin_call.
     * Wakes up the waiting AIDL call() thread.
     */
    public static void setCallResult(String callId, String resultJson) {
        Bundle result = new Bundle();
        try {
            org.json.JSONObject json = new org.json.JSONObject(resultJson);
            java.util.Iterator<String> keys = json.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                Object val = json.get(key);
                if (val instanceof String) result.putString(key, (String) val);
                else if (val instanceof Integer) result.putInt(key, (Integer) val);
                else if (val instanceof Boolean) result.putBoolean(key, (Boolean) val);
                else if (val instanceof Double) result.putDouble(key, (Double) val);
                else result.putString(key, String.valueOf(val));
            }
        } catch (Exception e) {
            result.putString("_raw", resultJson);
        }
        sCallResults.put(callId, result);
        synchronized (sCallLock) {
            sCallLock.notifyAll();
        }
    }

    /**
     * Wait for a call result from the Python script. Called by AIDL call().
     */
    public static Bundle waitForCallResult(String callId, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        synchronized (sCallLock) {
            while (true) {
                Bundle result = sCallResults.remove(callId);
                if (result != null) return result;
                long remaining = deadline - System.currentTimeMillis();
                if (remaining <= 0) {
                    sCallResults.remove(callId);
                    Bundle error = new Bundle();
                    error.putString("error", "Call timeout");
                    return error;
                }
                try {
                    sCallLock.wait(remaining);
                } catch (InterruptedException e) {
                    Bundle error = new Bundle();
                    error.putString("error", "Interrupted");
                    return error;
                }
            }
        }
    }

    // ---- RPC: call another plugin / host service (script → other script) ----

    /**
     * Call a method on another plugin or script.
     * Routes through ScriptProcessPool for Python scripts first,
     * then falls back to PluginManager for APK plugins.
     */
    /**
     * Call a plugin RPC method with an optional timeout.
     * @param timeoutMs 0 = no timeout (blocking), >0 = timeout in milliseconds
     */
    public static String callPluginWithTimeout(String targetPluginId, String method,
                                                String jsonParams, long timeoutMs) {
        android.util.Log.i("PythonPluginBridge", "callPlugin: target=" + targetPluginId
                + " method=" + method + " timeout=" + timeoutMs + " caller=" + getPluginId());

        Bundle params = buildParamsBundle(jsonParams);

        // 1. Try ScriptProcessPool (Python scripts)
        Bundle result = ScriptProcessPool.callScript(targetPluginId, method, params);
        if (result != null && !result.containsKey("error")) {
            return bundleToJson(result);
        }

        // 2. Try PluginManager with timeout
        IPluginManager pm = getPluginManager();
        if (pm != null) {
            Bundle pmResult = pm.callPlugin(targetPluginId, method, params, timeoutMs);
            if (pmResult != null) {
                String err = pmResult.getString("error");
                if (err == null || (!err.contains("not active") && !err.contains("not found"))) {
                    return bundleToJson(pmResult);
                }
            }
        }

        // 3. Cross-process: proxy through AIDL callback
        IPluginCallback cb = sHostCallback;
        if (cb != null) {
            try {
                Bundle proxyParams = new Bundle();
                proxyParams.putString("target", targetPluginId);
                proxyParams.putString("method", method);
                proxyParams.putBundle("params", params);
                proxyParams.putLong("timeoutMs", timeoutMs);
                Bundle proxyResult = cb.requestHostService("_cross_call", proxyParams);
                if (proxyResult != null) {
                    return bundleToJson(proxyResult);
                }
            } catch (RemoteException e) {
                Log.w("PythonPluginBridge", "Cross-process callPlugin failed: " + e.getMessage());
            }
        }

        return "{\"error\":\"PluginManager not available\"}";
    }

    public static String callPlugin(String targetPluginId, String method, String jsonParams) {
        return callPluginWithTimeout(targetPluginId, method, jsonParams, 0);
    }

    public static String requestHostService(String serviceName, String jsonParams) {
        IPluginManager pm = getPluginManager();
        if (pm != null) {
            Bundle params = new Bundle();
            params.putString("json", jsonParams);
            Bundle result = pm.requestHostService(serviceName, params);
            if (result != null) {
                return bundleToJson(result);
            }
            return "{}";
        }
        return "{}";
    }

    // ---- JSON helpers ----

    private static Bundle buildParamsBundle(String jsonParams) {
        Bundle params = new Bundle();
        if (jsonParams != null && !jsonParams.isEmpty() && !"{}".equals(jsonParams)) {
            try {
                org.json.JSONObject obj = new org.json.JSONObject(jsonParams);
                java.util.Iterator<String> keys = obj.keys();
                while (keys.hasNext()) {
                    String key = keys.next();
                    Object val = obj.get(key);
                    if (val instanceof String) params.putString(key, (String) val);
                    else if (val instanceof Integer) params.putInt(key, (Integer) val);
                    else if (val instanceof Boolean) params.putBoolean(key, (Boolean) val);
                    else if (val instanceof Double) params.putDouble(key, (Double) val);
                    else params.putString(key, String.valueOf(val));
                }
            } catch (Exception e) {
                params.putString("_raw", jsonParams);
            }
        }
        return params;
    }

    private static String bundleToJson(Bundle bundle) {
        try {
            org.json.JSONObject json = new org.json.JSONObject();
            for (String key : bundle.keySet()) {
                json.put(key, wrapBundleValue(bundle.get(key)));
            }
            return json.toString();
        } catch (Exception e) {
            return "{}";
        }
    }

    /**
     * Wrap a Bundle value for JSONObject.put().
     * Handles ArrayList (from putStringArrayList / putIntegerArrayList)
     * which otherwise serialize as their toString() representation.
     */
    private static Object wrapBundleValue(Object val) {
        if (val instanceof java.util.ArrayList) {
            org.json.JSONArray arr = new org.json.JSONArray();
            for (Object item : (java.util.ArrayList<?>) val) {
                arr.put(item);
            }
            return arr;
        }
        return val;
    }
}
