package com.wumin.wuminpy.debug;

import java.util.LinkedHashMap;
import java.util.Map;

import com.wumin.automation.AutoRuntime;
import com.wumin.automation.tool.AgentAudit;
import com.wumin.automation.tool.AgentServer;
import com.wumin.core.AppConfig;
import com.wumin.core.debug.DebugActionProvider;
import com.wumin.core.debug.DebugStateProvider;
import com.wumin.core.debug.DebugViewAdapter;
import com.wumin.core.ProcessInfo;
import com.wumin.core.ShizukuApi;
import com.wumin.core.util.BackgroundPermissionHelper;
import com.wumin.merminal.ComposeDebugSupport;
import com.wumin.wuminpy.util.AccessibilitySwitchHelper;

import android.app.Activity;
import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.Manifest;
import android.os.Handler;
import android.os.Build;
import android.os.Environment;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import androidx.core.app.NotificationManagerCompat;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** 内置状态/动作 provider；后续功能模块可照此实现接口并通过 DebugProviderRegistry 注册。 */
final class AppDebugProviders {
    private AppDebugProviders() {
    }

    static void registerBuiltins(AppDebugHub hub, Context context) {
        hub.registerStateProvider(new AppInfoStateProvider());
        hub.registerStateProvider(new ActivityStateProvider(hub));
        hub.registerStateProvider(new ConfigStateProvider());
        hub.registerStateProvider(new PermissionStateProvider());
        hub.registerStateProvider(new McpStateProvider());
        hub.registerViewAdapter(new WebViewDebugAdapter());
        hub.registerViewAdapter(new ComposeDebugAdapter());
        hub.registerActionProvider(new AccessibilityActionProvider());
        hub.registerActionProvider(new WebViewActionProvider(hub));
        hub.registerActionProvider(new ComposeActionProvider(hub));
    }

    static final class AppInfoStateProvider implements DebugStateProvider {
        @Override public String section() {
            return "app";
        }

        @Override public Map<String, Object> snapshot(Context context) throws Exception {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("package", context.getPackageName());
            try {
                PackageInfo info = context.getPackageManager()
                        .getPackageInfo(context.getPackageName(), 0);
                out.put("versionName", info.versionName == null ? "" : info.versionName);
                long versionCode = Build.VERSION.SDK_INT >= 28
                        ? info.getLongVersionCode() : info.versionCode;
                out.put("versionCode", versionCode);
            } catch (Throwable t) {
                out.put("versionName", "");
                out.put("versionCode", 0);
            }
            out.put("process", ProcessInfo.processName());
            out.put("pid", android.os.Process.myPid());
            out.put("sdk", Build.VERSION.SDK_INT);
            out.put("release", Build.VERSION.RELEASE);
            out.put("model", Build.MODEL);
            DisplayMetrics dm = context.getResources().getDisplayMetrics();
            out.put("width", dm.widthPixels);
            out.put("height", dm.heightPixels);
            out.put("density", dm.density);
            out.put("debuggable",
                    (context.getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) != 0);
            return out;
        }
    }

    static final class ActivityStateProvider implements DebugStateProvider {
        private final AppDebugHub hub;

        ActivityStateProvider(AppDebugHub hub) {
            this.hub = hub;
        }

        @Override public String section() {
            return "activity";
        }

        @Override public Map<String, Object> snapshot(Context context) {
            return hub.activitySnapshot();
        }
    }

    static final class ConfigStateProvider implements DebugStateProvider {
        @Override public String section() {
            return "config";
        }

