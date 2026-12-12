package com.wumin.wuminpy.plugin;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.os.Bundle;
import android.os.RemoteException;

import com.wumin.core.plugin.IHostServiceProvider;
import com.wumin.core.plugin.IPluginManager;
import com.wumin.core.plugin.PluginDescriptor;
import com.wumin.plugin.sdk.IPluginHost;
import com.wumin.plugin.sdk.IPluginCallback;
import com.wumin.plugin.sdk.PluginConstants;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * PluginManager — manages APK-based plugins only (apk_native, apk_local).
 *
 * Python scripts are managed by ScriptManager / ScriptProcessPool and
 * execute as independent processes, not through this plugin system.
 */
public class PluginManager implements IPluginManager {

    static volatile PluginManager sInstance;

    /**
     * Set by {@code FeatureBootstrap.init()} before calling {@link #init(Context)}.
     * When false, init() is a no-op — PluginManager is only meaningful in the
     * main process; child processes use AIDL cross-process callbacks instead.
     */
    public static boolean sIsMainProcess = false;

    public static PluginManager getInstance() {
        if (sInstance == null) {
            synchronized (PluginManager.class) {
                if (sInstance == null) sInstance = new PluginManager();
            }
        }
        return sInstance;
    }

    Context mAppContext;
    boolean mInitialized;
    final PluginDiscovery mDiscovery = new PluginDiscovery();
    final PluginLoader mLoader = new PluginLoader();

    final ConcurrentHashMap<String, PluginDescriptor> mDiscovered = new ConcurrentHashMap<>();
    final ConcurrentHashMap<String, ServiceConnection> mBindings = new ConcurrentHashMap<>();
    final ConcurrentHashMap<String, IPluginHost> mActiveHosts = new ConcurrentHashMap<>();
    final ConcurrentHashMap<String, IHostServiceProvider> mHostServices = new ConcurrentHashMap<>();
    final CopyOnWriteArrayList<PluginEventListener> mEventListeners = new CopyOnWriteArrayList<>();

    final IPluginCallback.Stub mHostCallback = new IPluginCallback.Stub() {
        @Override
        public void sendEvent(String eventType, Bundle data) throws RemoteException {
            broadcastEvent(eventType, data);
        }

        @Override
        public Bundle requestHostService(String serviceName, Bundle params) throws RemoteException {
            return handleHostService(serviceName, params);
        }

        @Override
        public void onStatusChanged(int statusCode, String message) throws RemoteException {
            Bundle data = new Bundle();
            data.putInt("statusCode", statusCode);
            data.putString("message", message);
            broadcastEvent("_plugin_status", data);
        }

        @Override
        public void log(String tag, String message, boolean isError) throws RemoteException {
            // 插件经 AIDL 上报的日志，统一进宿主日志面板
            com.wumin.logger.LogManager.getInstance()
                    .addLog("[" + tag + "] " + message, isError, com.wumin.logger.LogSource.PLUGIN);
        }
    };

    PluginManager() {}

    public void init(Context context) {
        if (mInitialized) return;

        // PluginManager is only meaningful in the main process.
        // FeatureBootstrap sets sIsMainProcess before calling init().
        // In child processes (:script_*, :plugin_host), PluginManager
        // would create a stale instance that can't discover installed
        // APK plugins and blocks the cross-process AIDL fallback path.
        if (!sIsMainProcess) {
            android.util.Log.w("PluginManager",
                    "Skipping init in non-main process (pid=" + android.os.Process.myPid() + ")");
            return;
        }

        mInitialized = true;
        mAppContext = context.getApplicationContext();

        final File internalPluginsDir = new File(mAppContext.getFilesDir(), "plugins");
        if (!internalPluginsDir.exists()) internalPluginsDir.mkdirs();

        // 拷贝内置插件 + 扫描插件需要读多个 APK，放在后台跑，避免拖慢冷启动。
        // 列表在扫描完成前可能为空，插件页刷新时会重新取。
        new Thread(() -> {
            try {
                copyBundledPlugins(internalPluginsDir);
                discoverPlugins();
            } catch (Exception e) {
                android.util.Log.e("PluginManager", "后台初始化插件失败", e);
            }
        }, "plugin-init").start();
    }

