package com.wumin.core;

/**
 * Python / 插件可直接静态调用的 Shizuku 门面。
 *
 * <p>Python 侧通过 {@code JavaClass("com.wumin.core.ShizukuApi")} 调用；未安装或未授权时
 * 查询类方法返回安全默认值，执行命令会抛出带原因说明的异常。</p>
 */
public final class ShizukuApi {
    private static final int DEFAULT_TIMEOUT_SECONDS = 30;

    private ShizukuApi() {
    }

    private static ShizukuBridge bridge() {
        return AppServices.find(ShizukuBridge.class);
    }

    public static boolean isAvailable() {
        ShizukuBridge bridge = bridge();
        return bridge != null && bridge.isAvailable();
    }

    public static boolean isInstalled() {
        ShizukuBridge bridge = bridge();
        return bridge != null && bridge.isInstalled();
    }

    public static boolean isPreV11() {
        ShizukuBridge bridge = bridge();
        return bridge != null && bridge.isPreV11();
    }

    public static boolean hasPermission() {
        ShizukuBridge bridge = bridge();
        return bridge != null && bridge.hasPermission();
    }

    public static boolean shouldShowRequestPermissionRationale() {
        ShizukuBridge bridge = bridge();
        return bridge != null && bridge.shouldShowRequestPermissionRationale();
    }

    public static boolean requestPermission() {
        ShizukuBridge bridge = bridge();
        return bridge != null && bridge.requestPermission();
    }

    public static int getVersion() {
        ShizukuBridge bridge = bridge();
        return bridge == null ? -1 : bridge.getVersion();
    }

    public static int getUid() {
        ShizukuBridge bridge = bridge();
        return bridge == null ? -1 : bridge.getUid();
    }

    public static boolean openManager() {
        ShizukuBridge bridge = bridge();
        return bridge != null && bridge.openManager();
    }

    public static boolean isReady() {
        ShizukuBridge bridge = bridge();
        return bridge != null && bridge.isAvailable() && !bridge.isPreV11()
                && bridge.hasPermission();
    }

    public static String runCommand(String command) {
        return runCommand(command, DEFAULT_TIMEOUT_SECONDS);
    }

    public static String runCommand(String command, int timeoutSeconds) {
        ShizukuBridge bridge = bridge();
        if (bridge == null) {
            throw new IllegalStateException("Shizuku 服务未注册");
        }
        if (!bridge.isAvailable()) {
            throw new IllegalStateException("Shizuku 服务未运行，请先安装并启动 Shizuku");
        }
        if (bridge.isPreV11()) {
            throw new IllegalStateException("Shizuku 版本过旧（需要 v11 及以上）");
        }
        if (!bridge.hasPermission()) {
            throw new IllegalStateException("尚未获得 Shizuku 权限，请先在抽屉“Shizuku 权限”中授权");
        }
        if (command == null || command.isEmpty()) {
            throw new IllegalArgumentException("command 不能为空");
        }
        int timeout = timeoutSeconds <= 0 ? DEFAULT_TIMEOUT_SECONDS
                : Math.min(timeoutSeconds, 300);
        return bridge.runCommand(command, timeout);
    }

    /** 未安装桥接模块时返回 false。请求发出后失败不可重试，避免重复执行。 */
    public static boolean startTerminalCommand(String[] argv, android.os.ParcelFileDescriptor channel) {
        ShizukuBridge bridge = bridge();
        if (bridge == null) return false;
        boolean shell = isReady() && bridge.getUid() == 2000;
        bridge.startTerminalCommand(argv, channel, shell);
        return true;
    }
}
