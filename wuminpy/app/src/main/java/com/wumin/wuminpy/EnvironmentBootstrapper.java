package com.wumin.wuminpy;

import android.app.Activity;
import android.app.ProgressDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.widget.Toast;

import com.wumin.terminal.AbiDetector;
import com.wumin.merminal.TerminalSetupHelper;

import java.io.File;

/**
 * 启动时的运行环境准备：判断内置资源要不要重装、在后台解压，再交给上层初始化 Python。
 *
 * 从 MainActivity 抽出来，让 Activity 只关心"环境好了之后做什么"。
 */
public final class EnvironmentBootstrapper {

    public interface Callback {
        /** 环境就绪（或本来就无需刷新）。 */
        void onReady();

        /** 资源刷新没完全成功，但仍可继续尝试启动。 */
        void onIncomplete();
    }

    private static final String PREF_ENVIRONMENT_STATE = "environment_state";
    private static final String PREF_DISCLAIMER_ACCEPTED = "disclaimer_accepted";
    private static final String PREF_RUNTIME_READY = "runtime_ready";
    private static final String PREF_RUNTIME_BUNDLE_VERSION = "runtime_bundle_version";
    private static final String PREF_ASSET_BUNDLE_VERSION = "asset_bundle_version";
    private static final String PREF_LAST_UPDATE_TIME = "last_update_time";
    private static final String PREF_LAST_INSTALL_TIME = "last_install_time";

    private final Activity activity;

    public EnvironmentBootstrapper(Activity activity) {
        this.activity = activity;
    }

    /** 供"重建运行环境"使用：清掉版本标记，下次启动会重新解压。 */
    public static void clearState(Context context) {
        context.getSharedPreferences(PREF_ENVIRONMENT_STATE, Context.MODE_PRIVATE)
                .edit().clear().apply();
    }

    /** 需要在安装时整体换成 .pyc 的框架包（顺序无意义）。 */
    private static final String[] FRAMEWORK_PACKAGES = {
            "wumin", "wumin_ai", "wumin_auto", "wumin_auto_inspector", "wumin_plugin",
            "wumin_ui", "wumin_ui2", "wumin_vision", "wumin_ml", "wumin_components",
            "wumin_agent", "wumin_ocr", "wumin_cv"
    };

    /**
     * 同步框架包到 usr/lib/python3.14。
     * 用 sync 版本（拷完删掉 assets 里已经不存在的旧文件），否则从旧版本升级时，
     * 上一版留下的 .py 会一直留在设备上——既可能盖住新的 .pyc，也等于把源码留给了用户。
     */
    private boolean syncFramework(Activity activity) {
        boolean ok = true;
        for (String pkg : FRAMEWORK_PACKAGES) {
            String assetPath = "python/lib/python3.14/" + pkg;
            if (!TerminalSetupHelper.syncAssetsDirectory(
                    activity, assetPath, "usr/lib/python3.14/" + pkg)) {
                ok = false;
            }
        }
        return ok;
    }

