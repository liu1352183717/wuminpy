package com.wumin.wuminpy.plugin;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.IBinder;
import android.os.RemoteException;

import com.wumin.core.plugin.PluginDescriptor;
import com.wumin.plugin.sdk.IPluginHost;
import com.wumin.plugin.sdk.IPluginCallback;
import com.wumin.plugin.sdk.PluginConstants;

public class PluginLoader {

    public interface LoadCallback {
        void onLoaded(String pluginId, IPluginHost hostProxy, ServiceConnection conn);
        void onLoadFailed(String pluginId, String error);
    }

    /** Load an installed APK plugin via AIDL bindService. */
    public void loadInstalledPlugin(Context context, PluginDescriptor desc, Bundle config,
                                    IPluginCallback hostCallback, LoadCallback callback) {
        Intent intent = new Intent(PluginConstants.ACTION_PLUGIN_SERVICE);
        intent.setPackage(desc.packageName);

        final ServiceConnection[] holder = new ServiceConnection[1];
        holder[0] = new ServiceConnection() {
            @Override
            public void onServiceConnected(ComponentName name, IBinder service) {
                IPluginHost host = IPluginHost.Stub.asInterface(service);
                try {
                    if (hostCallback != null) {
                        config.putBinder(PluginConstants.KEY_HOST_CALLBACK, hostCallback.asBinder());
                    }
                    host.onActivate(config);
                    callback.onLoaded(desc.pluginId, host, holder[0]);
                } catch (RemoteException e) {
                    callback.onLoadFailed(desc.pluginId, e.getMessage());
                }
            }

            @Override
            public void onServiceDisconnected(ComponentName name) {
                callback.onLoadFailed(desc.pluginId, "Service disconnected");
            }
        };

        // On some OEM ROMs (ColorOS/OxygenOS), bindService to a never-launched
        // app is blocked by "auto-start" management. Try startService first to
        // wake the process, then bind.
        boolean bound = tryBind(context, intent, holder[0]);
        android.util.Log.i("PluginLoader", "bindService for " + desc.pluginId
                + " package=" + desc.packageName + " returned=" + bound);

        if (!bound) {
            // Explicit ComponentName fallback
            Intent explicit = new Intent();
            explicit.setComponent(new ComponentName(desc.packageName, desc.serviceClassName));
            bound = tryBind(context, explicit, holder[0]);
            android.util.Log.i("PluginLoader", "bindService explicit retry: returned=" + bound);
        }

        if (!bound) {
            // Last resort: launch a transparent Activity to whitelist the plugin
            // app in OEM "auto-start" management (ColorOS/OxygenOS etc.), then bind.
            android.util.Log.i("PluginLoader", "startService blocked by OEM, trying WakeActivity...");
            try {
                Intent wake = new Intent();
                wake.setClassName(desc.packageName,
                        desc.packageName + ".WakeActivity");
                wake.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                        | Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | Intent.FLAG_ACTIVITY_NO_ANIMATION);
                context.startActivity(wake);
                // WakeActivity auto-finishes; give OEM a moment to whitelist
                try { Thread.sleep(500); } catch (InterruptedException ignored) {}
                bound = tryBind(context, intent, holder[0]);
                android.util.Log.i("PluginLoader", "bindService after WakeActivity: returned=" + bound);
            } catch (Exception e) {
                android.util.Log.e("PluginLoader", "WakeActivity failed: " + e.getMessage());
            }
        }

