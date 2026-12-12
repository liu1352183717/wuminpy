package com.example.plugin.installedhello;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.wumin.plugin.sdk.AbstractPluginService;
import com.wumin.plugin.sdk.PluginConstants;
import com.wumin.plugin.sdk.PluginInfo;
import com.wumin.plugin.sdk.PluginMethodDispatcher;

/**
 * 独立安装的 APK 插件示例。
 *
 * 构建：gradlew :plugins:installed-apk-hello:assembleDebug
 * 安装：adb install plugins/installed-apk-hello/build/outputs/apk/debug/installed-apk-hello-debug.apk
 *
 * Python 调用:
 *   call_plugin("com.example.installed_hello", "echo", {"msg": "hi"})
 *   call_plugin("com.example.installed_hello", "add", {"a": 3, "b": 5})
 */
public class HelloPluginService extends AbstractPluginService {

    private static final String TAG = "InstalledHello";

    private Handler mMainHandler;
    private int mHeartbeatCount;

    // ── 方法分发器 ──────────────────────────────────────────────

    private final PluginMethodDispatcher dispatcher = new PluginMethodDispatcher()
            .on("ping", params -> {
                Bundle r = new Bundle();
                r.putString("pong", params.getString("msg", ""));
                r.putInt("protocol_version", PluginConstants.PROTOCOL_VERSION);
                r.putInt("pid", android.os.Process.myPid());
                return r;
            })
            .on("echo", params -> {
                Bundle r = new Bundle();
                r.putString("echo", params.getString("msg", ""));
                r.putString("from", "InstalledHello");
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
                r.putString("pluginId", "com.example.installed_hello");
                r.putString("version", "1.0.0");
                r.putInt("protocol_version", PluginConstants.PROTOCOL_VERSION);
                r.putInt("heartbeat_count", mHeartbeatCount);
                r.putInt("pid", android.os.Process.myPid());
                return r;
            })
            .on("start_heartbeat", params -> { startHeartbeat(); return ok(); })
            .on("stop_heartbeat", params -> { stopHeartbeat(); return ok(); });

    // ── 生命周期 ─────────────────────────────────────────────────

    @Override
    public void onCreate() {
        super.onCreate();
        mMainHandler = new Handler(Looper.getMainLooper());
    }

    @Override
    protected void onActivate(Bundle config) {
        // 协议版本握手
        int hostVersion = config.getInt(PluginConstants.KEY_PROTOCOL_VERSION, -1);
        Log.i(TAG, "已激活 pid=" + android.os.Process.myPid()
                + " protocol=" + hostVersion);

        notifyStatus(PluginConstants.STATUS_ACTIVATED,
                "InstalledHello 已就绪 (protocol=" + hostVersion + ")");

        Bundle hello = new Bundle();
        hello.putString("msg", "Installed APK 插件已上线");
        hello.putString("plugin_type", "apk_native");
        hello.putInt("pid", android.os.Process.myPid());
        hello.putInt("protocol_version", PluginConstants.PROTOCOL_VERSION);
        sendEvent("apk_installed.hello", hello);

        startHeartbeat();
    }

    @Override
    protected void onDeactivate() {
        stopHeartbeat();
        Log.i(TAG, "已停用, 心跳=" + mHeartbeatCount);
    }

    // ── RPC ──────────────────────────────────────────────────────

    @Override
    protected Bundle onCall(String method, Bundle params) {
        try {
            Bundle result = dispatcher.dispatch(method, params);
            Log.d(TAG, "RPC " + method + " → " + result);
            return result;
        } catch (PluginMethodDispatcher.MethodNotFoundException e) {
            return unknownMethod(method);
        }
    }

    // ── 事件 ─────────────────────────────────────────────────────

    @Override
    protected void onPluginEvent(String eventType, Bundle data) {
        if ("demo.ping".equals(eventType)) {
            Bundle pong = new Bundle();
            pong.putString("reply", "pong from InstalledHello");
            sendEvent("demo.pong", pong);
        }
    }

    // ── 元数据 ───────────────────────────────────────────────────

    @Override
    protected PluginInfo onGetPluginInfo() {
        PluginInfo info = new PluginInfo();
        info.pluginId = "com.example.installed_hello";
        info.pluginName = "Installed APK Hello";
        info.versionName = "1.0.0";
        info.versionCode = 1;
        info.description = "独立安装的 APK 插件 — AIDL 跨进程通信";
        info.author = "WuminPy Team";
        info.pluginType = PluginConstants.TYPE_APK_NATIVE;
        info.packageName = getPackageName();
        info.serviceClassName = HelloPluginService.class.getName();
        return info;
    }

    // ── 心跳 ─────────────────────────────────────────────────────

    private void startHeartbeat() {
        mHeartbeatCount = 0;
        mMainHandler.post(new Runnable() {
            @Override public void run() {
                if (mMainHandler == null) return;
                mHeartbeatCount++;
                notifyStatus(PluginConstants.STATUS_ACTIVATED, "心跳 #" + mHeartbeatCount);
                if (mHeartbeatCount % 5 == 0) {
                    Bundle beat = new Bundle();
                    beat.putInt("count", mHeartbeatCount);
                    sendEvent("apk_installed.heartbeat", beat);
                }
                mMainHandler.postDelayed(this, 5000);
            }
        });
    }

    private void stopHeartbeat() {
        if (mMainHandler != null) mMainHandler.removeCallbacksAndMessages(null);
    }

    @Override public void onDestroy() {
        stopHeartbeat();
        super.onDestroy();
    }

    // ── 工具 ─────────────────────────────────────────────────────

    private static Bundle ok() {
        Bundle r = new Bundle();
        r.putBoolean("ok", true);
        return r;
    }

    private static Bundle unknownMethod(String method) {
        Bundle r = new Bundle();
        r.putString("error", "Unknown method: " + method);
        return r;
    }
}