    @Override
    public void discoverPlugins() {
        // Preserve runtime state before clearing (only for plugins still alive)
        ConcurrentHashMap<String, PluginDescriptor> previous = new ConcurrentHashMap<>(mDiscovered);
        mDiscovered.clear();

        List<PluginDescriptor> installed = mDiscovery.scanInstalledPlugins(mAppContext);
        List<PluginDescriptor> local = mDiscovery.scanLocalPlugins(
                mAppContext, mAppContext.getFilesDir() + "/plugins");
        List<PluginDescriptor> bundledIndexedApk = mDiscovery.scanBundledIndexedApkPlugins(
                mAppContext, mAppContext.getFilesDir() + "/plugins");
        List<PluginDescriptor> bundledMerged = mDiscovery.scanBundledMergedPlugins(mAppContext);
        List<PluginDescriptor> discovered = mergeDescriptors(installed, local,
                bundledIndexedApk, bundledMerged);
        for (PluginDescriptor d : discovered) {
            // Skip Python-type plugins — those are now handled by ScriptManager
            if (PluginConstants.TYPE_PYTHON.equals(d.pluginType)) {
                android.util.Log.i("PluginManager", "Skipping Python plugin: " + d.pluginId
                        + " (use ScriptManager for Python scripts)");
                continue;
            }
            PluginDescriptor old = previous.get(d.pluginId);
            if (old != null && old.isActive && isPluginActive(d.pluginId)) {
                d.isActive = true;
                d.statusCode = old.statusCode;
                d.statusMessage = old.statusMessage;
            }
            mDiscovered.put(d.pluginId, d);
        }
    }

    @Override
    public List<PluginDescriptor> getDiscoveredPlugins() {
        return new ArrayList<>(mDiscovered.values());
    }

    @Override
    public PluginDescriptor getPlugin(String pluginId) {
        return mDiscovered.get(pluginId);
    }

    @Override
    public void activatePlugin(String pluginId, Bundle config) {
        PluginDescriptor desc = mDiscovered.get(pluginId);
        if (desc == null) throw new IllegalArgumentException("Plugin not found: " + pluginId);
        if (config == null) config = new Bundle();

        // Inject protocol version so plugin can verify AIDL compatibility
        config.putInt(PluginConstants.KEY_PROTOCOL_VERSION, PluginConstants.PROTOCOL_VERSION);

        // Validate dependencies — all declared deps must be discoverable
        for (String depId : desc.dependencies) {
            PluginDescriptor dep = mDiscovered.get(depId);
            if (dep == null) {
                throw new IllegalArgumentException(
                        "Plugin " + pluginId + " depends on missing plugin: " + depId);
            }
        }

        switch (desc.pluginType) {
            case PluginConstants.TYPE_APK_NATIVE:
                activateInstalled(desc, config);
                break;
            case PluginConstants.TYPE_APK_LOCAL:
                activateLocalApk(desc, config);
                break;
            case PluginConstants.TYPE_MERGED:
                activateMerged(desc, config);
                break;
            default:
                throw new IllegalArgumentException("Unsupported plugin type: " + desc.pluginType
                        + " (Python scripts should use ScriptManager.runScript())");
        }
    }

    void activateInstalled(PluginDescriptor desc, Bundle config) {
        mLoader.loadInstalledPlugin(mAppContext, desc, config, mHostCallback,
                new PluginLoader.LoadCallback() {
                    @Override
                    public void onLoaded(String pluginId, IPluginHost hostProxy, ServiceConnection conn) {
                        mActiveHosts.put(pluginId, hostProxy);
                        mBindings.put(pluginId, conn);
                        desc.isActive = true;
                        desc.statusCode = PluginConstants.STATUS_ACTIVATED;
                        desc.statusMessage = "已激活";
                        notifyPluginStatus(pluginId, PluginConstants.STATUS_ACTIVATED, "已激活");
                    }

                    @Override
                    public void onLoadFailed(String pluginId, String error) {
                        mActiveHosts.remove(pluginId);
                        desc.isActive = false;
                        desc.statusCode = PluginConstants.STATUS_ERROR;
                        desc.statusMessage = error;
                        notifyPluginStatus(pluginId, PluginConstants.STATUS_ERROR, error);
                    }
                });
    }

