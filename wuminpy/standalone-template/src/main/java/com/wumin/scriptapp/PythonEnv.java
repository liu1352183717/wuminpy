package com.wumin.scriptapp;

import android.content.Context;
import android.system.Os;

import com.wumin.python.PythonRunner;

import java.io.File;
import java.util.concurrent.TimeUnit;

/**
 * Python 环境初始化——设置环境变量后委托给 PythonRunner。
 */
public class PythonEnv {
    private static volatile boolean initialized = false;

    public static void ensureInitialized(Context context) {
        if (initialized) return;
        // 等待资产解压完成（不能在 synchronized 内等待，避免死锁）
        try {
            boolean ready = ApkOwnApp.getAssetsReadyLatch().await(30, TimeUnit.SECONDS);
            if (!ready) {
                android.util.Log.w("PythonEnv", "资产解压超时，尝试继续初始化...");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("等待资源解压被中断", e);
        }
        synchronized (PythonEnv.class) {
            if (initialized) return;
            injectEnvironment(context);
            fixHardcodedPaths(context);
            PythonRunner.ensureInitialized(context);
            initialized = true;
        }
    }

    private static void injectEnvironment(Context context) {
        String filesDir = context.getFilesDir().getAbsolutePath();
        String usrDir = filesDir + "/usr";
        String usrLib = usrDir + "/lib";
        String nativeLib = context.getApplicationInfo().nativeLibraryDir;

        try {
            Os.setenv("PYTHONHOME", usrDir, true);
            Os.setenv("PYTHONPATH",
                    usrLib + "/python3.14:" + usrLib + "/python3.14/site-packages",
                    true);
            // LD_LIBRARY_PATH: Android linker 在 N+ 上忽略此变量，但 CPython
            // 内部 ctypes/util.py 会检查它来定位共享库，因此仍需要设置
            String currentLd = Os.getenv("LD_LIBRARY_PATH");
            String newLd = nativeLib + ":" + usrLib
                    + (currentLd != null ? ":" + currentLd : "");
            Os.setenv("LD_LIBRARY_PATH", newLd, true);
            // 注意：不设置 LD_PRELOAD — Android linker 在生产版本上忽略它
        } catch (Exception e) {
            throw new RuntimeException("设置环境变量失败", e);
        }
    }

    private static void fixHardcodedPaths(Context context) {
        try {
            String cacheDir = context.getCacheDir().getAbsolutePath();
            String filesDir = context.getFilesDir().getAbsolutePath();
            Os.setenv("TMPDIR", cacheDir, true);
            Os.setenv("TEMP", cacheDir, true);
            Os.setenv("SSL_CERT_FILE",
                    filesDir + "/usr/lib/python3.14/certifi/cacert.pem", true);
            Os.setenv("CURL_CA_BUNDLE",
                    filesDir + "/usr/lib/python3.14/certifi/cacert.pem", true);
            Os.setenv("REQUESTS_CA_BUNDLE",
                    filesDir + "/usr/lib/python3.14/certifi/cacert.pem", true);
        } catch (Exception e) {
            android.util.Log.e("PythonEnv", "fix paths failed", e);
        }
    }

    public static int runFile(Context context, String filePath, String[] args) {
        ensureInitialized(context);
        return PythonRunner.runFileNative(
                new File(context.getFilesDir(), "usr").getAbsolutePath(),
                args != null ? args : new String[]{filePath},
                context,
                false
        );
    }
}
