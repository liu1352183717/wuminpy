package com.wumin.core;

/**
 * 主机对 Shizuku 能力的统一契约。
 *
 * <p>实现由 {@code :shizuku} 模块提供，经 {@link AppServices} 暴露给宿主与 Python；
 * 所有 shell 命令通过 Shizuku UserService 以 shell/root 身份执行，不再依赖被移除的
 * {@code Shizuku.newProcess}。</p>
 */
public interface ShizukuBridge {

    /** Shizuku 服务是否已安装并正在运行（binder 存活）。 */
    boolean isAvailable();

    /** 设备上是否安装了 Shizuku 管理应用。 */
    boolean isInstalled();

    /** 是否为旧版 Shizuku（< 11），旧版不支持运行时权限申请模型。 */
    boolean isPreV11();

    /** 是否已获得本应用的 Shizuku API 权限。 */
    boolean hasPermission();

    /** 权限被拒绝后是否应展示申请理由。 */
    boolean shouldShowRequestPermissionRationale();

    /** 拉起 Shizuku 权限申请对话框；服务不可用时返回 false。 */
    boolean requestPermission();

    /** Shizuku 服务版本号；不可用时返回 -1。 */
    int getVersion();

    /** Shizuku 服务的 uid；不可用时返回 -1。 */
    int getUid();

    /** 打开 Shizuku 管理应用；未安装或启动失败返回 false。 */
    boolean openManager();

    /** 以 Shizuku 身份执行 shell 命令并返回标准输出；失败抛出 IllegalStateException。 */
    String runCommand(String command, int timeoutSeconds);

    /** 内置终端的受限系统命令。未委托时以应用 UID 运行，仍使用独立管道。 */
    void startTerminalCommand(String[] argv, android.os.ParcelFileDescriptor channel, boolean requestShell);
}