    void activateLocalApk(PluginDescriptor desc, Bundle config) {
        IPluginHost host = mLoader.loadLocalApkPlugin(mAppContext, desc, config, mHostCallback);
        if (host != null) {
            mActiveHosts.put(desc.pluginId, host);
            desc.isActive = true;
            desc.statusCode = PluginConstants.STATUS_ACTIVATED;
            desc.statusMessage = "已激活";
            notifyPluginStatus(desc.pluginId, PluginConstants.STATUS_ACTIVATED, "已激活");
        } else {
            desc.isActive = false;
            desc.statusCode = PluginConstants.STATUS_ERROR;
            desc.statusMessage = "Failed to load local APK plugin";
            notifyPluginStatus(desc.pluginId, PluginConstants.STATUS_ERROR, "Failed to load local APK plugin");
        }
    }

    void activateMerged(PluginDescriptor desc, Bundle config) {
        IPluginHost host = mLoader.loadMergedPlugin(mAppContext, desc, config, mHostCallback);
        if (host != null) {
            mActiveHosts.put(desc.pluginId, host);
            desc.isActive = true;
            desc.statusCode = PluginConstants.STATUS_ACTIVATED;
            desc.statusMessage = "activated";
            notifyPluginStatus(desc.pluginId, PluginConstants.STATUS_ACTIVATED, "activated");
        } else {
            desc.isActive = false;
            desc.statusCode = PluginConstants.STATUS_ERROR;
            desc.statusMessage = "Failed to load merged plugin";
            notifyPluginStatus(desc.pluginId, PluginConstants.STATUS_ERROR, "Failed to load merged plugin");
        }
    }

    void notifyPluginStatus(String pluginId, int statusCode, String message) {
        Bundle data = new Bundle();
        data.putString("pluginId", pluginId);
        data.putInt("statusCode", statusCode);
        data.putString("message", message);
        for (PluginEventListener listener : mEventListeners) {
            listener.onPluginEvent(pluginId, "_plugin_status", data);
        }
    }

    @Override
    public void deactivatePlugin(String pluginId) {
        PluginDescriptor desc = mDiscovered.get(pluginId);
        if (desc == null) return;

        IPluginHost host = mActiveHosts.remove(pluginId);
        if (host != null) {
            try {
                host.onDeactivate();
            } catch (RemoteException ignored) {}
        }

        ServiceConnection conn = mBindings.remove(pluginId);
        if (conn != null) {
            mAppContext.unbindService(conn);
        }

        desc.isActive = false;
        desc.statusCode = PluginConstants.STATUS_DEACTIVATED;
    }

    @Override
    public boolean isPluginActive(String pluginId) {
        return mActiveHosts.containsKey(pluginId);
    }

    @Override
    public Bundle callPlugin(String pluginId, String method, Bundle params) {
        return callPlugin(pluginId, method, params, 0);
    }

    @Override
    public Bundle callPlugin(String pluginId, String method, Bundle params, long timeoutMs) {
        if (params == null) params = new Bundle();

        IPluginHost host = mActiveHosts.get(pluginId);
        if (host == null) {
            Bundle error = new Bundle();
            error.putString("error", "Plugin not active: " + pluginId);
            return error;
        }

        if (timeoutMs <= 0) {
            try {
                return host.call(method, params);
            } catch (RemoteException e) {
                Bundle error = new Bundle();
                error.putString("error", e.getMessage());
                return error;
            }
        }

        // Timeout variant: call on a separate thread with a CountDownLatch
        final Bundle[] result = {null};
        final java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        final String finalMethod = method;
        final Bundle finalParams = params;

        com.wumin.core.util.ThreadPools.IO.execute(() -> {
            try {
                result[0] = host.call(finalMethod, finalParams);
            } catch (RemoteException e) {
                result[0] = new Bundle();
                result[0].putString("error", e.getMessage());
            } finally {
                latch.countDown();
            }
        });

        try {
            if (!latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                Bundle error = new Bundle();
                error.putString("error", "Call timeout");
                return error;
            }
        } catch (InterruptedException e) {
            Bundle error = new Bundle();
            error.putString("error", "Interrupted");
            return error;
        }

        return result[0] != null ? result[0] : Bundle.EMPTY;
    }

