package com.wumin.wuminpy.plugin;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/**
 * 用户手动放行的插件（仅本次进程有效）。
 *
 * 签名与宿主不一致的插件默认拒绝加载，用户在弹窗里点“仍要加载”后记在这里。
 */
public final class PluginTrust {

    private static final Set<String> APPROVED =
            Collections.synchronizedSet(new HashSet<String>());

    private PluginTrust() {
    }

    public static boolean isApproved(String pluginId) {
        return pluginId != null && APPROVED.contains(pluginId);
    }

    public static void approve(String pluginId) {
        if (pluginId != null) APPROVED.add(pluginId);
    }

    public static void revoke(String pluginId) {
        if (pluginId != null) APPROVED.remove(pluginId);
    }
}
