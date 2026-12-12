package com.example.plugin.sysinfo;

import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.wumin.plugin.sdk.IPluginCallback;
import com.wumin.plugin.sdk.IPluginHost;
import com.wumin.plugin.sdk.PluginConstants;
import com.wumin.plugin.sdk.PluginInfo;
import com.wumin.plugin.sdk.PluginMethodDispatcher;

/**
 * 系统信息插件 — 验证插件系统全部优化功能。
 *
 * <h3>验证清单</h3>
 * <ul>
 *   <li>协议握手 → onActivate 中检查 {@code config.getInt("protocol_version")}</li>
 *   <li>PluginMethodDispatcher → MethodNotFoundException / error 区分</li>
 *   <li>RPC 超时 → {@code slow_ping} 方法执行 3 秒后返回，配合宿主 timeout=2000 验证</li>
 *   <li>宿主服务调用 → {@code call_host} 通过 IPluginCallback 请求 "get_app_version"</li>
 *   <li>事件广播 → 激活时发送 sysinfo.hello，每 10 秒发送 sysinfo.heartbeat</li>
 *   <li>权限声明 → plugin.json 声明 broadcast_event, rpc_call, host_service</li>
 * </ul>
 *
 * <h3>Python 调用示例</h3>
 * <pre>
 *   call_plugin("com.example.sysinfo", "device_info", {})
 *   call_plugin("com.example.sysinfo", "network_type", {})
 *   call_plugin("com.example.sysinfo", "slow_ping", {})  # 3s, 可用 timeout 测试
 *   call_plugin("com.example.sysinfo", "call_host", {})
 * </pre>
 */
public class SysInfoPlugin implements IPluginHost {

    private static final String TAG = "SysInfoPlugin";

    private IPluginCallback mHostCallback;
    private Context mAppContext;
    private boolean mActivated;
    private Handler mHandler;
    private int mHeartbeatCount;
    private final Runnable mHeartbeatTask = new Runnable() {
        @Override
        public void run() {
            if (!mActivated) return;
            mHeartbeatCount++;
            Bundle beat = new Bundle();
            beat.putInt("count", mHeartbeatCount);
            beat.putLong("uptime_ms", System.currentTimeMillis() - mActivatedAt);
            sendEvent("sysinfo.heartbeat", beat);
            if (mHandler != null) mHandler.postDelayed(this, 10_000);
        }
    };
    private long mActivatedAt;

    // ── 方法分发器 ──────────────────────────────────────────────

