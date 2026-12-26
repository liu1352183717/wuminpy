package com.wumin.host.core.util;

import java.util.concurrent.TimeUnit;

/**
 * Process 带超时等待 / isAlive / destroyForcibly 的统一封装（minSdk 26 起均可直接调用）。
 */
public final class ProcessCompat {

    private ProcessCompat() {
    }

    /** 等待进程退出；返回 true 表示在超时内退出。 */
    public static boolean waitFor(Process process, long timeoutMs) {
        try {
            return process.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    public static boolean isAlive(Process process) {
        return process.isAlive();
    }

    public static void destroyForcibly(Process process) {
        process.destroyForcibly();
    }
}
