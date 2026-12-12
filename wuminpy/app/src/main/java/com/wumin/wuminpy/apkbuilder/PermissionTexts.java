package com.wumin.wuminpy.apkbuilder;

/**
 * 权限名称与说明文案。
 *
 * 从 BuildApkActivity 抽出来的纯函数，方便复用与测试。
 */
public final class PermissionTexts {

    private PermissionTexts() {
    }

    /** 列表项展示用：短名 + 说明 + 完整权限名。 */
    public static String toPermissionLabel(String permission) {
        String name = shortName(permission);
        return name + "\n" + describe(name) + "\n" + permission;
    }

    /** 去掉 android.permission. 前缀。 */
    public static String shortName(String permission) {
        String prefix = "android.permission.";
        if (permission != null && permission.startsWith(prefix)) {
            return permission.substring(prefix.length());
        }
        return permission == null ? "" : permission;
    }

    /** 给用户看的中文说明。 */
    public static String describe(String name) {
        if ("INTERNET".equals(name)) return "允许访问网络。";
        if ("ACCESS_NETWORK_STATE".equals(name)) return "读取网络连接状态。";
        if ("ACCESS_WIFI_STATE".equals(name)) return "读取 Wi-Fi 状态。";
        if ("CAMERA".equals(name)) return "使用摄像头。";
        if ("RECORD_AUDIO".equals(name)) return "使用麦克风。";
        if ("POST_NOTIFICATIONS".equals(name)) return "在 Android 13 及以上发送通知。";
        if (name.startsWith("READ_")) return "读取相关系统或用户数据。";
        if (name.startsWith("WRITE_")) return "写入相关系统或用户数据。";
        if (name.startsWith("ACCESS_")) return "访问相关系统能力或状态。";
        if (name.startsWith("FOREGROUND_SERVICE")) return "运行前台服务任务。";
        if (name.startsWith("BLUETOOTH")) return "使用蓝牙功能。";
        return "安卓系统权限。";
    }
}
