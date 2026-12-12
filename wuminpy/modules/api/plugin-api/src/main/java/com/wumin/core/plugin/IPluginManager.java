package com.wumin.core.plugin;

import android.os.Bundle;
import java.util.List;

public interface IPluginManager {
    void discoverPlugins();
    List<PluginDescriptor> getDiscoveredPlugins();
    PluginDescriptor getPlugin(String pluginId);
    void activatePlugin(String pluginId, Bundle config);
    void deactivatePlugin(String pluginId);
    boolean isPluginActive(String pluginId);

    /** Synchronous RPC call with no timeout. It may block indefinitely. */
    Bundle callPlugin(String pluginId, String method, Bundle params);

    /**
     * RPC call with a timeout. Returns an error Bundle with key "error"
     * containing "Call timeout" if the plugin does not respond in time.
     */
    Bundle callPlugin(String pluginId, String method, Bundle params, long timeoutMs);

    /** Request a registered host service. Plugins use this via IPluginCallback. */
    Bundle requestHostService(String serviceName, Bundle params);

    void broadcastEvent(String eventType, Bundle data);
    void loadFromPath(String path);
    void rescan();
    boolean deletePlugin(String pluginId);
    void registerHostServiceProvider(String serviceName, IHostServiceProvider provider);
}