    private final PluginMethodDispatcher dispatcher = new PluginMethodDispatcher()
            .on("echo", params -> {
                Bundle r = new Bundle();
                r.putString("echo", params.getString("msg", ""));
                r.putString("from", "SysInfoPlugin");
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
                r.putString("pluginId", "com.example.sysinfo");
                r.putString("version", "1.0.0");
                r.putBoolean("activated", mActivated);
                r.putInt("heartbeat_count", mHeartbeatCount);
                r.putInt("protocol_version", PluginConstants.PROTOCOL_VERSION);
                return r;
            })
            .on("device_info", params -> buildDeviceInfo())
            .on("network_type", params -> buildNetworkInfo())
            .on("battery", params -> buildBatteryInfo())
            .on("slow_ping", params -> {
                // 模拟耗时操作 — 用于验证 RPC 超时机制
                // 宿主调用 callPlugin(id, "slow_ping", null, 2000) 应触发 timeout
                try {
                    Thread.sleep(3000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    Bundle r = new Bundle();
                    r.putString("error", "Interrupted");
                    return r;
                }
                Bundle r = new Bundle();
                r.putString("pong", "slow-pong-after-3s");
                r.putLong("elapsed_ms", 3000L);
                return r;
            })
            .on("call_host", params -> {
                // 验证宿主服务调用 — 本地插件直接通过 IPluginCallback
                Bundle svcResult = null;
                if (mHostCallback != null) {
                    try {
                        svcResult = mHostCallback.requestHostService(
                                "get_app_version", new Bundle());
                    } catch (Exception e) {
                        Log.e(TAG, "requestHostService failed", e);
                    }
                }
                Bundle r = new Bundle();
                if (svcResult != null && svcResult.containsKey("version")) {
                    r.putString("host_version", svcResult.getString("version"));
                    r.putBoolean("host_service_ok", true);
                } else {
                    r.putBoolean("host_service_ok", false);
                    r.putString("host_service_error",
                            svcResult != null ? svcResult.getString("error", "unknown")
                                    : "null response");
                }
                return r;
            })
            .on("throw_error", params -> {
                // 验证 PluginMethodDispatcher 的异常处理
                throw new RuntimeException("Intentional test error from SysInfoPlugin");
            });

    // ── PluginLoader 通过反射注入上下文和回调 ──────────────────

    @SuppressWarnings("unused")
    public void setAppContext(Context context) {
        mAppContext = context.getApplicationContext();
    }

    public void setHostCallback(IPluginCallback callback) {
        mHostCallback = callback;
    }

    // ── IPluginHost ────────────────────────────────────────────

    @Override
    public void onActivate(Bundle config) {
        mActivated = true;
        mActivatedAt = System.currentTimeMillis();
        mHandler = new Handler(Looper.getMainLooper());

        // ─── 协议版本握手 ─────────────────────────────────
        int hostVersion = config.getInt(PluginConstants.KEY_PROTOCOL_VERSION, -1);
        if (hostVersion != PluginConstants.PROTOCOL_VERSION) {
            Log.w(TAG, "协议版本不匹配: host=" + hostVersion
                    + " plugin=" + PluginConstants.PROTOCOL_VERSION);
            notifyStatus(PluginConstants.STATUS_ERROR,
                    "Protocol mismatch: host=" + hostVersion
                            + " plugin=" + PluginConstants.PROTOCOL_VERSION);
            return;
        }
        Log.i(TAG, "协议版本一致: " + hostVersion);

        // 获取宿主回调
        if (mHostCallback == null) {
            android.os.IBinder binder = config.getBinder(PluginConstants.KEY_HOST_CALLBACK);
            if (binder != null) mHostCallback = IPluginCallback.Stub.asInterface(binder);
        }

        // 状态上报
        notifyStatus(PluginConstants.STATUS_ACTIVATED, "SysInfoPlugin 已就绪");

        // 发送激活事件
        Bundle hello = new Bundle();
        hello.putString("msg", "系统信息插件已上线");
        hello.putString("plugin_type", PluginConstants.TYPE_APK_LOCAL);
        hello.putString("device", Build.MODEL);
        hello.putString("android", Build.VERSION.RELEASE);
        sendEvent("sysinfo.hello", hello);

        // 启动心跳
        mHandler.postDelayed(mHeartbeatTask, 10_000);

        Log.i(TAG, "已激活 protocol=" + hostVersion
                + " device=" + Build.MODEL
                + " android=" + Build.VERSION.RELEASE);
    }

    @Override
    public void onDeactivate() {
        mActivated = false;
        mHostCallback = null;
        if (mHandler != null) {
            mHandler.removeCallbacks(mHeartbeatTask);
        }
        mHandler = null;
        Log.i(TAG, "已停用, 心跳=" + mHeartbeatCount);
    }

    @Override
    public Bundle call(String method, Bundle params) {
        try {
            return dispatcher.dispatch(method, params);
        } catch (PluginMethodDispatcher.MethodNotFoundException e) {
            Log.w(TAG, "Unknown method: " + method);
            return unknownMethod(method);
        }
    }

    @Override
    public void onEvent(String eventType, Bundle data) {
        Log.d(TAG, "收到事件: " + eventType);
        if ("demo.ping".equals(eventType)) {
            Bundle pong = new Bundle();
            pong.putString("reply", "pong from SysInfoPlugin");
            pong.putString("device", Build.MODEL);
            sendEvent("demo.pong", pong);
        }
    }

    @Override
    public PluginInfo getPluginInfo() {
        PluginInfo info = new PluginInfo();
        info.pluginId = "com.example.sysinfo";
        info.pluginName = "System Info Plugin";
        info.versionName = "1.0.0";
        info.versionCode = 1;
        info.description = "System information plugin — tests protocol handshake, timeout, host services, event broadcast";
        info.author = "WuminPy Team";
        info.pluginType = PluginConstants.TYPE_APK_LOCAL;
        info.serviceClassName = SysInfoPlugin.class.getName();
        return info;
    }

    @Override
    public android.os.IBinder asBinder() {
        throw new UnsupportedOperationException(
                "Local plugin does not support Binder — use direct method calls");
    }

    // ── 系统信息方法 ───────────────────────────────────────────

    private Bundle buildDeviceInfo() {
        Bundle r = new Bundle();
        r.putString("manufacturer", Build.MANUFACTURER);
        r.putString("model", Build.MODEL);
        r.putString("brand", Build.BRAND);
        r.putString("android_version", Build.VERSION.RELEASE);
        r.putInt("sdk_int", Build.VERSION.SDK_INT);
        r.putString("hardware", Build.HARDWARE);
        r.putString("cpu_abi", Build.SUPPORTED_ABIS != null && Build.SUPPORTED_ABIS.length > 0
                ? Build.SUPPORTED_ABIS[0] : "unknown");
        return r;
    }

    private Bundle buildNetworkInfo() {
        Bundle r = new Bundle();
        if (mAppContext != null) {
            ConnectivityManager cm = (ConnectivityManager)
                    mAppContext.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                NetworkInfo ni = cm.getActiveNetworkInfo();
                if (ni != null && ni.isConnected()) {
                    r.putString("type", ni.getTypeName());
                    r.putBoolean("connected", true);
                    r.putBoolean("wifi",
                            ni.getType() == ConnectivityManager.TYPE_WIFI);
                    r.putBoolean("mobile",
                            ni.getType() == ConnectivityManager.TYPE_MOBILE);
                } else {
                    r.putBoolean("connected", false);
                    r.putString("type", "none");
                }
            }
        }
        if (!r.containsKey("connected")) {
            r.putBoolean("connected", false);
            r.putString("type", "unknown");
        }
        return r;
    }

