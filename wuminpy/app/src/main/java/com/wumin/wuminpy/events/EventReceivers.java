package com.wumin.wuminpy.events;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.BatteryManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import com.wumin.logger.AppLog;

import com.wumin.automation.EventCenter;

import org.json.JSONObject;

/**
 * 注册系统事件 → EventCenter：
 * 亮屏/灭屏、充电/断电、网络变化、前台应用变化。
 */
public final class EventReceivers {

    private static final String TAG = "EventReceivers";
    private static boolean registered = false;
    private static String lastForeground = "";

    private EventReceivers() {}

    public static void register(final Context context) {
        if (registered) return;
        registered = true;
        try {
            BroadcastReceiver screen = new BroadcastReceiver() {
                @Override
                public void onReceive(Context ctx, Intent intent) {
                    String action = intent.getAction();
                    if (Intent.ACTION_SCREEN_ON.equals(action)) {
                        EventCenter.emit("screen_on", new JSONObject());
                    } else if (Intent.ACTION_SCREEN_OFF.equals(action)) {
                        EventCenter.emit("screen_off", new JSONObject());
                    }
                }
            };
            IntentFilter screenFilter = new IntentFilter();
            screenFilter.addAction(Intent.ACTION_SCREEN_ON);
            screenFilter.addAction(Intent.ACTION_SCREEN_OFF);
            register(context, screen, screenFilter);

            BroadcastReceiver power = new BroadcastReceiver() {
                @Override
                public void onReceive(Context ctx, Intent intent) {
                    try {
                        JSONObject data = new JSONObject();
                        data.put("percent", intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1));
                        if (Intent.ACTION_POWER_CONNECTED.equals(intent.getAction())) {
                            EventCenter.emit("charging", data);
                        } else {
                            EventCenter.emit("discharging", data);
                        }
                    } catch (Exception ignored) {
                    }
                }
            };
            IntentFilter powerFilter = new IntentFilter();
            powerFilter.addAction(Intent.ACTION_POWER_CONNECTED);
            powerFilter.addAction(Intent.ACTION_POWER_DISCONNECTED);
            register(context, power, powerFilter);

            BroadcastReceiver boot = new BroadcastReceiver() {
                @Override
                public void onReceive(Context ctx, Intent intent) {
                    EventCenter.emit("user_unlock", new JSONObject());
                }
            };
            IntentFilter unlockFilter = new IntentFilter(Intent.ACTION_USER_UNLOCKED);
            register(context, boot, unlockFilter);

            // 网络
            ConnectivityManager cm =
                    (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) {
                NetworkRequest request = new NetworkRequest.Builder()
                        .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        .build();
                cm.registerNetworkCallback(request, new ConnectivityManager.NetworkCallback() {
                    @Override
                    public void onAvailable(Network network) {
                        emitNetwork(context, network, true);
                    }

                    @Override
                    public void onLost(Network network) {
                        emitNetwork(context, network, false);
                    }
                });
            }

            // 前台应用：用无障碍事件兜底（没有无障碍时退化为空）
            startForegroundSampler(context);
        } catch (Exception e) {
            AppLog.w(TAG, "register failed", e);
        }
    }

    private static void register(Context context, BroadcastReceiver receiver, IntentFilter filter) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                context.registerReceiver(receiver, filter);
            }
        } catch (Exception e) {
            AppLog.w(TAG, "registerReceiver failed", e);
        }
    }

    private static void emitNetwork(Context context, Network network, boolean available) {
        try {
            JSONObject data = new JSONObject();
            ConnectivityManager cm =
                    (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            NetworkCapabilities caps = cm == null ? null : cm.getNetworkCapabilities(network);
            data.put("wifi", caps != null
                    && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI));
            data.put("mobile", caps != null
                    && caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR));
            data.put("available", available);
            EventCenter.emit(available ? "network" : "network_lost", data);
        } catch (Exception ignored) {
        }
    }

    /** 每 2 秒采样前台包名，变化才发事件（无额外权限）。 */
    private static void startForegroundSampler(Context context) {
        final Context app = context.getApplicationContext();
        final Handler handler = new Handler(Looper.getMainLooper());
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                try {
                    String pkg = currentForeground(app);
                    if (pkg != null && !pkg.equals(lastForeground)) {
                        lastForeground = pkg;
                        JSONObject data = new JSONObject();
                        data.put("package", pkg);
                        EventCenter.emit("foreground", data);
                    }
                } catch (Exception ignored) {
                }
                handler.postDelayed(this, 2000);
            }
        }, 2000);
    }

    private static String currentForeground(Context context) {
        try {
            com.wumin.automation.AccessibilityBridge service = com.wumin.automation.AccessibilityBridges.current();
            if (service != null && service.getRootInActiveWindow() != null) {
                CharSequence pkg = service.getRootInActiveWindow().getPackageName();
                return pkg == null ? null : pkg.toString();
            }
        } catch (Exception ignored) {
        }
        return null;
    }
}
