package com.wumin.wuminpy.components;

/**
 * 归档条目安全校验：拒绝绝对路径与 ../ 穿越。
 *
 * 抽成纯函数便于单测（不依赖 Android）。
 */
public final class ArchiveGuard {

    private ArchiveGuard() {
    }

    public static boolean isSafeEntry(String rawPath) {
        if (rawPath == null) return false;
        String path = rawPath.trim();
        if (path.isEmpty()) return false;
        if (path.startsWith("/") || path.startsWith("\\")) return false;
        // 单盘符路径（如 C:\...）也拒绝
        if (path.length() >= 2 && path.charAt(1) == ':') return false;
        String normalized = path.replace('\\', '/');
        for (String part : normalized.split("/")) {
            if ("..".equals(part)) return false;
        }
        return true;
    }
}