    public void ensure(Callback callback) {
        File homeDir = new File(activity.getFilesDir(), "home");
        boolean missingRuntime = !homeDir.exists() || !isRuntimeReady();
        boolean refreshRuntime = missingRuntime || isRuntimeBundleChanged();
        // 开发包只在"重新安装后第一次启动"强制刷新，否则每次冷启动都要重解压 4000+ 文件
        boolean debugRefresh = BuildConfig.DEBUG && isNewInstallSinceLastRun();
        boolean refreshAssets = refreshRuntime || isAssetBundleChanged() || debugRefresh;

        if (!refreshAssets) {
            callback.onReady();
            return;
        }

        ProgressDialog dialog = new ProgressDialog(activity);
        dialog.setCancelable(false);
        if (refreshRuntime) {
            dialog.setMessage("正在初始化运行环境，请稍候...");
        } else if (debugRefresh) {
            dialog.setMessage("正在刷新调试资源...");
        } else {
            dialog.setMessage("正在更新内置资源...");
        }
        dialog.show();

        new Thread(() -> {
            boolean setupOk = true;
            if (refreshRuntime) {
                TerminalSetupHelper.createDirectoryStructure(activity);
                String abi = AbiDetector.getCurrentAbi();
                TerminalSetupHelper.copyAllBinariesFromAssets(activity, abi);
                TerminalSetupHelper.unzipCoreutils(activity);
                TerminalSetupHelper.createBashConfig(activity);
                TerminalSetupHelper.createInputConfig(activity);
                TerminalSetupHelper.createVimConfig(activity);
                TerminalSetupHelper.setupTerminfo(activity);
                if (!TerminalSetupHelper.copyPythonLibraries(activity)) setupOk = false;
                com.wumin.python.DexLoader.init(activity);
                TerminalSetupHelper.setupBusyboxLinks(activity);
                if (!TerminalSetupHelper.copyAssetsDirectory(activity, "share", "usr/share")) setupOk = false;
            }

            String abi = AbiDetector.getCurrentAbi();
            TerminalSetupHelper.copyAllBinariesFromAssets(activity, abi);
            if (!TerminalSetupHelper.copyAssetsDirectory(activity, "cacert", "usr/cacert")) setupOk = false;
            if (!TerminalSetupHelper.syncAssetsDirectory(activity, "example", "usr/example")) setupOk = false;
            if (!syncFramework(activity)) setupOk = false;
            if (!TerminalSetupHelper.copyAssetsDirectory(activity, "ai_tools", "ai_tools")) setupOk = false;
            if (!TerminalSetupHelper.copyAssetsDirectory(activity, "skills", "skills")) setupOk = false;

            // 训练/自定义工具默认模板（只在缺失时复制，不覆盖用户修改）
            java.io.File toolsDir = new java.io.File(activity.getFilesDir(), "home/tools");
            java.io.File toolsRegistry = new java.io.File(toolsDir, "wumin_tools.json");
            if (!toolsRegistry.isFile()) {
                if (!TerminalSetupHelper.copyAssetsDirectory(activity, "train_tools", "home/tools")) {
                    setupOk = false;
                }
            }

            // 用户 Python 库目录：放 .py 进去就生效，不需要重新打包 APK
            if (!writeUserLibraryPath(activity)) setupOk = false;
            writePipConfig(activity);

            // 关键目录/文件自检：环境被破坏时自动补回，避免 python/bash 半残
            setupOk = ensureCriticalPaths(activity) && setupOk;

            if (setupOk) {
                markEnvironmentReady();
            }

            final boolean setupSucceeded = setupOk;
            activity.runOnUiThread(() -> {
                dialog.dismiss();
                if (setupSucceeded) {
                    callback.onReady();
                } else {
                    Toast.makeText(activity, "环境更新未完全完成，下次启动会继续修复", Toast.LENGTH_LONG).show();
                    callback.onIncomplete();
                }
            });
        }).start();
    }

