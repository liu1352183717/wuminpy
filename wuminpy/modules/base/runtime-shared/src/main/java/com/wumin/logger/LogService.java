package com.wumin.logger;

import android.app.Service;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Message;
import android.os.Messenger;

import java.io.*;
import java.util.Arrays;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class LogService extends Service {
    public static final int MSG_ADD_LOG = 1;

    private final Messenger mMessenger = new Messenger(new Handler(msg -> {
        if (msg.what == MSG_ADD_LOG) {
            Bundle data = msg.getData();
            data.setClassLoader(LogEntry.class.getClassLoader());
            LogEntry entry = data.getParcelable("entry");
            if (entry != null) {
                handleIncomingLog(entry);
            }
            return true;
        }
        return false;
    }));

    private File logDir;
    private File crashDir;
    private static final int MAX_FILE_SIZE = 512 * 1024;  // 512KB
    private static final int MAX_LOG_FILES = 5;
    private static final int MAX_CRASH_FILES = 20;

    private void handleIncomingLog(LogEntry entry) {
        LogManager.getInstance().receiveLogInternal(entry);

        com.wumin.core.util.ThreadPools.IO.execute(() -> {
            if (entry.isCrash()) {
                writeCrashLog(entry);
            }
            writeMainLog(entry);
            writeCategoryLog(entry);
        });
    }

    /** 写入主日志文件，支持轮转 */
    private void writeMainLog(LogEntry entry) {
        synchronized (LogService.class) {
            try {
                File logFile = getOrCreateLogFile(logDir, "app_logs.txt", MAX_FILE_SIZE, MAX_LOG_FILES);
                appendLine(logFile, entry);
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
    }

    /** 写入分类日志文件（普通脚本 / AI脚本 / 插件进程各自独立） */
    private void writeCategoryLog(LogEntry entry) {
        String fileName = getCategoryFileName(entry.getSource());
        if (fileName == null) return;  // SYSTEM/NATIVE/CRASH 不单独写
        synchronized (LogService.class) {
            try {
                File logFile = getOrCreateLogFile(logDir, fileName, MAX_FILE_SIZE, MAX_LOG_FILES);
                appendLine(logFile, entry);
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
    }

    /** 根据 LogSource 返回对应的日志文件名，非分类来源返回 null */
    private String getCategoryFileName(LogSource source) {
        switch (source) {
            case SCRIPT: return "script_logs.txt";
            case AI_AGENT: return "ai_logs.txt";
            case PLUGIN: return "plugin_logs.txt";
            case SYSTEM:
            case NATIVE: return "system_logs.txt";
            default: return null;
        }
    }

    /** 写入崩溃日志（独立目录，每个崩溃单独一个文件） */
    private void writeCrashLog(LogEntry entry) {
        synchronized (LogService.class) {
            try {
                if (!crashDir.exists()) crashDir.mkdirs();

                // 增加备份版本号防止冲突
                int maxBackup = MAX_CRASH_FILES;

                // 清理旧崩溃日志
                File[] existing = crashDir.listFiles((d, n) -> n.startsWith("crash_") && n.endsWith(".txt"));
                if (existing != null && existing.length >= maxBackup) {
                    Arrays.sort(existing, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
                    for (int i = 0; i < existing.length - maxBackup + 1 && i < existing.length; i++) {
                        existing[i].delete();
                    }
                }

                SimpleDateFormat sdf = new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.getDefault());
                File crashFile = new File(crashDir, "crash_" + sdf.format(new Date()) + ".txt");
                try (BufferedWriter writer = new BufferedWriter(new FileWriter(crashFile, true))) {
                    writer.write("=== CRASH @ " + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.getDefault()).format(new Date(entry.getTimestamp())) + " ===\n");
                    writer.write("Message: " + entry.getText() + "\n");
                    writer.write("Process: " + entry.getProcessName() + "\n");
                    if (entry.getCrashStack() != null) {
                        writer.write("Stack:\n" + entry.getCrashStack() + "\n");
                    }
                    writer.write("========================================\n\n");
                }
            } catch (IOException e) {
                e.printStackTrace();
            }
        }
    }

    /** 获取或创建日志文件，超过大小限制自动轮转 */
    private File getOrCreateLogFile(File dir, String baseName, int maxSize, int maxFiles) throws IOException {
        if (!dir.exists()) dir.mkdirs();

        File mainFile = new File(dir, baseName);
        if (mainFile.exists() && mainFile.length() >= maxSize) {
            // 轮转：app_logs.txt → app_logs.txt.1 → app_logs.txt.2 → ...
            for (int i = maxFiles - 1; i >= 1; i--) {
                File old = new File(dir, baseName + "." + i);
                File older = new File(dir, baseName + "." + (i + 1));
                if (older.exists()) older.delete();
                if (old.exists()) old.renameTo(older);
            }
            File backup = new File(dir, baseName + ".1");
            mainFile.renameTo(backup);
        }

        if (!mainFile.exists()) {
            mainFile.createNewFile();
        }
        return mainFile;
    }

    /** 追加一行到文件 */
    private void appendLine(File file, LogEntry entry) throws IOException {
        try (BufferedWriter writer = new BufferedWriter(new FileWriter(file, true))) {
            writer.write(entry.toFileLine());
            writer.newLine();
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        logDir = new File(getFilesDir(), "logs");
        crashDir = new File(logDir, "crashes");
        if (!logDir.exists()) logDir.mkdirs();
        if (!crashDir.exists()) crashDir.mkdirs();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return mMessenger.getBinder();
    }
}
