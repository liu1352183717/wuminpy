package com.wumin.logger;

import android.util.Log;

/**
 * 应用内运行日志的统一入口。
 *
 * <p>Android 4.1 起 READ_LOGS 是 signature 权限，普通应用读不到 logcat，
 * 所以"把 logcat 接进日志页"走不通。这里改成在打日志的那一刻同时写两份：
 * Logcat（开发用）+ LogManager（日志页「系统」分类，给用户看）。</p>
 *
 * <p>只接收一部分：默认只收 WARN 及以上，避免高频 debug 日志把日志页刷满、
 * 把真正有用的信息挤掉；每秒超过 {@link #MAX_PER_SECOND} 条开始丢弃，
 * 单条超长截断。</p>
 */
public final class AppLog {

    /** 默认只收 warn 及以上；需要调试时调 {@link #setMinLevel(int)}。 */
    private static volatile int minLevel = Log.WARN;

    // 复用 android.util.Log 的级别常量，替换调用点时不需要改这些引用
    public static final int VERBOSE = Log.VERBOSE;
    public static final int DEBUG = Log.DEBUG;
    public static final int INFO = Log.INFO;
    public static final int WARN = Log.WARN;
    public static final int ERROR = Log.ERROR;
    public static final int ASSERT = Log.ASSERT;

    private static final int MAX_PER_SECOND = 20;
    private static final int MAX_TEXT = 400;

    private static long windowStart;
    private static int windowCount;
    private static int dropped;

    private AppLog() {
    }

    public static void setMinLevel(int level) {
        minLevel = level;
    }

    public static int v(String tag, String msg) {
        Log.v(tag, msg);
        feed(Log.VERBOSE, tag, msg);
        return 0;
    }

    public static int d(String tag, String msg) {
        Log.d(tag, msg);
        feed(Log.DEBUG, tag, msg);
        return 0;
    }

    public static int i(String tag, String msg) {
        Log.i(tag, msg);
        feed(Log.INFO, tag, msg);
        return 0;
    }

    public static int w(String tag, String msg) {
        Log.w(tag, msg);
        feed(Log.WARN, tag, msg);
        return 0;
    }

    public static int w(String tag, String msg, Throwable tr) {
        Log.w(tag, msg, tr);
        feed(Log.WARN, tag, msg);
        return 0;
    }

    public static int e(String tag, String msg) {
        Log.e(tag, msg);
        feed(Log.ERROR, tag, msg);
        return 0;
    }

    public static int e(String tag, String msg, Throwable tr) {
        Log.e(tag, msg, tr);
        feed(Log.ERROR, tag, msg);
        return 0;
    }


    /** 与 {@link Log#getStackTraceString} 对齐，替换时不需要改动调用方。 */
    public static String getStackTraceString(Throwable tr) {
        return Log.getStackTraceString(tr);
    }

    public static boolean isLoggable(String tag, int level) {
        return Log.isLoggable(tag, level);
    }

    public static int println(int priority, String tag, String msg) {
        return Log.println(priority, tag, msg);
    }

    public static int wtf(String tag, String msg, Throwable tr) {
        Log.wtf(tag, msg, tr);
        feed(Log.ASSERT, tag, msg);
        return 0;
    }

    public static int wtf(String tag, String msg) {
        Log.wtf(tag, msg);
        feed(Log.ASSERT, tag, msg);
        return 0;
    }

    private static void feed(int level, String tag, String msg) {
        if (level < minLevel) return;
        if (!allowNow()) return;
        try {
            String text = msg == null ? "null" : msg;
            if (text.length() > MAX_TEXT) text = text.substring(0, MAX_TEXT) + "…";
            LogManager.getInstance().addLog(
                    "[" + tag + "] " + text, level >= Log.ERROR, LogSource.SYSTEM);
        } catch (Throwable ignored) {
            // 日志系统自身异常绝不能影响业务
        }
    }

    private static boolean allowNow() {
        long now = System.currentTimeMillis();
        if (now - windowStart >= 1000) {
            windowStart = now;
            windowCount = 0;
            dropped = 0;
        }
        if (++windowCount > MAX_PER_SECOND) {
            dropped++;
            return false;
        }
        return true;
    }
}
