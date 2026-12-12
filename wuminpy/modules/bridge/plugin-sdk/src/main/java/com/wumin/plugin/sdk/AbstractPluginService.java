package com.wumin.plugin.sdk;

import android.app.Service;
import android.content.Intent;
import android.os.Bundle;
import android.os.IBinder;
import android.os.RemoteException;

public abstract class AbstractPluginService extends Service {

    private static final String LOG_TAG = "PluginSDK";

    private IPluginCallback mHostCallback;

    /**
     * 插件日志：优先经 AIDL 回传宿主统一面板；没有回调时退回 Logcat。
     * 这样 SDK 不需要依赖宿主的 log 模块，插件 APK 也不会打进宿主 Service。
     */
    protected void pluginLog(String message, boolean isError) {
        IPluginCallback callback = mHostCallback;
        if (callback != null) {
            try {
                callback.log(LOG_TAG, message, isError);
                return;
            } catch (RemoteException ignored) {
                // 宿主已断开，退回 Logcat
            }
        }
        if (isError) {
            android.util.Log.e(LOG_TAG, message);
        } else {
            android.util.Log.i(LOG_TAG, message);
        }
    }

    private final IPluginHost.Stub mBinder = new IPluginHost.Stub() {
        @Override
        public void onActivate(Bundle config) throws RemoteException {
            // Protocol version handshake — notify host if incompatible
            int hostVersion = config.getInt(PluginConstants.KEY_PROTOCOL_VERSION, 0);
            if (hostVersion != PluginConstants.PROTOCOL_VERSION) {
                onProtocolMismatch(hostVersion, PluginConstants.PROTOCOL_VERSION);
            }

            IBinder cbBinder = config.getBinder(PluginConstants.KEY_HOST_CALLBACK);
            if (cbBinder != null) {
                mHostCallback = IPluginCallback.Stub.asInterface(cbBinder);
            }
            AbstractPluginService.this.onActivate(config);
            pluginLog("插件已激活", false);
        }

        @Override
        public void onDeactivate() throws RemoteException {
            mHostCallback = null;
            AbstractPluginService.this.onDeactivate();
            pluginLog("插件已停用", false);
        }

        @Override
        public Bundle call(String method, Bundle params) throws RemoteException {
            long t0 = System.currentTimeMillis();
            Bundle result = AbstractPluginService.this.onCall(method, params);
            long elapsed = System.currentTimeMillis() - t0;
            Bundle out = result != null ? result : Bundle.EMPTY;

            // 记录每次 RPC 调用到日志系统
            boolean ok = !out.containsKey("error");
            String summary = ok ? "ok " + elapsed + "ms" : "err " + out.getString("error");
            pluginLog(method + " → " + summary, !ok);

            return out;
        }

        @Override
        public void onEvent(String eventType, Bundle data) throws RemoteException {
            AbstractPluginService.this.onPluginEvent(eventType, data);
        }

        @Override
        public PluginInfo getPluginInfo() throws RemoteException {
            return AbstractPluginService.this.onGetPluginInfo();
        }
    };

    @Override
    public IBinder onBind(Intent intent) {
        return mBinder;
    }

    /**
     * Called when the host activates this plugin.
     * Config contains {@link PluginConstants#KEY_HOST_CALLBACK} binder and
     * {@link PluginConstants#KEY_PROTOCOL_VERSION}.
     */
    protected abstract void onActivate(Bundle config);

    /** Called when the host deactivates this plugin. */
    protected abstract void onDeactivate();

    /** Host RPC call. Return null or Bundle.EMPTY if not handled. */
    protected abstract Bundle onCall(String method, Bundle params);

    /** Return plugin metadata. */
    protected abstract PluginInfo onGetPluginInfo();

    /** Event from host or other plugins. Override to receive events. */
    protected void onPluginEvent(String eventType, Bundle data) {}

    /**
     * Called when the host's protocol version differs from the plugin's.
     * Default logs a warning; override to reject activation.
     *
     * @param hostVersion   protocol version from the host
     * @param pluginVersion protocol version this plugin was built against
     */
    protected void onProtocolMismatch(int hostVersion, int pluginVersion) {
        android.util.Log.w("PluginSDK",
                "Protocol mismatch: host=" + hostVersion + " plugin=" + pluginVersion);
    }

    /** Send an event back to the host to be broadcast to other plugins. */
    protected void sendEvent(String eventType, Bundle data) {
        if (mHostCallback != null) {
            try {
                mHostCallback.sendEvent(eventType, data);
            } catch (RemoteException ignored) {}
        }
    }

    /** Request a service from the host. */
    protected Bundle requestHostService(String serviceName, Bundle params) {
        if (mHostCallback != null) {
            try {
                return mHostCallback.requestHostService(serviceName, params);
            } catch (RemoteException e) {
                return null;
            }
        }
        return null;
    }

    /** Notify host of a status change. */
    protected void notifyStatus(int statusCode, String message) {
        if (mHostCallback != null) {
            try {
                Bundle data = new Bundle();
                data.putInt("statusCode", statusCode);
                data.putString("message", message);
                try {
                    PluginInfo info = onGetPluginInfo();
                    if (info != null && info.pluginId != null) {
                        data.putString("pluginId", info.pluginId);
                    }
                } catch (Exception ignored) {}
                mHostCallback.sendEvent("_plugin_status", data);
            } catch (RemoteException ignored) {}
        }
    }
}
