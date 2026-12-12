package com.wumin.wuminpy.plugin;

import com.wumin.core.plugin.PluginDescriptor;
import com.wumin.plugin.sdk.PluginConstants;
import com.wumin.plugin.sdk.PluginInfo;

/**
 * Converts between {@link PluginDescriptor} (core, host-side) and
 * {@link PluginInfo} (plugin-sdk, AIDL Parcelable).
 *
 * Lives in the app module because it depends on both core and plugin-sdk;
 * neither of those modules depends on the other.
 */
public final class PluginDescriptorConverter {

    private PluginDescriptorConverter() {}

    /** Convert host-side descriptor to AIDL-parcelable PluginInfo. */
    public static PluginInfo toPluginInfo(PluginDescriptor desc) {
        PluginInfo info = new PluginInfo();
        info.pluginId = desc.pluginId;
        info.pluginName = desc.pluginName;
        info.versionName = desc.versionName;
        info.versionCode = desc.versionCode;
        info.description = desc.description;
        info.author = desc.author;
        info.pluginType = desc.pluginType;
        info.packageName = desc.packageName;
        info.serviceClassName = desc.serviceClassName;
        info.entryPoint = desc.entryPoint;
        info.apkPath = desc.apkPath;
        info.priority = desc.priority;
        info.installedTimestamp = desc.installedTimestamp;
        return info;
    }

    /** Populate a host-side descriptor from an AIDL PluginInfo. Does NOT touch runtime state. */
    public static PluginDescriptor fromPluginInfo(PluginInfo info) {
        PluginDescriptor desc = new PluginDescriptor();
        desc.pluginId = info.pluginId;
        desc.pluginName = info.pluginName;
        desc.versionName = info.versionName;
        desc.versionCode = info.versionCode;
        desc.description = info.description;
        desc.author = info.author;
        desc.pluginType = info.pluginType;
        desc.packageName = info.packageName;
        desc.serviceClassName = info.serviceClassName;
        desc.entryPoint = info.entryPoint;
        desc.apkPath = info.apkPath;
        desc.priority = info.priority;
        desc.installedTimestamp = info.installedTimestamp;
        desc.statusCode = PluginConstants.STATUS_LOADED;
        return desc;
    }
}