    /** 这次启动前是否刚装过新包（按 lastUpdateTime 判断）。 */
    private boolean isNewInstallSinceLastRun() {
        try {
            long installed = activity.getPackageManager()
                    .getPackageInfo(activity.getPackageName(), 0).lastUpdateTime;
            SharedPreferences prefs = activity.getSharedPreferences(PREF_ENVIRONMENT_STATE, Context.MODE_PRIVATE);
            long last = prefs.getLong(PREF_LAST_INSTALL_TIME, 0);
            if (installed != last) {
                prefs.edit().putLong(PREF_LAST_INSTALL_TIME, installed).apply();
                return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private boolean isRuntimeReady() {
        SharedPreferences prefs = activity.getSharedPreferences(PREF_ENVIRONMENT_STATE, Context.MODE_PRIVATE);
        return prefs.getBoolean(PREF_RUNTIME_READY, false) || hasLegacyAssetMarker();
    }

    private boolean isRuntimeBundleChanged() {
        SharedPreferences prefs = activity.getSharedPreferences(PREF_ENVIRONMENT_STATE, Context.MODE_PRIVATE);
        int defaultVersion = hasLegacyAssetMarker() ? BuildConfig.RUNTIME_BUNDLE_VERSION : 0;
        int storedVersion = prefs.getInt(PREF_RUNTIME_BUNDLE_VERSION, defaultVersion);
        return storedVersion != BuildConfig.RUNTIME_BUNDLE_VERSION;
    }

    private boolean isAssetBundleChanged() {
        SharedPreferences prefs = activity.getSharedPreferences(PREF_ENVIRONMENT_STATE, Context.MODE_PRIVATE);
        int storedVersion = prefs.getInt(PREF_ASSET_BUNDLE_VERSION, 0);
        return storedVersion != BuildConfig.ASSET_BUNDLE_VERSION;
    }

    private boolean hasLegacyAssetMarker() {
        SharedPreferences prefs = activity.getSharedPreferences(PREF_DISCLAIMER_ACCEPTED, Context.MODE_PRIVATE);
        return prefs.getLong(PREF_LAST_UPDATE_TIME, 0) > 0;
    }

    private void markEnvironmentReady() {
        SharedPreferences prefs = activity.getSharedPreferences(PREF_ENVIRONMENT_STATE, Context.MODE_PRIVATE);
        prefs.edit()
                .putBoolean(PREF_RUNTIME_READY, true)
                .putInt(PREF_RUNTIME_BUNDLE_VERSION, BuildConfig.RUNTIME_BUNDLE_VERSION)
                .putInt(PREF_ASSET_BUNDLE_VERSION, BuildConfig.ASSET_BUNDLE_VERSION)
                .apply();
    }

    /** pip 配置：国内镜像，避免默认 PyPI 慢或不通。 */
    private static void writePipConfig(Activity activity) {
        try {
            java.io.File pipDir = new java.io.File(activity.getFilesDir(), "home/.pip");
            if (!pipDir.isDirectory() && !pipDir.mkdirs()) return;
            String body = "[global]\n"
                    + "index-url = https://pypi.tuna.tsinghua.edu.cn/simple\n"
                    + "trusted-host = pypi.tuna.tsinghua.edu.cn\n"
                    + "timeout = 60\n";
            try (java.io.FileWriter w = new java.io.FileWriter(new java.io.File(pipDir, "pip.conf"), false)) {
                w.write(body);
            }
        } catch (Exception ignored) {
        }
    }

    private static final String[] USER_LIB_DIRS = {
            "/sdcard/PYLibs",
    };

    /** 把用户库目录写进 site-packages 的 .pth，让脚本直接 import 到。 */
    private static boolean writeUserLibraryPath(Activity activity) {
        try {
            java.io.File sitePackages = new java.io.File(activity.getFilesDir(), "usr/lib/python3.14/site-packages");
            if (!sitePackages.isDirectory() && !sitePackages.mkdirs()) return false;
            StringBuilder body = new StringBuilder();
            for (String dir : USER_LIB_DIRS) {
                java.io.File f = new java.io.File(dir);
                if (!f.isDirectory()) f.mkdirs();
                body.append(dir).append('\n');
            }
            java.io.File pth = new java.io.File(sitePackages, "wumin-userlib.pth");
            try (java.io.FileWriter w = new java.io.FileWriter(pth, false)) {
                w.write(body.toString());
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** 检查并修复关键目录；python 标准库缺失时重新解压。 */
    private static boolean ensureCriticalPaths(Activity activity) {
        boolean ok = true;
        for (String rel : new String[]{"usr/bin", "usr/lib", "usr/tmp", "usr/etc", "home", "home/.pip"}) {
            java.io.File dir = new java.io.File(activity.getFilesDir(), rel);
            if (!dir.isDirectory() && !dir.mkdirs()) ok = false;
        }
        // Python 头文件缺失会导致 pip 编译 C 扩展失败
        java.io.File pythonHeader = new java.io.File(activity.getFilesDir(), "usr/include/python3.14/Python.h");
        if (!pythonHeader.isFile()) {
            if (!TerminalSetupHelper.copyAssetsDirectory(activity,
                    "python/include/python3.14", "usr/include/python3.14")) {
                ok = false;
            }
        }
        // 关键二进制缺失时重新解压（例如被误删/上次安装中断）
        java.io.File binDir = new java.io.File(activity.getFilesDir(), "usr/bin");
        java.io.File pythonBin = new java.io.File(binDir, "python3");
        java.io.File bashBin = new java.io.File(binDir, "bash");
        java.io.File busyboxBin = new java.io.File(binDir, "busybox");
        String[] binEntries = binDir.list();
        int binCount = binEntries == null ? 0 : binEntries.length;
        if (!pythonBin.isFile() || !bashBin.isFile() || !busyboxBin.isFile() || binCount < 120) {
            try {
                TerminalSetupHelper.copyAllBinariesFromAssets(activity, AbiDetector.getCurrentAbi());
                TerminalSetupHelper.setupBusyboxLinks(activity);
            } catch (Exception e) {
                ok = false;
            }
        }
        java.io.File encodings = new java.io.File(activity.getFilesDir(), "usr/lib/python3.14/encodings");
        if (!encodings.isDirectory()) {
            try {
                if (!TerminalSetupHelper.copyPythonLibraries(activity)) ok = false;
                String base = "python/lib/python3.14/";
                for (String pkg : new String[]{"wumin", "wumin_auto", "wumin_ai", "wumin_plugin",
                        "wumin_ui", "wumin_ui2", "wumin_ml", "wumin_vision", "wumin_components"}) {
                    if (!TerminalSetupHelper.copyAssetsDirectory(activity, base + pkg, "usr/lib/python3.14/" + pkg)) {
                        ok = false;
                    }
                }
            } catch (Exception e) {
                ok = false;
            }
        }
        return ok;
    }
}
