package com.example.plugin.clipboard;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.wumin.plugin.sdk.AbstractPluginService;
import com.wumin.plugin.sdk.PluginConstants;
import com.wumin.plugin.sdk.PluginInfo;
import com.wumin.plugin.sdk.PluginMethodDispatcher;

import java.util.ArrayList;
import java.util.List;

/**
 * 剪贴板工具插件 — 独立安装的 APK 插件 (apk_native, AIDL IPC)。
 *
 * <h3>与本地 APK 插件的区别</h3>
 * <ul>
 *   <li>需要单独安装 APK（独立进程）</li>
 *   <li>继承 {@link AbstractPluginService}，通过 AIDL 跨进程通信</li>
 *   <li>通过 AndroidManifest intent-filter 被宿主自动发现</li>
 *   <li>拥有独立权限（可声明 READ_CLIPBOARD）</li>
 * </ul>
 *
 * <h3>验证清单</h3>
 * <ul>
 *   <li>AIDL bindService 发现 → 声明 ACTION_PLUGIN intent-filter</li>
 *   <li>协议握手 → onActivate 校验 protocol_version</li>
 *   <li>跨进程 RPC → get/set clipboard</li>
 *   <li>RPC 超时 → slow_operation 2.5s 延迟</li>
 *   <li>宿主服务调用 → call_host → get_app_version</li>
 *   <li>事件广播 → clipboard.changed + 心跳</li>
 *   <li>剪贴板历史 → 内存中保留最近 20 条</li>
 * </ul>
 *
 * <h3>Python 调用</h3>
 * <pre>
 *   cb = load_plugin("com.example.clipboard")
 *   cb.get_clipboard()               → {"text": "..."}
 *   cb.set_clipboard(text="hello")   → {"ok": true}
 *   cb.get_history()                 → {"count": N, "items": [...]}
 *   cb.slow_operation()              → 2.5s 延迟 (测试超时)
 *   cb.call_host()                   → 宿主服务调用
 * </pre>
 */
public class ClipboardPluginService extends AbstractPluginService {

    private static final String TAG = "ClipboardPlugin";
    private static final int MAX_HISTORY = 20;

    private ClipboardManager mClipboard;
    private final List<String> mHistory = new ArrayList<>();
    private Handler mHandler;
    private int mHeartbeatCount;
    private boolean mActivated;
    private int mProtocolVersion;

    // ── 方法分发器 ──────────────────────────────────────────────

