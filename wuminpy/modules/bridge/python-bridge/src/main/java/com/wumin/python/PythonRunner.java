package com.wumin.python;


import android.content.Context;
import android.system.Os;
import com.wumin.logger.AppLog;

import com.wumin.core.AppContext;
import com.wumin.core.AppConfig;

import java.io.*;
import java.util.concurrent.atomic.AtomicBoolean;

public class PythonRunner {

    public static final String ACTION_STOP_SCRIPT = "com.wumin.STOP_SCRIPT";
    public static final String ACTION_SCRIPT_FINISHED = "com.wumin.SCRIPT_FINISHED";
    public static final String EXTRA_SCRIPT_ID = "script_id";
    public static final String EXTRA_ERROR = "error";
    private static Context appContext;
    private static volatile boolean initialized = false;
    private static AtomicBoolean running = new AtomicBoolean(false);

    /** Exposed for cross-process plugin communication via broadcasts. */
    public static Context getAppContext() {
        return appContext;
    }

    public static void runCode(Context context, String pythonCode) {
        File tempFile = new File(context.getCacheDir(), "temp_code_" + System.currentTimeMillis() + ".py");
        try (FileOutputStream fos = new FileOutputStream(tempFile)) {
            fos.write(pythonCode.getBytes());
            runFile(context, tempFile.getAbsolutePath());
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            tempFile.delete();
        }
    }

    public static void runFile(Context context, String filePath) {
        File pythonHome = new File(context.getFilesDir(), "usr");
        String[] args = new String[]{filePath};
        runFileNative(pythonHome.getAbsolutePath(), args, context,false);
    }

    public static int runFileNative(String pythonHome, String[] args, Context context, boolean isDebug) {
        return runFileNative(pythonHome, args, context, isDebug, false);
    }

    public static int runFileNative(String pythonHome, String[] args, Context context, boolean isDebug, boolean keepScriptObjects) {
        return runFileNativeInternal(pythonHome, args, context, isDebug, keepScriptObjects);
    }

    public static int runModuleNative(String pythonHome, String moduleName, String[] args, Context context, boolean isDebug) {
        String[] moduleArgs = new String[(args != null ? args.length : 0) + 2];
        moduleArgs[0] = "--module";
        moduleArgs[1] = moduleName;
        if (args != null && args.length > 0) {
            System.arraycopy(args, 0, moduleArgs, 2, args.length);
        }
        return runFileNativeInternal(pythonHome, moduleArgs, context, isDebug, false);
    }

    private static int runFileNativeInternal(String pythonHome, String[] args, Context context, boolean isDebug, boolean keepScriptObjects) {
        String externalScriptDir = AppConfig.getScriptDirPath();
        int extraCount = 2 + (isDebug ? 1 : 0) + (keepScriptObjects ? 1 : 0);
        String[] newArgs = new String[args.length + extraCount];
        System.arraycopy(args, 0, newArgs, 0, args.length);

        int index = args.length;
        newArgs[index++] = "--external-dir";
        newArgs[index++] = externalScriptDir;

        if (isDebug) {
            newArgs[index++] = "--debug";
        }
        if (keepScriptObjects) {
            newArgs[index] = "--keep-script-objects";
        }

        return runPython(pythonHome, newArgs, context);
    }

    public static void ensureInitialized(Context context) {
        if (!initialized) {
            synchronized (PythonRunner.class) {
                if (!initialized) {
                    try {
                        appContext = context.getApplicationContext();
                        AppContext.init(appContext);
                        injectEnvironmentVariables(appContext);
                        System.loadLibrary("wuminpy");
                        if (isProtectedHostApp(appContext)) {
                            verifyAndroidRuntime(appContext);
                        }
                        redirectStdioToLogcat();
                        initEnvironment();
                        initClassLoader(appContext);
                        initBridge();
                        initialized = true;
                        AppLog.i("PythonRunner", "Python init done");
                    } catch (Exception e) {
                        throw new RuntimeException("init failed", e);
                    }
                }
            }
        }
    }

    public static void cleanup() {
        running.set(false);
        if (initialized) {
            cleanupNative();
            initialized = false;
        }
    }

    private static boolean isProtectedHostApp(Context context) {
        return "com.wumin.wuminpy".equals(context.getPackageName());
    }

    private static void injectEnvironmentVariables(Context context) {
        try {
            String filesDir = context.getFilesDir().getAbsolutePath();
            String usrDir = filesDir + "/usr";
            String usrLib = usrDir + "/lib";
            String nativeLib = context.getApplicationInfo().nativeLibraryDir;
            String cacheDir = context.getCacheDir().getAbsolutePath();
            String certifiPath = usrLib + "/python3.14/certifi/cacert.pem";
            String fallbackCertPath = usrDir + "/cacert/cacert.pem";
            String certPath = new File(certifiPath).exists() ? certifiPath : fallbackCertPath;

            Os.setenv("PYTHONHOME", usrDir, true);
            Os.setenv("PYTHONPATH", usrLib + "/python3.14:" + usrLib + "/python3.14/site-packages", true);
            Os.setenv("TMPDIR", cacheDir, true);
            Os.setenv("TEMP", cacheDir, true);
            Os.setenv("SSL_CERT_FILE", certPath, true);
            Os.setenv("CURL_CA_BUNDLE", certPath, true);
            Os.setenv("REQUESTS_CA_BUNDLE", certPath, true);

            String currentLd = Os.getenv("LD_LIBRARY_PATH");
            String newLd = nativeLib + ":" + usrLib + (currentLd != null ? ":" + currentLd : "");
            Os.setenv("LD_LIBRARY_PATH", newLd, true);

            Os.setenv("LD_PRELOAD", nativeLib + "/libpython3.14.so:liblog.so", true);

            AppLog.i("PythonRunner", "env injected");
        } catch (Exception e) {
            AppLog.e("PythonRunner", "env inject failed", e);
        }
    }

    public static void stopNativeScript(String scriptId) {
        running.set(false);
        // 原生中断方法可能没有注册到当前类加载器拿到的 PythonRunner 上
        // （脚本进程里同一个类可能由插件类加载器再加载一份）。这里必须吞掉
        // UnsatisfiedLinkError：否则 onDeactivate 的 Binder 事务会整体失败，
        // 脚本池认为这个槽位还在跑，每跑完一个脚本就泄漏一个槽位，
        // 攒满 5 个之后所有脚本任务（含触发器、UI 脚本）全部卡住。
        try {
            stopPythonNativeExecution(scriptId);
        } catch (UnsatisfiedLinkError e) {
            AppLog.w("PythonRunner", "stopPythonNativeExecution 未注册，跳过中断: " + scriptId);
        }
        AppLog.e("PythonRunner", "stopNativeScript: " + scriptId);
    }

    public static void clearScriptObjects(String scriptId) {
        if (scriptId == null || scriptId.trim().isEmpty() || !initialized) {
            return;
        }
        try {
            clearNativeScriptObjects(scriptId);
        } catch (UnsatisfiedLinkError e) {
            AppLog.w("PythonRunner", "clearNativeScriptObjects 未注册，跳过清理: " + scriptId);
        }
    }

    private static native void stopPythonNativeExecution(String scriptId);

    private static native void clearNativeScriptObjects(String scriptId);

    private static native void redirectStdioToLogcat();

    private static native void initClassLoader(Context context);

    private static native void initBridge();

    private static native void initEnvironment();

    private static native void verifyAndroidRuntime(Context context);

    private static native int runPython(String home, String[] args, Context context);

    private static native void cleanupNative();
}