        if (!bound) {
            callback.onLoadFailed(desc.pluginId, "bindService returned false (all attempts)");
        }
    }

    private boolean tryBind(Context context, Intent intent, ServiceConnection conn) {
        int flags = Context.BIND_AUTO_CREATE;
        return context.bindService(intent, conn, flags);
    }

    /** Load a local APK plugin in-process via DexClassLoader. */
    public IPluginHost loadLocalApkPlugin(Context context, PluginDescriptor desc, Bundle config,
                                          IPluginCallback hostCallback) {
        try {
            // 进程内加载 = 插件拿到宿主全部权限：默认只信同证书，用户手动放行的除外。
            // 例外：随 APK 内置、被复制到私有 files/plugins/ 下的插件，内容由我们自己打包，
            // 按路径直接信任（外部导入的插件仍走证书校验 + 弹窗）。
            boolean bundled = desc.apkPath != null
                    && desc.apkPath.startsWith(context.getFilesDir().getAbsolutePath() + "/plugins/");
            if (!bundled
                    && !PluginSignatureVerifier.isTrusted(context, desc.apkPath)
                    && !PluginTrust.isApproved(desc.pluginId)) {
                android.util.Log.w("PluginLoader",
                        "插件签名与宿主不一致，且用户未放行: " + desc.pluginId);
                return null;
            }
            ClassLoader cl = loadDex(context, desc.apkPath);
            Class<?> pluginClass = cl.loadClass(desc.serviceClassName);

            Object instance = pluginClass.getDeclaredConstructor().newInstance();
            if (instance instanceof IPluginHost) {
                IPluginHost host = (IPluginHost) instance;
                injectInProcessHooks(context, pluginClass, instance, config, hostCallback);

                // For in-process plugins, try to set callback directly (no Binder needed).
                if (hostCallback != null) {
                    boolean directSet = false;
                    try {
                        java.lang.reflect.Method setter = pluginClass.getMethod(
                                "setHostCallback", IPluginCallback.class);
                        setter.invoke(instance, hostCallback);
                        directSet = true;
                    } catch (NoSuchMethodException ignored) {
                        // Plugin doesn't have setHostCallback — use Binder fallback
                    }
                    if (!directSet) {
                        config.putBinder(PluginConstants.KEY_HOST_CALLBACK, hostCallback.asBinder());
                    }
                }
                host.onActivate(config);
                return host;
            }
            if (instance instanceof android.app.Service) {
                IPluginHost host = bindInProcessService(context, (android.app.Service) instance,
                        config, hostCallback);
                if (host != null) return host;
            }
        } catch (Exception e) {
            android.util.Log.e("PluginLoader", "loadLocalApkPlugin failed", e);
            return null;
        }
        return null;
    }

    private IPluginHost bindInProcessService(Context context, android.app.Service service,
                                             Bundle config, IPluginCallback hostCallback) {
        try {
            attachBaseContext(service, context.getApplicationContext());
            service.onCreate();
            IBinder binder = service.onBind(new Intent(PluginConstants.ACTION_PLUGIN_SERVICE));
            IPluginHost host = IPluginHost.Stub.asInterface(binder);
            if (host == null) return null;
            if (hostCallback != null) {
                config.putBinder(PluginConstants.KEY_HOST_CALLBACK, hostCallback.asBinder());
            }
            host.onActivate(config);
            return host;
        } catch (Exception e) {
            android.util.Log.e("PluginLoader", "bindInProcessService failed", e);
            return null;
        }
    }

    private void attachBaseContext(android.app.Service service, Context context) throws Exception {
        java.lang.reflect.Method method = android.content.ContextWrapper.class
                .getDeclaredMethod("attachBaseContext", Context.class);
        method.setAccessible(true);
        method.invoke(service, context);
    }

    /** Load a plugin whose dex was merged into the host APK at build time. */
    public IPluginHost loadMergedPlugin(Context context, PluginDescriptor desc, Bundle config,
                                        IPluginCallback hostCallback) {
        try {
            Class<?> pluginClass = context.getClassLoader().loadClass(desc.serviceClassName);
            Object instance = pluginClass.getDeclaredConstructor().newInstance();
            if (instance instanceof IPluginHost) {
                IPluginHost host = (IPluginHost) instance;
                injectInProcessHooks(context, pluginClass, instance, config, hostCallback);
                host.onActivate(config);
                return host;
            }
        } catch (Exception e) {
            android.util.Log.e("PluginLoader", "loadMergedPlugin failed", e);
            return null;
        }
        return null;
    }

    private ClassLoader loadDex(Context context, String apkPath) throws Exception {
        try {
            Class<?> dexLoader = Class.forName("com.wumin.python.DexLoader");
            try {
                java.lang.reflect.Method method = dexLoader.getMethod("loadApk", String.class);
                return (ClassLoader) method.invoke(null, apkPath);
            } catch (NoSuchMethodException ignored) {
                java.lang.reflect.Method method = dexLoader.getMethod("loadDex", String.class);
                return (ClassLoader) method.invoke(null, apkPath);
            }
        } catch (ClassNotFoundException e) {
            throw new IllegalStateException(
                    "DexLoader is unavailable. Add python bridge runtime before using apk_local plugins.", e);
        }
    }

    private void injectInProcessHooks(Context context, Class<?> pluginClass, Object instance,
                                      Bundle config, IPluginCallback hostCallback) {
        try {
            java.lang.reflect.Method setter = pluginClass.getMethod("setAppContext", Context.class);
            setter.invoke(instance, context.getApplicationContext());
        } catch (NoSuchMethodException ignored) {
            // Optional hook.
        } catch (Exception e) {
            android.util.Log.w("PluginLoader", "setAppContext failed", e);
        }

        if (hostCallback == null) {
            return;
        }
        boolean directSet = false;
        try {
            java.lang.reflect.Method setter = pluginClass.getMethod(
                    "setHostCallback", IPluginCallback.class);
            setter.invoke(instance, hostCallback);
            directSet = true;
        } catch (NoSuchMethodException ignored) {
            // Plugin doesn't have setHostCallback; use Binder fallback.
        } catch (Exception e) {
            android.util.Log.w("PluginLoader", "setHostCallback failed", e);
        }
        if (!directSet) {
            config.putBinder(PluginConstants.KEY_HOST_CALLBACK, hostCallback.asBinder());
        }
    }
}