    private final PluginMethodDispatcher dispatcher = new PluginMethodDispatcher()
            .on("echo", params -> {
                Bundle r = new Bundle();
                r.putString("echo", params.getString("msg", ""));
                r.putString("from", "ClipboardPlugin");
                r.putInt("protocol_version", mProtocolVersion);
                r.putInt("pid", android.os.Process.myPid());
                r.putInt("history_count", mHistory.size());
                return r;
            })
            .on("add", params -> {
                Bundle r = new Bundle();
                r.putInt("result", params.getInt("a", 0) + params.getInt("b", 0));
                return r;
            })
            .on("get_clipboard", params -> {
                Bundle r = new Bundle();
                try {
                    if (mClipboard != null && mClipboard.hasPrimaryClip()) {
                        ClipData clip = mClipboard.getPrimaryClip();
                        if (clip != null && clip.getItemCount() > 0) {
                            CharSequence text = clip.getItemAt(0).getText();
                            r.putString("text", text != null ? text.toString() : "");
                            r.putBoolean("ok", true);
                        } else {
                            r.putString("text", "");
                            r.putBoolean("ok", true);
                        }
                    } else {
                        r.putString("text", "");
                        r.putBoolean("ok", true);
                    }
                } catch (Exception e) {
                    r.putBoolean("ok", false);
                    r.putString("error", e.getMessage());
                }
                return r;
            })
            .on("set_clipboard", params -> {
                Bundle r = new Bundle();
                String text = params.getString("text", "");
                if (text.isEmpty()) {
                    r.putBoolean("ok", false);
                    r.putString("error", "text is empty");
                    return r;
                }
                try {
                    if (mClipboard != null) {
                        ClipData clip = ClipData.newPlainText("plugin", text);
                        mClipboard.setPrimaryClip(clip);
                        // 记录历史
                        synchronized (mHistory) {
                            mHistory.add(0, text);
                            while (mHistory.size() > MAX_HISTORY) {
                                mHistory.remove(mHistory.size() - 1);
                            }
                        }
                        // 广播事件
                        Bundle evt = new Bundle();
                        evt.putString("text", text.length() > 50
                                ? text.substring(0, 50) + "..." : text);
                        evt.putInt("history_count", mHistory.size());
                        sendEvent("clipboard.changed", evt);
                        r.putBoolean("ok", true);
                        r.putInt("history_count", mHistory.size());
                    } else {
                        r.putBoolean("ok", false);
                        r.putString("error", "ClipboardManager unavailable");
                    }
                } catch (Exception e) {
                    r.putBoolean("ok", false);
                    r.putString("error", e.getMessage());
                }
                return r;
            })
            .on("get_history", params -> {
                Bundle r = new Bundle();
                synchronized (mHistory) {
                    r.putInt("count", mHistory.size());
                    ArrayList<String> copy = new ArrayList<>(mHistory);
                    r.putStringArrayList("items", copy);
                }
                return r;
            })
            .on("clear_history", params -> {
                Bundle r = new Bundle();
                synchronized (mHistory) {
                    mHistory.clear();
                }
                r.putBoolean("ok", true);
                return r;
            })
            .on("slow_operation", params -> {
                // 模拟耗时操作 — 验证 RPC 超时
                int delayMs = params.getInt("delay_ms", 2500);
                try {
                    Thread.sleep(delayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    Bundle r = new Bundle();
                    r.putString("error", "Interrupted");
                    return r;
                }
                Bundle r = new Bundle();
                r.putBoolean("ok", true);
                r.putInt("delay_ms", delayMs);
                r.putInt("pid", android.os.Process.myPid());
                return r;
            })
            .on("call_host", params -> {
                Bundle svcResult = requestHostService("get_app_version",
                        new Bundle());
                Bundle r = new Bundle();
                if (svcResult != null && svcResult.containsKey("version")) {
                    r.putString("host_version", svcResult.getString("version"));
                    r.putBoolean("host_service_ok", true);
                } else {
                    r.putBoolean("host_service_ok", false);
                    r.putString("host_service_error",
                            svcResult != null ? svcResult.getString("error", "null") : "null");
                }
                return r;
            })
            .on("get_status", params -> {
                Bundle r = new Bundle();
                r.putBoolean("activated", mActivated);
                r.putInt("heartbeat_count", mHeartbeatCount);
                r.putInt("protocol_version", mProtocolVersion);
                r.putInt("pid", android.os.Process.myPid());
                r.putInt("history_count", mHistory.size());
                return r;
            })
            .on("throw_error", params -> {
                throw new RuntimeException("Intentional test error from ClipboardPlugin");
            });

    // ── 生命周期 ─────────────────────────────────────────────────

    @Override
    public void onCreate() {
        super.onCreate();
        mHandler = new Handler(Looper.getMainLooper());
        mClipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        Log.i(TAG, "Service created");
    }

    @Override
    protected void onActivate(Bundle config) {
        mActivated = true;

        // ─── 协议版本握手 ─────────────────────────────────
        int hostVersion = config.getInt(PluginConstants.KEY_PROTOCOL_VERSION, -1);
        mProtocolVersion = PluginConstants.PROTOCOL_VERSION;
        if (hostVersion != PluginConstants.PROTOCOL_VERSION) {
            Log.w(TAG, "协议版本不匹配: host=" + hostVersion
                    + " plugin=" + PluginConstants.PROTOCOL_VERSION);
            notifyStatus(PluginConstants.STATUS_ERROR,
                    "Protocol mismatch: host=" + hostVersion
                            + " plugin=" + PluginConstants.PROTOCOL_VERSION);
            return;
        }

        Log.i(TAG, "已激活 pid=" + android.os.Process.myPid()
                + " protocol=" + hostVersion);

        notifyStatus(PluginConstants.STATUS_ACTIVATED,
                "ClipboardPlugin 已就绪 (pid=" + android.os.Process.myPid() + ")");

        // 发送激活事件
        Bundle hello = new Bundle();
        hello.putString("msg", "剪贴板插件已上线");
        hello.putString("plugin_type", PluginConstants.TYPE_APK_NATIVE);
        hello.putInt("pid", android.os.Process.myPid());
        hello.putInt("history_count", mHistory.size());
        sendEvent("clipboard.hello", hello);

        // 启动心跳
        startHeartbeat();
    }

    @Override
    protected void onDeactivate() {
        mActivated = false;
        stopHeartbeat();
        Log.i(TAG, "已停用, 心跳=" + mHeartbeatCount);
    }

    // ── RPC ──────────────────────────────────────────────────────

    @Override
    protected Bundle onCall(String method, Bundle params) {
        try {
            Bundle result = dispatcher.dispatch(method, params);
            Log.d(TAG, "RPC " + method + " → ok");
            return result;
        } catch (PluginMethodDispatcher.MethodNotFoundException e) {
            Log.w(TAG, "Unknown method: " + method);
            return unknownMethod(method);
        }
    }

    // ── 事件 ─────────────────────────────────────────────────────

    @Override
    protected void onPluginEvent(String eventType, Bundle data) {
        Log.d(TAG, "收到事件: " + eventType);
        if ("demo.ping".equals(eventType)) {
            Bundle pong = new Bundle();
            pong.putString("reply", "pong from ClipboardPlugin");
            pong.putInt("pid", android.os.Process.myPid());
            sendEvent("demo.pong", pong);
        } else if ("sysinfo.hello".equals(eventType)) {
            // SysInfo 插件上线了，互打招呼
            String device = data.getString("device", "?");
            Log.i(TAG, "检测到 SysInfo 插件上线: device=" + device);
        }
    }

    // ── 元数据 ───────────────────────────────────────────────────

    @Override
    protected PluginInfo onGetPluginInfo() {
        PluginInfo info = new PluginInfo();
        info.pluginId = "com.example.clipboard";
        info.pluginName = "Clipboard Tool Plugin";
        info.versionName = "1.0.0";
        info.versionCode = 1;
        info.description = "Clipboard read/write with history — AIDL cross-process IPC plugin";
        info.author = "WuminPy Team";
        info.pluginType = PluginConstants.TYPE_APK_NATIVE;
        info.packageName = getPackageName();
        info.serviceClassName = ClipboardPluginService.class.getName();
        return info;
    }

    // ── 心跳 ─────────────────────────────────────────────────────

    private void startHeartbeat() {
        mHeartbeatCount = 0;
        if (mHandler == null) return;
        mHandler.post(new Runnable() {
            @Override
            public void run() {
                if (!mActivated || mHandler == null) return;
                mHeartbeatCount++;
                if (mHeartbeatCount % 5 == 0) {
                    Bundle beat = new Bundle();
                    beat.putInt("count", mHeartbeatCount);
                    beat.putInt("pid", android.os.Process.myPid());
                    beat.putInt("history_count", mHistory.size());
                    sendEvent("clipboard.heartbeat", beat);
                }
                mHandler.postDelayed(this, 5000);
            }
        });
    }

    private void stopHeartbeat() {
        if (mHandler != null) {
            mHandler.removeCallbacksAndMessages(null);
        }
    }

    @Override
    public void onDestroy() {
        stopHeartbeat();
        super.onDestroy();
    }

    // ── 工具 ─────────────────────────────────────────────────────

    private static Bundle unknownMethod(String method) {
        Bundle r = new Bundle();
        r.putString("error", "Unknown method: " + method);
        return r;
    }
}
