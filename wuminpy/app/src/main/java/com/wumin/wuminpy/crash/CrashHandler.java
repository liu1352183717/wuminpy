package com.wumin.wuminpy.crash;

import android.app.Application;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Build;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.Locale;

/**
 * 全局崩溃捕获。见 docs/archive/effect-system-plan.md 与「崩溃日志」页（CrashLogActivity）。
 *
 * <p>唯一职责：把一次未捕获异常落盘成一个文件，然后交给系统默认处理器结束进程。
 * 文件写在 {@code files/logs/crashes/crash_yyyyMMdd_HHmmss_SSS.txt}，
 * 与 {@code com.wumin.logger.LogService} 用同一个目录、同一套行格式
 * （{@code === CRASH @ ... ===} / {@code Message:} / {@code Process:} / {@code Stack:}），
 * 这样 {@code LogManager.reloadCrashLogs()} 只有一条解析路径。</p>
 *
 * <p>这里有两条硬约束：</p>
 * <ol>
 *   <li>本方法在进程快要被回收时执行，任何一行抛异常都会让我们丢掉整份崩溃信息，
 *       所以整段 try/catch 包住，且默认处理器一定放在 finally 里调用。</li>
 *   <li>不能重复落盘：不要在这里再调 {@code LogManager.addCrash()}，
 *       否则同一个崩溃会同时由服务和本类各写一份，崩溃日志页就会出现两条一样的记录。</li>
 * </ol>
 */
public class CrashHandler implements Thread.UncaughtExceptionHandler {

    private static final String TAG = "CrashHandler";

    /** 与 LogService 的 crashDir 保持一致：files/logs/crashes */
    private static final String CRASH_DIR = "logs/crashes";
    /** 最多保留份数，超出删最旧的。和 LogService.MAX_CRASH_FILES 对齐。 */
    private static final int MAX_CRASH_FILES = 20;
    private static final String SEPARATOR = "========================================";

    private final Context context;
    private final Thread.UncaughtExceptionHandler defaultHandler;

    public CrashHandler(Context context) {
        this.context = context.getApplicationContext();
        // 保存系统默认的异常处理器
        this.defaultHandler = Thread.getDefaultUncaughtExceptionHandler();
    }

    @Override
    public void uncaughtException(Thread thread, Throwable ex) {
        try {
            saveCrashLog(thread, ex);
        } catch (Throwable saveFailure) {
            // 捕获器自己失败也必须让进程正常死掉，否则应用会挂在那里不动
            Log.e(TAG, "保存崩溃日志失败", saveFailure);
        } finally {
            if (defaultHandler != null) {
                defaultHandler.uncaughtException(thread, ex);
            } else {
                android.os.Process.killProcess(android.os.Process.myPid());
                System.exit(1);
            }
        }
    }

    /**
     * 将崩溃信息写入 files/logs/crashes/crash_yyyyMMdd_HHmmss_SSS.txt。
     * 任何一步失败都只记一条 Logcat，绝不向调用方抛。
     */
    private void saveCrashLog(Thread thread, Throwable ex) {
        String crashContent = buildCrashContent(thread, ex);

        File crashDir = new File(context.getFilesDir(), CRASH_DIR);
        if (!crashDir.exists() && !crashDir.mkdirs()) {
            Log.e(TAG, "无法创建崩溃目录: " + crashDir.getAbsolutePath());
            return;
        }
        pruneOldCrashes(crashDir);

        SimpleDateFormat nameFormat = new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.getDefault());
        File crashFile = new File(crashDir, "crash_" + nameFormat.format(new Date()) + ".txt");

        // 显式 UTF-8：设备型号、异常消息里都可能出现中文
        try (Writer writer = new OutputStreamWriter(
                new FileOutputStream(crashFile), StandardCharsets.UTF_8)) {
            writer.write(crashContent);
            writer.flush();
            Log.i(TAG, "崩溃日志已保存: " + crashFile.getAbsolutePath());
        } catch (IOException e) {
            Log.e(TAG, "写入崩溃日志失败: " + crashFile.getAbsolutePath(), e);
        }
    }

    /**
     * 组装文件内容。行首字段（Message / Process / Stack）是 LogManager 的解析契约，
     * 改名会让崩溃日志页的标题变成整段文本，不要动。
     */
    private String buildCrashContent(Thread thread, Throwable ex) {
        StringWriter sw = new StringWriter();
        PrintWriter pw = new PrintWriter(sw);
        ex.printStackTrace(pw);
        pw.flush();
        String stackTrace = sw.toString();

        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault());

        StringBuilder sb = new StringBuilder(4096);
        sb.append("=== CRASH @ ").append(format.format(new Date())).append(" ===\n");
        sb.append("Message: ").append(ex.toString()).append('\n');
        sb.append("Process: ").append(currentProcessName()).append('\n');
        sb.append("Thread: ").append(thread != null ? thread.getName() : "unknown").append('\n');
        sb.append("Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n');
        sb.append("Android: ").append(Build.VERSION.RELEASE)
                .append(" (API ").append(Build.VERSION.SDK_INT).append(")\n");
        sb.append("Version: ").append(getAppVersion()).append('\n');
        sb.append("Stack:\n").append(stackTrace).append('\n');
        sb.append(SEPARATOR).append("\n\n");

        return sb.toString();
    }

    /** 超过上限时删最旧的，避免崩溃日志无限堆积占满数据目录 */
    private void pruneOldCrashes(File crashDir) {
        File[] existing = crashDir.listFiles((d, n) -> n.startsWith("crash_") && n.endsWith(".txt"));
        if (existing == null || existing.length < MAX_CRASH_FILES) return;
        Arrays.sort(existing, Comparator.comparingLong(File::lastModified));
        int removeCount = existing.length - MAX_CRASH_FILES + 1;
        for (int i = 0; i < removeCount && i < existing.length; i++) {
            if (!existing[i].delete()) {
                Log.w(TAG, "删除旧崩溃日志失败: " + existing[i].getName());
            }
        }
    }

    /** 多进程应用里要能看出是哪个进程崩的（主进程 / :script / :remote） */
    private String currentProcessName() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            try {
                String name = Application.getProcessName();
                if (name != null && !name.isEmpty()) return name;
            } catch (Throwable ignored) {
                // 退化到包名
            }
        }
        return context.getPackageName();
    }

    /** 获取应用版本号 */
    private String getAppVersion() {
        try {
            PackageInfo packageInfo = context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0);
            return packageInfo.versionName + " (" + packageInfo.versionCode + ")";
        } catch (PackageManager.NameNotFoundException e) {
            return "未知";
        }
    }
}
