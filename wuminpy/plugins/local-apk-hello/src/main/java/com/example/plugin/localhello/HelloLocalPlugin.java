package com.example.plugin.localhello;

import android.os.Bundle;
import android.util.Log;

import com.wumin.plugin.sdk.IPluginHost;
import com.wumin.plugin.sdk.IPluginCallback;
import com.wumin.plugin.sdk.PluginConstants;
import com.wumin.plugin.sdk.PluginInfo;
import com.wumin.plugin.sdk.PluginMethodDispatcher;

/**
 * 本地 APK 插件示例 — 宿主通过 DexClassLoader 进程内加载。
 *
 * 与 Installed APK 的区别：无需安装，宿主从 .apk 文件直接加载。
 * 通过 setHostCallback() 注入回调，不走 Binder IPC。
 *
 * 构建：gradlew :plugins:local-apk-hello:assembleDebug
 * 使用：将产物 APK 导入宿主 apps's plugins 目录
 *
 * Python 调用:
 *   call_plugin("com.example.local_hello", "echo", {"msg": "hi"})
 */
public class HelloLocalPlugin implements IPluginHost {

    private static final String TAG = "LocalHello";
    private IPluginCallback mHostCallback;
    private boolean mActivated;

    // ── 方法分发器 ──────────────────────────────────────────────

    private final PluginMethodDispatcher dispatcher = new PluginMethodDispatcher()
            .on("ping", params -> {
                Bundle r = new Bundle();
                r.putString("pong", params.getString("msg", ""));
                r.putInt("protocol_version", PluginConstants.PROTOCOL_VERSION);
                return r;
            })
            .on("echo", params -> {
                Bundle r = new Bundle();
                r.putString("echo", params.getString("msg", ""));
                r.putString("from", "LocalHello");
                r.putInt("protocol_version", PluginConstants.PROTOCOL_VERSION);
                return r;
            })
            .on("add", params -> {
                Bundle r = new Bundle();
                r.putInt("result", params.getInt("a", 0) + params.getInt("b", 0));
                return r;
            })
            .on("get_info", params -> {
                Bundle r = new Bundle();
                r.putString("pluginId", "com.example.local_hello");
                r.putString("version", "1.0.0");
                r.putInt("protocol_version", PluginConstants.PROTOCOL_VERSION);
                r.putBoolean("activated", mActivated);
                return r;
            });

    // ── PluginLoader 通过反射注入回调 ──────────────────────────

    public void setHostCallback(IPluginCallback callback) {
        mHostCallback = callback;
    }

    // ── IPluginHost ──────────────────────────────────────────────

    @Override
    public void onActivate(Bundle config) {
        mActivated = true;

        // 协议版本握手
        int hostVersion = config.getInt(PluginConstants.KEY_PROTOCOL_VERSION, -1);
        Log.i(TAG, "已激活 protocol=" + hostVersion);

        if (mHostCallback == null) {
            android.os.IBinder binder = config.getBinder(PluginConstants.KEY_HOST_CALLBACK);
            if (binder != null) mHostCallback = IPluginCallback.Stub.asInterface(binder);
        }

        notifyStatus(PluginConstants.STATUS_ACTIVATED,
                "LocalHello 已就绪 (protocol=" + hostVersion + ")");
        sendEvent("apk_local.hello", bundleOf("msg", "本地 APK 插件已上线",
                "plugin_type", "apk_local",
                "protocol_version", String.valueOf(PluginConstants.PROTOCOL_VERSION)));
    }

    @Override
    public void onDeactivate() {
        mActivated = false;
        mHostCallback = null;
        Log.i(TAG, "已停用");
    }

    @Override
    public Bundle call(String method, Bundle params) {
        try {
            return dispatcher.dispatch(method, params);
        } catch (PluginMethodDispatcher.MethodNotFoundException e) {
            return unknownMethod(method);
        }
    }

    @Override
    public void onEvent(String eventType, Bundle data) {
        if ("demo.ping".equals(eventType)) {
            sendEvent("demo.pong", bundleOf("reply", "pong from LocalHello"));
        }
    }

    @Override
    public PluginInfo getPluginInfo() {
        PluginInfo info = new PluginInfo();
        info.pluginId = "com.example.local_hello";
        info.pluginName = "Local APK Hello";
        info.versionName = "1.0.0";
        info.versionCode = 1;
        info.description = "本地 APK 插件 — DexClassLoader 进程内加载";
        info.author = "WuminPy Team";
        info.pluginType = PluginConstants.TYPE_APK_LOCAL;
        info.serviceClassName = HelloLocalPlugin.class.getName();
        return info;
    }

    /**
     * Local plugins run in-process and are never passed through Binder.
     * Calling this indicates a programming error — the plugin should not
     * be treated as an AIDL remote object.
     * @throws UnsupportedOperationException always
     */
    @Override
    public android.os.IBinder asBinder() {
        throw new UnsupportedOperationException(
                "Local plugin does not support Binder — use direct method calls");
    }

    // ── 工具 ─────────────────────────────────────────────────────

    private void sendEvent(String type, Bundle data) {
        if (mHostCallback != null) {
            try { mHostCallback.sendEvent(type, data); }
            catch (Exception e) { Log.e(TAG, "sendEvent failed", e); }
        }
    }

    private void notifyStatus(int code, String msg) {
        if (mHostCallback != null) {
            try { mHostCallback.onStatusChanged(code, msg); }
            catch (Exception e) { Log.e(TAG, "notifyStatus failed", e); }
        }
    }

    private static Bundle bundleOf(String... pairs) {
        Bundle b = new Bundle();
        for (int i = 0; i + 1 < pairs.length; i += 2) {
            b.putString(pairs[i], pairs[i + 1]);
        }
        return b;
    }

    private static Bundle unknownMethod(String method) {
        Bundle r = new Bundle();
        r.putString("error", "Unknown method: " + method);
        return r;
    }
}
