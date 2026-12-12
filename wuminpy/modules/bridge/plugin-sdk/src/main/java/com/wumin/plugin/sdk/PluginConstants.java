package com.wumin.plugin.sdk;

public final class PluginConstants {

    public static final String ACTION_PLUGIN_SERVICE = "com.wumin.plugin.ACTION_PLUGIN";

    public static final String EXTRA_PLUGIN_ID = "plugin_id";
    public static final String EXTRA_PLUGIN_TYPE = "plugin_type";

    public static final String META_PLUGIN_ID = "com.wumin.plugin.PLUGIN_ID";
    public static final String META_PLUGIN_VERSION = "com.wumin.plugin.PLUGIN_VERSION";
    public static final String META_PLUGIN_TYPE = "com.wumin.plugin.PLUGIN_TYPE";
    public static final String META_PLUGIN_NAME = "com.wumin.plugin.PLUGIN_NAME";
    public static final String META_PLUGIN_ENTRY = "com.wumin.plugin.PLUGIN_ENTRY";
    public static final String META_PLUGIN_DESC = "com.wumin.plugin.PLUGIN_DESC";
    public static final String META_PLUGIN_AUTHOR = "com.wumin.plugin.PLUGIN_AUTHOR";

    public static final String TYPE_APK_NATIVE = "apk_native";
    public static final String TYPE_APK_LOCAL = "apk_local";
    public static final String TYPE_MERGED = "merged";
    public static final String TYPE_PYTHON = "python";

    public static final int STATUS_NONE = 0;
    public static final int STATUS_LOADED = 1;
    public static final int STATUS_ACTIVATED = 2;
    public static final int STATUS_DEACTIVATED = 3;
    public static final int STATUS_ERROR = -1;

    /**
     * AIDL protocol version. Host passes this in onActivate config Bundle
     * as "protocol_version". Plugin should verify compatibility.
     *
     * Increment when AIDL interfaces change incompatibly.
     */
    public static final int PROTOCOL_VERSION = 1;

    /** onActivate config key for the protocol version int. */
    public static final String KEY_PROTOCOL_VERSION = "protocol_version";

    /** onActivate config key for the host callback Binder. */
    public static final String KEY_HOST_CALLBACK = "host_callback";

    private PluginConstants() {}
}