        @Override public Map<String, Object> snapshot(Context context) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("themeMode", AppConfig.INSTANCE.getThemeMode());
            out.put("effectId", AppConfig.INSTANCE.getEffectId());
            out.put("permissionOverlay", AppConfig.INSTANCE.getPermissionOverlay());
            out.put("permissionStorage", AppConfig.INSTANCE.getPermissionStorage());
            out.put("permissionAccessi", AppConfig.INSTANCE.getPermissionAccessi());
            out.put("permissionForeground", AppConfig.INSTANCE.getPermissionForeground());
            out.put("flotEnabled", AppConfig.INSTANCE.getFlotEnabled());
            out.put("notifiEnabled", AppConfig.INSTANCE.getNotifiEnabled());
            out.put("batteryOptimizations", AppConfig.INSTANCE.getBatteryOptimizations());
            out.put("backgroundPopup", AppConfig.INSTANCE.getBackgroundPopup());
            out.put("scriptPath", AppConfig.INSTANCE.getScriptPath());
            out.put("lspEnabled", AppConfig.INSTANCE.getLspEnabled());
            out.put("lspServer", AppConfig.INSTANCE.getLspServer());
            out.put("pipMirror", AppConfig.INSTANCE.getPipMirror());
            return out;
        }
    }

    static final class PermissionStateProvider implements DebugStateProvider {
        @Override public String section() {
            return "permissions";
        }

        @Override public Map<String, Object> snapshot(Context context) throws Exception {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("overlay", Settings.canDrawOverlays(context));
            if (Build.VERSION.SDK_INT >= 30) {
                out.put("storage", Environment.isExternalStorageManager());
            } else {
                out.put("storage", context.checkSelfPermission(
                        Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        == PackageManager.PERMISSION_GRANTED);
            }
            out.put("notifications", NotificationManagerCompat.from(context).areNotificationsEnabled());
            try {
                PowerManager pm = (PowerManager) context.getSystemService(Context.POWER_SERVICE);
                out.put("batteryOptimizationIgnored", pm != null
                        && pm.isIgnoringBatteryOptimizations(context.getPackageName()));
            } catch (Throwable t) {
                out.put("batteryOptimizationIgnored", false);
            }
            try {
                out.put("backgroundPopup", BackgroundPermissionHelper.isAllowed(context));
            } catch (Throwable t) {
                out.put("backgroundPopup", false);
            }
            out.put("writeSecureSettings",
                    AccessibilitySwitchHelper.hasWriteSecureSettings(context));
            out.put("accessibilityEnabled", AccessibilitySwitchHelper.isEnabled(context));
            try {
                out.put("accessibilityConnected", AutoRuntime.isServiceConnected());
            } catch (Throwable t) {
                out.put("accessibilityConnected", false);
            }
            Map<String, Object> shizuku = new LinkedHashMap<>();
            try {
                shizuku.put("installed", ShizukuApi.isInstalled());
                shizuku.put("available", ShizukuApi.isAvailable());
                shizuku.put("hasPermission", ShizukuApi.hasPermission());
                shizuku.put("ready", ShizukuApi.isReady());
                shizuku.put("version", ShizukuApi.getVersion());
                shizuku.put("uid", ShizukuApi.getUid());
            } catch (Throwable t) {
                shizuku.put("error", String.valueOf(t.getMessage()));
            }
            out.put("shizuku", shizuku);
            return out;
        }
    }

    static final class McpStateProvider implements DebugStateProvider {
        @Override public String section() {
            return "mcp";
        }

        @Override public Map<String, Object> snapshot(Context context) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("enabled", AgentServer.isEnabled(context));
            out.put("running", AgentServer.isRunning());
            out.put("lan", AgentServer.isLanEnabled(context));
            out.put("port", 8099);
            out.put("agentDebugEnabled", AgentServer.isAgentDebugEnabled(context));
            out.put("audit", AgentAudit.recent(20));
            out.put("watchdog", AgentServer.watchdogStatus(context));
            return out;
        }
    }

    static final class WebViewDebugAdapter implements DebugViewAdapter {
        @Override public boolean supports(View view) {
            return view instanceof WebView;
        }

        @Override public Map<String, Object> describe(View view) {
            WebView web = (WebView) view;
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("type", "webview");
            out.put("url", safe(web.getUrl()));
            out.put("title", safe(web.getTitle()));
            try {
                out.put("progress", web.getProgress());
                out.put("canGoBack", web.canGoBack());
                out.put("canGoForward", web.canGoForward());
            } catch (Throwable ignored) {
            }
            return out;
        }

        private static String safe(String value) {
            return value == null ? "" : value;
        }
    }

    static final class WebViewActionProvider implements DebugActionProvider {
        private final AppDebugHub hub;

        WebViewActionProvider(AppDebugHub hub) {
            this.hub = hub;
        }

        @Override public String namespace() {
            return "webview";
        }

        @Override public boolean handles(String action) {
            return "webview.eval".equals(action);
        }

        @Override public Map<String, Object> handle(Context context, String action,
                                                   Map<String, Object> args) {
            Map<String, Object> out = new LinkedHashMap<>();
            Object jsValue = args == null ? null : args.get("js");
            String js = jsValue == null ? "" : String.valueOf(jsValue);
            if (js.trim().isEmpty()) {
                out.put("ok", false);
                out.put("error", "webview.eval 需要参数 js");
                return out;
            }
            int timeout = 5000;
            if (args != null && args.get("timeout_ms") instanceof Number) {
                timeout = ((Number) args.get("timeout_ms")).intValue();
            }
            timeout = Math.max(500, Math.min(15000, timeout));
            final Activity activity = hub.currentActivity();
            if (activity == null) {
                out.put("ok", false);
                out.put("error", "当前没有 App Activity");
                return out;
            }
            final CountDownLatch started = new CountDownLatch(1);
            final CountDownLatch done = new CountDownLatch(1);
            final AtomicReference<WebView> found = new AtomicReference<>();
            final AtomicReference<String> value = new AtomicReference<>();
            final AtomicReference<String> url = new AtomicReference<>("");
            final AtomicReference<String> failure = new AtomicReference<>();
            new Handler(Looper.getMainLooper()).post(() -> {
                try {
                    View root = activity.getWindow().getDecorView();
                    WebView web = findWebView(root);
                    if (web == null) {
                        failure.set("当前界面没有可见 WebView");
                        return;
                    }
                    found.set(web);
                    url.set(web.getUrl() == null ? "" : web.getUrl());
                    web.evaluateJavascript(js, result -> {
                        value.set(result);
                        done.countDown();
                    });
                } catch (Throwable t) {
                    failure.set(String.valueOf(t.getMessage()));
                } finally {
                    started.countDown();
                }
            });
            try {
                if (!started.await(3, TimeUnit.SECONDS)) {
                    out.put("ok", false);
                    out.put("error", "等待主线程超时");
                    return out;
                }
                if (found.get() == null) {
                    out.put("ok", false);
                    out.put("error", failure.get() == null ? "没有可见 WebView" : failure.get());
                    return out;
                }
                if (!done.await(timeout, TimeUnit.MILLISECONDS)) {
                    out.put("ok", false);
                    out.put("error", "WebView JS 执行超时");
                    return out;
                }
                out.put("ok", true);
                out.put("value", value.get() == null ? "null" : value.get());
                out.put("json_encoded", true);
                out.put("url", url.get());
                return out;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                out.put("ok", false);
                out.put("error", "webview.eval 被中断");
                return out;
            }
        }

        private static WebView findWebView(View view) {
            if (view == null || !view.isShown()) return null;
            if (view instanceof WebView) return (WebView) view;
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) {
                    WebView found = findWebView(group.getChildAt(i));
                    if (found != null) return found;
                }
            }
            return null;
        }
    }

    static final class ComposeDebugAdapter implements DebugViewAdapter {
        @Override public boolean supports(View view) {
            return ComposeDebugSupport.isComposeView(view);
        }

        @Override public Map<String, Object> describe(View view) {
            try {
                return ComposeDebugSupport.describe(view);
            } catch (Throwable ignored) {
                return null;
            }
        }
    }

    static final class ComposeActionProvider implements DebugActionProvider {
        private final AppDebugHub hub;

        ComposeActionProvider(AppDebugHub hub) {
            this.hub = hub;
        }

        @Override public String namespace() {
            return "compose";
        }

        @Override public boolean handles(String action) {
            return "compose.click".equals(action)
                    || "compose.long_click".equals(action)
                    || "compose.set_text".equals(action);
        }

        @Override public Map<String, Object> handle(Context context, String action,
                                                   Map<String, Object> args) {
            Map<String, Object> out = new LinkedHashMap<>();
            final Activity activity = hub.currentActivity();
            if (activity == null) {
                out.put("ok", false);
                out.put("error", "当前没有 App Activity");
                return out;
            }
            final CountDownLatch latch = new CountDownLatch(1);
            final AtomicReference<Map<String, Object>> result = new AtomicReference<>();
            final AtomicReference<String> failure = new AtomicReference<>();
            new Handler(Looper.getMainLooper()).post(() -> {
                try {
                    View root = activity.getWindow().getDecorView();
                    View compose = findComposeView(root);
                    if (compose == null) {
                        failure.set("当前界面没有 Compose 根视图");
                    } else {
                        result.set(ComposeDebugSupport.performAction(compose, action, args));
                    }
                } catch (Throwable t) {
                    failure.set(String.valueOf(t.getMessage()));
                } finally {
                    latch.countDown();
                }
            });
            try {
                if (!latch.await(3, TimeUnit.SECONDS)) {
                    out.put("ok", false);
                    out.put("error", "等待主线程超时");
                    return out;
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                out.put("ok", false);
                out.put("error", "Compose 动作被中断");
                return out;
            }
            if (result.get() != null) return result.get();
            out.put("ok", false);
            out.put("error", failure.get() == null ? "Compose 动作失败" : failure.get());
            return out;
        }

        private static View findComposeView(View view) {
            if (view == null || !view.isShown()) return null;
            if (ComposeDebugSupport.isComposeView(view)) return view;
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) {
                    View found = findComposeView(group.getChildAt(i));
                    if (found != null) return found;
                }
            }
            return null;
        }
    }

    static final class AccessibilityActionProvider implements DebugActionProvider {
        @Override public String namespace() {
            return "accessibility";
        }

        @Override public boolean handles(String action) {
            return "accessibility.set".equals(action) || "accessibility.toggle".equals(action);
        }

        @Override public Map<String, Object> handle(Context context, String action,
                                                   Map<String, Object> args) {
            Map<String, Object> out = new LinkedHashMap<>();
            boolean before = AccessibilitySwitchHelper.isEnabled(context);
            Boolean target = parseBoolean(args == null ? null : args.get("enabled"));
            if ("accessibility.toggle".equals(action)) target = !before;
            if (target == null) {
                out.put("ok", false);
                out.put("error", "accessibility.set 需要布尔参数 enabled；或使用 accessibility.toggle");
                return out;
            }
            boolean ok = false;
            try {
                ok = AccessibilitySwitchHelper.setEnabledSilently(context, target);
            } catch (Throwable t) {
                out.put("exception", String.valueOf(t.getMessage()));
            }
            boolean after = AccessibilitySwitchHelper.isEnabled(context);
            out.put("ok", after == target);
            out.put("requested", target);
            out.put("enabled", after);
            out.put("changed", before != after);
            out.put("hasWriteSecureSettings",
                    AccessibilitySwitchHelper.hasWriteSecureSettings(context));
            out.put("shizukuReady", AccessibilitySwitchHelper.canUseShizuku());
            if (after != target) {
                out.put("error", "无法静默切换无障碍：需要 WRITE_SECURE_SETTINGS 或已授权的 Shizuku。"
                        + " 可用 app_ui_action 点击“无障碍权限”跳转系统设置，或在电脑执行 adb shell pm grant "
                        + context.getPackageName()
                        + " android.permission.WRITE_SECURE_SETTINGS");
            } else if (!ok) {
                out.put("note", "读取结果与请求一致");
            }
            return out;
        }

        private static Boolean parseBoolean(Object value) {
            if (value instanceof Boolean) return (Boolean) value;
            if (value instanceof Number) return ((Number) value).intValue() != 0;
            if (value instanceof String) {
                String v = ((String) value).trim().toLowerCase(java.util.Locale.ROOT);
                if ("true".equals(v) || "1".equals(v) || "on".equals(v) || "yes".equals(v)) {
                    return Boolean.TRUE;
                }
                if ("false".equals(v) || "0".equals(v) || "off".equals(v) || "no".equals(v)) {
                    return Boolean.FALSE;
                }
            }
            return null;
        }
    }
}
