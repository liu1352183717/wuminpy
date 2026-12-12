package com.wumin.automation.tool;

/**
 * 文件工具路径策略：只允许 /sdcard 与 App 私有目录。
 *
 * 用 canonical 路径做前缀匹配，避免 `..` 或相似前缀绕过。
 */
public final class PathPolicy {

    private PathPolicy() {
    }

    public static boolean isAllowed(String canonicalPath, String appFilesDir) {
        if (canonicalPath == null || appFilesDir == null) return false;
        if (canonicalPath.equals("/sdcard") || canonicalPath.startsWith("/sdcard/")) return true;
        if (canonicalPath.startsWith("/storage/emulated/0/")) return true;
        if (canonicalPath.equals(appFilesDir)) return true;
        return canonicalPath.startsWith(appFilesDir + "/");
    }
}
