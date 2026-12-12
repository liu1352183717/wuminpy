package com.wumin.host.core.util;

import android.os.Build;

import java.util.concurrent.TimeUnit;

/**
 * Process 在 API 26 才提供的方法（带超时的 waitFor、isAlive、destroyForcibly）在 minSdk 24 下的兼容封装。
 * 24/25 上退化为阻塞等待 / exitValue 探测 / 普通 destroy。
 */
public final class ProcessCompat {

    private ProcessCompat() {
    }

    /** 等待进程退出；返回 true 表示在超时内退出。24/25 无超时重载，阻塞等待到退出。 */
    public static boolean waitFor(Process process, long timeoutMs) {
        if (Build.VERSION.SDK_INT >= 26) {
            try {
                return process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        // shortcut: API 24/25 没有带超时的 waitFor，只能阻塞到进程结束
        try {
            process.waitFor();
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    public static boolean isAlive(Process process) {
        if (Build.VERSION.SDK_INT >= 26) {
            return process.isAlive();
        }
        try {
            process.exitValue();
            return false;
        } catch (IllegalThreadStateException e) {
            return true;
        }
    }

    public static void destroyForcibly(Process process) {
        if (Build.VERSION.SDK_INT >= 26) {
            process.destroyForcibly();
        } else {
            process.destroy();
        }
    }
}