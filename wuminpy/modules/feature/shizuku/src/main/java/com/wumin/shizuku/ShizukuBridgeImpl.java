package com.wumin.shizuku;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import com.wumin.core.ShizukuBridge;
import android.os.ParcelFileDescriptor;
import android.os.RemoteException;
import android.util.Log;

import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;
import rikka.shizuku.ShizukuProvider;

/**
 * Shizuku 能力的宿主实现：权限申请 + 通过 UserService 执行 shell 命令。
 *
 * <p>Shizuku 的 ServiceConnection 回调固定投递到主线程，因此首次绑定绝不能在主线程阻塞等待；
 * 这里在后台线程预热绑定，命令调用方（Python 脚本线程）等待连接完成后发送 binder 调用。</p>
 */
public final class ShizukuBridgeImpl implements ShizukuBridge {
    private static final String TAG = "ShizukuBridge";
    private static final String MANAGER_PACKAGE = "moe.shizuku.privileged.api";
    private static final int REQUEST_PERMISSION_CODE = 2409;
    private static final int BIND_TIMEOUT_MS = 10_000;

    private final Context appContext;
    private final Shizuku.UserServiceArgs serviceArgs;
    private final Object lock = new Object();
    private final ExecutorService binderWorker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "shizuku-binder");
        t.setDaemon(true);
        return t;
    });

    private IShellService shell;
    private boolean binding;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder binder) {
            IShellService connected = binder != null && binder.pingBinder()
                    ? IShellService.Stub.asInterface(binder) : null;
            synchronized (lock) {
                shell = connected;
                binding = false;
                lock.notifyAll();
            }
            if (connected == null) {
            Log.w(TAG, "Shizuku UserService 返回了无效 binder");
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            synchronized (lock) {
                shell = null;
                binding = false;
                lock.notifyAll();
            }
            Log.w(TAG, "Shizuku UserService 已断开");
        }
    };

    public ShizukuBridgeImpl(Context context) {
        appContext = context.getApplicationContext();
        ComponentName component = new ComponentName(
                appContext.getPackageName(), ShellUserService.class.getName());
        boolean debuggable = (appContext.getApplicationInfo().flags
                & ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        int versionCode = 1;
        try {
            versionCode = appContext.getPackageManager()
                    .getPackageInfo(appContext.getPackageName(), 0).versionCode;
        } catch (PackageManager.NameNotFoundException ignored) {
            // Keep version 1; Shizuku only uses it to decide whether to restart the service.
        }
        serviceArgs = new Shizuku.UserServiceArgs(component)
                .daemon(false)
                .processNameSuffix("shizuku")
                .debuggable(debuggable)
                .version(versionCode);

        try {
            Shizuku.addBinderReceivedListenerSticky(this::onBinderReceived);
            Shizuku.addBinderDeadListener(this::onBinderDead);
            Shizuku.addRequestPermissionResultListener(this::onPermissionResult);
        } catch (Throwable t) {
            Log.w(TAG, "注册 Shizuku 监听失败", t);
        }
        primeBindingAsync();
    }

    /** 多进程支持：必须在 Application 静态块等最早时机调用。 */
    public static void enableMultiProcessSupport(boolean isProviderProcess) {
        ShizukuProvider.enableMultiProcessSupport(isProviderProcess);
    }

    /** 在非 provider 进程请求通过广播共享的 Shizuku binder。 */
    public static void requestBinderForNonProviderProcess(Context context) {
        ShizukuProvider.requestBinderForNonProviderProcess(context);
    }

    private void onBinderReceived() {
        primeBindingAsync();
    }

    private void onBinderDead() {
        synchronized (lock) {
            shell = null;
            binding = false;
            lock.notifyAll();
        }
    }

    private void onPermissionResult(int requestCode, int grantResult) {
        if (requestCode != REQUEST_PERMISSION_CODE) return;
        if (grantResult == PackageManager.PERMISSION_GRANTED) {
            primeBindingAsync();
        }
    }

    private void primeBindingAsync() {
        binderWorker.execute(() -> {
            try {
                if (isAvailable() && !isPreV11() && hasPermission()) {
                    ensureShell(BIND_TIMEOUT_MS / 1000);
                }
            } catch (Throwable t) {
            Log.w(TAG, "预热 Shizuku UserService 失败", t);
            }
        });
    }

    @Override
    public boolean isAvailable() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public boolean isInstalled() {
        try {
            appContext.getPackageManager().getPackageInfo(MANAGER_PACKAGE, 0);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public boolean isPreV11() {
        try {
            return Shizuku.isPreV11();
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public boolean hasPermission() {
        try {
            return isAvailable() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public boolean shouldShowRequestPermissionRationale() {
        try {
            return isAvailable() && Shizuku.shouldShowRequestPermissionRationale();
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public boolean requestPermission() {
        if (!isAvailable() || isPreV11()) return false;
        if (hasPermission()) return true;
        try {
            Shizuku.requestPermission(REQUEST_PERMISSION_CODE);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "申请 Shizuku 权限失败", t);
            return false;
        }
    }

    @Override
    public int getVersion() {
        try {
            return isAvailable() ? Shizuku.getVersion() : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public int getUid() {
        try {
            return isAvailable() ? Shizuku.getUid() : -1;
        } catch (Throwable t) {
            return -1;
        }
    }

    @Override
    public boolean openManager() {
        try {
            Intent intent = appContext.getPackageManager().getLaunchIntentForPackage(MANAGER_PACKAGE);
            if (intent == null) return false;
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            appContext.startActivity(intent);
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "无法打开 Shizuku 管理应用", t);
            return false;
        }
    }

    @Override
    public String runCommand(String command, int timeoutSeconds) {
        IShellService service = ensureShell(Math.min(Math.max(timeoutSeconds, 1), 300));
        if (service == null) {
            throw new IllegalStateException("Shizuku UserService 不可用");
        }
        try {
            String raw = service.runShell(command, timeoutSeconds);
            JSONObject result = new JSONObject(raw);
            String stdout = result.optString("stdout", "");
            String stderr = result.optString("stderr", "");
            if (result.optBoolean("timedOut", false)) {
                throw new IllegalStateException("Shizuku 命令超时（" + timeoutSeconds + "s）"
                        + (stderr.isEmpty() ? "" : ": " + stderr.trim()));
            }
            if (result.optBoolean("truncated", false)) {
                throw new IllegalStateException("Shizuku 命令输出超过 256KiB 上限，请重定向到文件后再读取");
            }
            int exit = result.optInt("exit", -1);
            if (exit != 0) {
                String detail = stderr.trim();
                throw new IllegalStateException("Shizuku 命令失败（exit=" + exit + "）"
                        + (detail.isEmpty() ? "" : ": " + detail));
            }
            return stdout;
        } catch (IllegalStateException e) {
            throw e;
        } catch (Throwable t) {
            Log.w(TAG, "执行 Shizuku 命令失败", t);
            throw new IllegalStateException("执行 Shizuku 命令失败: " + t.getMessage(), t);
        }
    }

    @Override
    public void startTerminalCommand(String[] argv, ParcelFileDescriptor channel, boolean requestShell) {
        // cmd 通过 Binder 转交 stdio。应用私有 PTY 无法直接交给 system_server。
        if (!requestShell) {
            try {
                TerminalCommand.start(argv, ParcelFileDescriptor.dup(channel.getFileDescriptor()),
                        appContext.getApplicationInfo().uid);
            } catch (java.io.IOException error) {
                throw new IllegalStateException("无法打开本地命令通道", error);
            }
            return;
        }
        IShellService service = ensureShell(BIND_TIMEOUT_MS / 1000);
        try {
            service.startTerminalCommand(argv, channel);
        } catch (RemoteException error) {
            throw new IllegalStateException("系统命令传输中断", error);
        }
    }

    /**
     * 确保 UserService 已连接。主线程调用且尚未连接时直接抛错，避免等待主线程回调造成死锁。
     */
    private IShellService ensureShell(int timeoutSeconds) {
        if (!isAvailable()) {
            throw new IllegalStateException("Shizuku 服务未运行");
        }
        if (isPreV11()) {
            throw new IllegalStateException("Shizuku 版本过旧（需要 v11 及以上）");
        }
        if (!hasPermission()) {
            throw new IllegalStateException("尚未获得 Shizuku 权限");
        }
        IShellService alive = aliveShell();
        if (alive != null) return alive;
        if (Looper.myLooper() == Looper.getMainLooper()) {
            throw new IllegalStateException("首次连接 Shizuku UserService 需要后台线程，不能阻塞主线程");
        }

        synchronized (lock) {
            while (true) {
                alive = aliveShell();
                if (alive != null) return alive;
                if (binding) break;
                binding = true;
                try {
                    Shizuku.bindUserService(serviceArgs, connection);
                } catch (Throwable t) {
                    binding = false;
                    lock.notifyAll();
                    throw new IllegalStateException("绑定 Shizuku UserService 失败: " + t.getMessage(), t);
                }
                break;
            }
            long deadline = SystemClock.uptimeMillis() + timeoutSeconds * 1000L;
            while (true) {
                alive = aliveShell();
                if (alive != null) return alive;
                long remaining = deadline - SystemClock.uptimeMillis();
                if (remaining <= 0) {
                    binding = false;
                    throw new IllegalStateException("等待 Shizuku UserService 连接超时");
                }
                try {
                    lock.wait(remaining);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    binding = false;
                    throw new IllegalStateException("等待 Shizuku UserService 被中断", e);
                }
            }
        }
    }

    private IShellService aliveShell() {
        IShellService candidate = shell;
        if (candidate == null) return null;
        try {
            if (candidate.asBinder().pingBinder()) return candidate;
        } catch (Throwable ignored) {
            // Binder died; fall through and let the caller rebind.
        }
        return null;
    }
}
