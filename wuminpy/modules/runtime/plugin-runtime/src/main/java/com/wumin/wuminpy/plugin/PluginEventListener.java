package com.wumin.wuminpy.plugin;

import android.os.Bundle;

public interface PluginEventListener {
    void onPluginEvent(String pluginId, String eventType, Bundle data);
}
