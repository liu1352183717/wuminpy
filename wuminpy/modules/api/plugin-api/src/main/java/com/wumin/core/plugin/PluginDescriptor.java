package com.wumin.core.plugin;

import java.util.Collections;
import java.util.List;

/**
 * Host-side plugin descriptor: metadata plus runtime state.
 *
 * Conversion to/from the SDK's PluginInfo is provided by
 * PluginDescriptorConverter in plugin-runtime.
 */
public class PluginDescriptor {
    public String pluginId;
    public String pluginName;
    public String versionName;
    public int versionCode;
    public String description;
    public String author;
    public String pluginType;
    public String packageName;
    public String serviceClassName;
    public String entryPoint;
    public String apkPath;
    public int priority;
    public long installedTimestamp;
    public boolean autoActivate = true;

    /** Permissions the plugin declares. Host may enforce these. */
    public List<String> permissions = Collections.emptyList();
    /** Plugin IDs this plugin depends on. Host validates before activation. */
    public List<String> dependencies = Collections.emptyList();

    public boolean isActive;
    public int statusCode;
    public String statusMessage;
}