    @Override
    public Bundle requestHostService(String serviceName, Bundle params) {
        return handleHostService(serviceName, params);
    }

    @Override
    public void broadcastEvent(String eventType, Bundle data) {
        if (data == null) data = new Bundle();

        // Update descriptor for _plugin_status events so UI reflects latest state
        if ("_plugin_status".equals(eventType)) {
            String pid = data.getString("pluginId");
            if (pid != null) {
                PluginDescriptor desc = mDiscovered.get(pid);
                if (desc != null) {
                    desc.statusCode = data.getInt("statusCode", desc.statusCode);
                    String msg = data.getString("message");
                    if (msg != null) desc.statusMessage = msg;
                }
            }
        }

        for (Map.Entry<String, IPluginHost> entry : mActiveHosts.entrySet()) {
            try {
                entry.getValue().onEvent(eventType, data);
            } catch (RemoteException ignored) {}
        }

        for (PluginEventListener listener : mEventListeners) {
            listener.onPluginEvent(null, eventType, data);
        }
    }

    @Override
    public void loadFromPath(String path) {
        PluginDescriptor desc = mDiscovery.parseLocalFile(path);
        if (desc != null && !PluginConstants.TYPE_PYTHON.equals(desc.pluginType)) {
            mDiscovered.put(desc.pluginId, desc);
        }
    }

    @Override
    public void rescan() {
        discoverPlugins();
    }

    public void activateBundledPlugins() {
        discoverPlugins();
        for (PluginDescriptor desc : getDiscoveredPlugins()) {
            if (!PluginConstants.TYPE_APK_LOCAL.equals(desc.pluginType)
                    && !PluginConstants.TYPE_MERGED.equals(desc.pluginType)) {
                continue;
            }
            if (isPluginActive(desc.pluginId)) {
                continue;
            }
            if (!desc.autoActivate) {
                android.util.Log.i("PluginManager",
                        "Bundled plugin autoActivate=false: " + desc.pluginId);
                continue;
            }
            try {
                activatePlugin(desc.pluginId, new Bundle());
            } catch (Exception e) {
                android.util.Log.w("PluginManager",
                        "Auto-activate bundled plugin failed: " + desc.pluginId, e);
            }
        }
    }

    @Override
    public boolean deletePlugin(String pluginId) {
        PluginDescriptor desc = mDiscovered.get(pluginId);
        if (desc == null) return false;

        // 先停用
        deactivatePlugin(pluginId);

        // 删文件
        if (desc.apkPath != null) {
            File f = new File(desc.apkPath);
            if (f.exists()) f.delete();
        }

        // 删解压目录
        File extractedDir = new File(mAppContext.getFilesDir(),
                "plugins/" + pluginId);
        deleteRecursive(extractedDir);

        mDiscovered.remove(pluginId);
        return true;
    }

    void deleteRecursive(File dir) {
        PluginStorage.deleteRecursive(this, dir);
    }

    public void addEventListener(PluginEventListener listener) {
        mEventListeners.add(listener);
    }

    public void removeEventListener(PluginEventListener listener) {
        mEventListeners.remove(listener);
    }

    /** Import a file from SAF URI into the app's internal plugin directory. */
    public String importPlugin(android.net.Uri uri, String fileName) {
        return PluginStorage.importPlugin(this, uri, fileName);
    }

    Bundle handleHostService(String serviceName, Bundle params) {
        IHostServiceProvider provider = mHostServices.get(serviceName);
        if (provider != null) {
            return provider.handleService(serviceName, params);
        }
        Bundle result = new Bundle();
        result.putString("error", "Unknown service: " + serviceName);
        return result;
    }

    @Override
    public void registerHostServiceProvider(String serviceName, IHostServiceProvider provider) {
        mHostServices.put(serviceName, provider);
    }

    /**
     * Copy bundled plugins from assets/plugins/ to the internal plugins directory.
     */
    void copyBundledPlugins(File destDir) {
        PluginStorage.copyBundledPlugins(this, destDir);
    }

    Map<String, Integer> loadBundledPluginVersions() {
        return PluginStorage.loadBundledPluginVersions(this);
    }

    List<PluginDescriptor> mergeDescriptors(List<PluginDescriptor>... groups) {
        return PluginStorage.mergeDescriptors(this, groups);
    }

}