    private Bundle buildBatteryInfo() {
        Bundle r = new Bundle();
        if (mAppContext != null) {
            IntentFilter filter = new IntentFilter(Intent.ACTION_BATTERY_CHANGED);
            Intent batteryIntent = mAppContext.registerReceiver(null, filter);
            if (batteryIntent != null) {
                int level = batteryIntent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
                int scale = batteryIntent.getIntExtra(BatteryManager.EXTRA_SCALE, 100);
                int pct = scale > 0 ? (level * 100 / scale) : -1;
                r.putInt("level_pct", pct);
                r.putInt("level_raw", level);
                r.putInt("scale", scale);

                int status = batteryIntent.getIntExtra(BatteryManager.EXTRA_STATUS,
                        BatteryManager.BATTERY_STATUS_UNKNOWN);
                String statusStr;
                switch (status) {
                    case BatteryManager.BATTERY_STATUS_CHARGING: statusStr = "charging"; break;
                    case BatteryManager.BATTERY_STATUS_DISCHARGING: statusStr = "discharging"; break;
                    case BatteryManager.BATTERY_STATUS_FULL: statusStr = "full"; break;
                    case BatteryManager.BATTERY_STATUS_NOT_CHARGING: statusStr = "not_charging"; break;
                    default: statusStr = "unknown";
                }
                r.putString("status", statusStr);
            }
        }
        if (!r.containsKey("level_pct")) {
            r.putInt("level_pct", -1);
            r.putString("status", "unavailable");
        }
        return r;
    }

    // ── 工具 ──────────────────────────────────────────────────

    private void sendEvent(String type, Bundle data) {
        if (mHostCallback != null) {
            try {
                mHostCallback.sendEvent(type, data);
            } catch (Exception e) {
                Log.e(TAG, "sendEvent failed", e);
            }
        }
    }

    private void notifyStatus(int code, String msg) {
        if (mHostCallback != null) {
            try {
                mHostCallback.onStatusChanged(code, msg);
            } catch (Exception e) {
                Log.e(TAG, "notifyStatus failed", e);
            }
        }
    }

    private static Bundle unknownMethod(String method) {
        Bundle r = new Bundle();
        r.putString("error", "Unknown method: " + method);
        return r;
    }
}
