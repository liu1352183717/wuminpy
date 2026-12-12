package com.wumin.automation;

import android.content.Context;
import com.wumin.logger.AppLog;

import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 无障碍/IPC 生命周期日志：写到 App 外部私有目录，便于没有 adb 时排查
 * 「设置里开着但服务未连接」这类问题。
 */
public final class AutoLog {

    private static final String TAG = "WuminAuto";
    private static final String FILE_NAME = "auto_service.log";
    private static final long MAX_BYTES = 200 * 1024;

    private static volatile Context appContext;

    private AutoLog() {}

    public static void init(Context context) {
        if (context != null) {
            appContext = context.getApplicationContext();
        }
    }

    public static void log(String message) {
        AppLog.i(TAG, message);
        Context ctx = appContext;
        if (ctx == null) return;
        try {
            File dir = ctx.getExternalFilesDir(null);
            if (dir == null) return;
            File file = new File(dir, FILE_NAME);
            if (file.length() > MAX_BYTES) {
                File old = new File(dir, FILE_NAME + ".1");
                if (old.exists()) old.delete();
                file.renameTo(old);
            }
            String line = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
                    .format(new Date()) + " " + message + "\n";
            FileWriter writer = new FileWriter(file, true);
            writer.write(line);
            writer.close();
        } catch (Exception ignored) {
        }
    }

    public static String path(Context context) {
        File dir = context.getExternalFilesDir(null);
        return dir == null ? "" : new File(dir, FILE_NAME).getAbsolutePath();
    }
}
