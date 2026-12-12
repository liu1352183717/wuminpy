package com.wumin.scriptapp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 崩溃捕获 + native 崩溃检测。
 * - Java 异常 → 写入 crash.log
 * - Native 崩溃 → 通过运行标记检测（启动时创建标记，正常退出删除）
 */
public class CrashHandler implements Thread.UncaughtExceptionHandler {

    private static final String TAG = "CrashHandler";
    private static final String LOG_NAME = "crash.log";
    private static final String RUNNING_MARKER = ".running";

    private final Thread.UncaughtExceptionHandler original;
    private final Context context;

    private CrashHandler(Context context) {
        this.original = Thread.getDefaultUncaughtExceptionHandler();
        this.context = context.getApplicationContext();
    }

    public static void install(Context context) {
        Thread.setDefaultUncaughtExceptionHandler(new CrashHandler(context));
    }

    // ─── 运行标记（检测 native 崩溃） ───

    /** 标记"正在运行"——App 启动时调用 */
    public static void markRunning(Context context) {
        try {
            File marker = new File(context.getFilesDir().getParent(), RUNNING_MARKER);
            if (!marker.exists()) marker.createNewFile();
        } catch (Exception ignored) {}
    }

    /** 标记"正常退出"——App 关闭时调用 */
    public static void markCleanExit(Context context) {
        try {
            File marker = new File(context.getFilesDir().getParent(), RUNNING_MARKER);
            if (marker.exists()) marker.delete();
        } catch (Exception ignored) {}
    }

    /** 检测上次是否崩溃（标记文件还存在 = 上次没有正常退出） */
    public static boolean wasCrashed(Context context) {
        return new File(context.getFilesDir().getParent(), RUNNING_MARKER).exists();
    }

    // ─── 崩溃日志 ───

    public static boolean hasCrashLog(Context context) {
        return getLogFile(context).exists() && getLogFile(context).length() > 0;
    }

    public static File getLogFile(Context context) {
        return new File(context.getFilesDir().getParent(), LOG_NAME);
    }

    // ─── Java 异常捕获 ───

    @Override
    public void uncaughtException(Thread thread, Throwable ex) {
        try {
            StringWriter sw = new StringWriter();
            PrintWriter pw = new PrintWriter(sw);
            pw.println("========== Java Crash ==========");
            pw.println("Time: " + new SimpleDateFormat(
                    "yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()));
            pw.println("Thread: " + thread.getName());
            ex.printStackTrace(pw);
            pw.println();
            pw.flush();

            File logFile = getLogFile(context);
            try (FileWriter fw = new FileWriter(logFile, true)) {
                fw.write(sw.toString());
            }

            Log.e(TAG, sw.toString());
        } catch (Exception fallback) {
            Log.e(TAG, "crash save failed", fallback);
        }

        // 删除运行标记
        markCleanExit(context);

        try { Thread.sleep(1000); } catch (Exception ignored) {}

        if (original != null) {
            original.uncaughtException(thread, ex);
        } else {
            System.exit(1);
        }
    }
}
