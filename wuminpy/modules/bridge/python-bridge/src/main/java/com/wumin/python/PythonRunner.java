package com.wumin.python;

import java.io.*;
import java.util.Objects;

import com.wumin.core.AppConfig;
import com.wumin.core.AppContext;
import com.wumin.logger.AppLog;

import android.content.Context;
import android.system.Os;

public class PythonRunner {

    public static final String ACTION_STOP_SCRIPT = "com.wumin.STOP_SCRIPT";
    public static final String ACTION_SCRIPT_FINISHED = "com.wumin.SCRIPT_FINISHED";
    public static final String EXTRA_SCRIPT_ID = "script_id";
    public static final String EXTRA_ERROR = "error";
    /** 槽位归属令牌：每次分配/释放递增，用于忽略旧进程的迟到回调。 */
    public static final String EXTRA_RUN_GENERATION = "run_generation";
    /** 任务类型（user / mcp / ai / trigger / batch / session），只用于调度与诊断。 */
    public static final String EXTRA_TASK_TYPE = "task_type";
    private static Context appContext;
    private static volatile boolean initialized = false;
    private static boolean executing;
    private static boolean cleanupPending;

    /** Exposed for cross-process plugin communication via broadcasts. */
    public static Context getAppContext() {
        return appContext;
    }

    public enum Entry { FILE, MODULE, CODE }

    /** A UI task retains callbacks until Activity destruction. All other
     * tasks release them on return. argv contains only user arguments. */
    public static final class Request {
        private final String taskId;
        private final Entry kind;
        private final String entry;
        private final String[] arguments;
        private final boolean debug, ui;

        private Request(Entry kind, String entry, String id, boolean debug, boolean ui, String[] args) {
            this.kind = kind;
            this.entry = Objects.requireNonNull(entry);
            if (kind != Entry.CODE && entry.isEmpty()) throw new IllegalArgumentException("empty entry");
            if (id != null && !id.matches("[a-zA-Z0-9_.:-]{1,127}"))
                throw new IllegalArgumentException("invalid script task ID");
            this.taskId = id;
            this.debug = debug;
            this.ui = ui;
            this.arguments = args.clone();
            for (String arg : arguments) Objects.requireNonNull(arg, "null script argument");
        }

        public static Request file(String path, String id, boolean debug, String... args) {
            return new Request(Entry.FILE, path, id, debug, false, args);
        }

        public static Request ui(String path, String id, boolean debug, String... args) {
            return new Request(Entry.FILE, path, Objects.requireNonNull(id), debug, true, args);
        }

        public static Request module(String name, String id, boolean debug, String... args) {
            return new Request(Entry.MODULE, name, id, debug, false, args);
        }

        public static Request code(String code, String... args) {
            return new Request(Entry.CODE, code, null, false, false, args);
        }
    }

    public static final class Result {
        public final int exitCode;
        public final String stage;
        public final String detail;

        // JNI constructor. Only a bounded diagnostic travels through Binder.
        private Result(int exitCode, String stage, String detail) {
            this.exitCode = exitCode;
            this.stage = stage;
            this.detail = detail;
        }

        public boolean succeeded() { return exitCode == 0; }

        public String error() {
            return succeeded() ? null : "Python " + stage + " (exit " + exitCode + ") " + detail;
        }
    }

    private static synchronized void enter() {
        if (executing) throw new IllegalStateException("Python execution already active in this process");
        executing = true;
    }

    private static synchronized void leave() {
        executing = false;
        if (cleanupPending) cleanup();
    }

    private static void prepare(Context context, boolean warmup) {
        ensureInitialized(context);
        prepareInterpreter(context, new File(context.getFilesDir(), "usr").getAbsolutePath(), warmup);
    }

    public static Result execute(Context context, Request request) {
        Objects.requireNonNull(request);
        enter();
        try {
            prepare(context, false);
            return executeNative(context, request.taskId, request.kind.name(), request.entry,
                    request.arguments, AppConfig.getScriptDirPath(), request.debug, request.ui);
        } finally {
            leave();
        }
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

    public static synchronized void cleanup() {
        cleanupPending = executing;
        if (executing) return;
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

            // LD_PRELOAD 只影响子进程的 linker（当前进程早已启动），独立打包 APK 若未
            // 解压 native 库，该路径不存在，子进程会因 preload 失败而无法启动。
            String preloadLib = nativeLib + "/libpython3.14.so";
            if (new File(preloadLib).exists()) {
                Os.setenv("LD_PRELOAD", preloadLib + ":liblog.so", true);
            }

            AppLog.i("PythonRunner", "env injected");
        } catch (Exception e) {
            AppLog.e("PythonRunner", "env inject failed", e);
        }
    }

    public static void stopNativeScript(String scriptId) {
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

    static native int[] resourceCounts(String taskId, boolean finished);

    private static native void clearNativeScriptObjects(String scriptId);

    private static native void redirectStdioToLogcat();

    private static native void initClassLoader(Context context);

    private static native void initBridge();

    private static native void initEnvironment();

    private static native void verifyAndroidRuntime(Context context);

    // Only the dedicated UI warmup worker may initialize a VM before START.
    static void prepareUiInterpreter(Context context, boolean preloadModules) {
        enter();
        try {
            prepare(context, preloadModules);
        } finally {
            leave();
        }
    }

    private static native void prepareInterpreter(Context context, String home, boolean warmup);
    private static native Result executeNative(Context context, String taskId, String kind,
            String entry, String[] arguments, String externalDir, boolean debug, boolean retain);

    private static native void cleanupNative();
}
