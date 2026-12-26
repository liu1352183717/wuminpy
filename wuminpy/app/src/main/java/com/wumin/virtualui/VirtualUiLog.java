package com.wumin.virtualui;

import com.wumin.logger.AppLog;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 虚拟屏调试的进程内日志环（同时写 logcat，tag=VirtualUi）。 */
final class VirtualUiLog {

    private static final String TAG = "VirtualUi";
    private static final int MAX = 300;
    private static final ArrayDeque<String> RING = new ArrayDeque<>();
    private static final SimpleDateFormat TIME = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);

    private VirtualUiLog() {
    }

    static synchronized void record(String message) {
        String line = TIME.format(new Date()) + " " + message;
        while (RING.size() >= MAX) {
            RING.pollFirst();
        }
        RING.addLast(line);
        AppLog.i(TAG, message);
    }

    static synchronized void warn(String message) {
        String line = TIME.format(new Date()) + " W " + message;
        while (RING.size() >= MAX) {
            RING.pollFirst();
        }
        RING.addLast(line);
        AppLog.w(TAG, message);
    }

    static synchronized void error(String message, Throwable t) {
        String line = TIME.format(new Date()) + " E " + message + (t == null ? "" : ": " + t);
        while (RING.size() >= MAX) {
            RING.pollFirst();
        }
        RING.addLast(line);
        if (t == null) {
            AppLog.e(TAG, message);
        } else {
            AppLog.e(TAG, message, t);
        }
    }

    static synchronized List<String> recent(int count) {
        List<String> all = new ArrayList<>(RING);
        if (count <= 0 || count >= all.size()) {
            return all;
        }
        return new ArrayList<>(all.subList(all.size() - count, all.size()));
    }
}
