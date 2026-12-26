package com.wumin.scriptapp;

import android.app.Application;
import android.content.Context;
import android.os.Handler;
import android.os.Looper;

import com.wumin.core.WebViewProcess;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;

/**
 * Application 子类——首次启动解压 Python 运行时资产。
 * 关键：在主线程强制加载 libwuminpy.so，确保 JNI_OnLoad 的 FindClass 能正确解析。
 */
public class ApkOwnApp extends Application {
    private static ApkOwnApp instance;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    /** Python 初始化必须等待资产解压完成后才能进行 */
    private static final CountDownLatch assetsReady = new CountDownLatch(1);

    public static CountDownLatch getAssetsReadyLatch() {
        return assetsReady;
    }

    /** 强制类加载器在 native 库加载之前解析 PythonRunner */
    @SuppressWarnings("unused")
    private static final Class<?> PRIME_RUNNER = com.wumin.python.PythonRunner.class;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(base);
        WebViewProcess.configure(base);
    }

    @Override
    public void onCreate() {
        // ═══ 第一行：写启动追踪文件 ═══
        try {
            java.io.File trace = new java.io.File(getFilesDir().getParent(), "startup_trace.txt");
            java.io.FileWriter fw = new java.io.FileWriter(trace, true);
            fw.write(new java.text.SimpleDateFormat("HH:mm:ss").format(new java.util.Date())
                    + " onCreate start\n");
            fw.flush();
            fw.close();
        } catch (Exception ignored) {}

        super.onCreate();
        instance = this;

        // 安装全局崩溃捕获（markRunning 移到 Activity 中，避免误判）
        CrashHandler.install(this);
        com.wumin.core.AppContext.init(this);
        com.wumin.logger.LogManager.getInstance().init(this);
        initPluginRuntime();

        // ── 在主线程加载 native 库（确保 JNI_OnLoad FindClass 正确）──
        try {
            String libPath = getApplicationInfo().nativeLibraryDir + "/libwuminpy.so";
//            System.load(libPath);
            System.loadLibrary("wuminpy");
            traceLog("native lib loaded OK");
        } catch (Exception e) {
            traceLog("native lib load error: " + e.getMessage());
            android.util.Log.e("ApkOwnApp", "加载 libwuminpy.so 失败", e);
        }

        // 异步解压 Python 资产（仅在首次启动时）
        // 解压完成后通过 CountDownLatch 通知等待方
        new Thread(() -> {
            try {
                traceLog("extract start");
                extractAssetsIfNeeded();
                traceLog("extract done");
            } catch (Exception e) {
                traceLog("extract error: " + e.getMessage());
                android.util.Log.e("ApkOwnApp", "资产解压失败", e);
            } finally {
                assetsReady.countDown();
            }
        }).start();

        traceLog("onCreate done");
    }

    private static void traceLog(String msg) {
        try {
            java.io.File trace = new java.io.File(instance.getFilesDir().getParent(), "startup_trace.txt");
            java.io.FileWriter fw = new java.io.FileWriter(trace, true);
            fw.write(new java.text.SimpleDateFormat("HH:mm:ss.SSS").format(new java.util.Date())
                    + " " + msg + "\n");
            fw.flush();
            fw.close();
        } catch (Exception ignored) {}
    }

    public static Context getContext() { return instance; }

    private void initPluginRuntime() {
        try {
            com.wumin.wuminpy.plugin.PluginManager.sIsMainProcess = true;
            com.wumin.wuminpy.plugin.PluginManager pluginManager =
                    com.wumin.wuminpy.plugin.PluginManager.getInstance();
            pluginManager.init(this);
            com.wumin.core.ServiceRegistry.INSTANCE.register(
                    com.wumin.core.plugin.IPluginManager.class, pluginManager);
            pluginManager.activateBundledPlugins();
            traceLog("plugin runtime initialized");
        } catch (Exception e) {
            traceLog("plugin runtime init error: " + e.getMessage());
            android.util.Log.w("ApkOwnApp", "plugin runtime init failed", e);
        }
    }

    private void extractAssetsIfNeeded() throws Exception {
        File marker = new File(getFilesDir(), ".assets_ok");
        String version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName
                + ":" + getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
        if (marker.exists() && version.equals(readText(marker))) return;

        File usrDir = new File(getFilesDir(), "usr");
        copyAssets("python", usrDir);

        // 复制用户脚本
        File scriptDir = new File(getFilesDir(), "script");
        scriptDir.mkdirs();
        copyAssets("script", scriptDir);

        try (FileOutputStream out = new FileOutputStream(marker, false)) {
            out.write(version.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static String readText(File file) {
        try (java.io.FileInputStream in = new java.io.FileInputStream(file);
             java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream()) {
            byte[] buf = new byte[1024];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return out.toString("UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    private void copyAssets(String path, File dest) throws Exception {
        String[] files = getAssets().list(path);
        if (files == null || files.length == 0) {
            // 可能是文件，直接复制
            try (InputStream in = getAssets().open(path);
                 FileOutputStream out = new FileOutputStream(dest)) {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            }
            return;
        }
        dest.mkdirs();
        for (String f : files) {
            copyAssets(path + "/" + f, new File(dest, f));
        }
    }
}
