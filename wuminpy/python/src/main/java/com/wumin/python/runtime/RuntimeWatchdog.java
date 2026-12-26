package com.wumin.python.runtime;

import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;

/**
 * 运行时看门狗：独立 HandlerThread 上跑所有超时/延迟动作，
 * 不占用主线程，也避免主线程卡顿时误判超时。
 */
final class RuntimeWatchdog {
    private final HandlerThread mThread;
    private final Handler mHandler;

    RuntimeWatchdog(String name) {
        mThread = new HandlerThread(name);
        mThread.start();
        mHandler = new Handler(mThread.getLooper());
    }

    android.os.Looper looper() { return mThread.getLooper(); }

    void post(Runnable r) {
        mHandler.post(r);
    }

    void postDelayed(Runnable r, long delayMs) {
        mHandler.postDelayed(r, delayMs);
    }

    /** 排队、启动和停止各阶段共用一个任务计时器。进程退出检查独立于任务。 */
    void schedule(TaskRecord task, Runnable action, long delayMs) {
        cancel(task);
        mHandler.postAtTime(action, task, SystemClock.uptimeMillis() + delayMs);
    }

    void cancel(TaskRecord task) {
        mHandler.removeCallbacksAndMessages(task);
    }

    void shutdown() {
        mThread.quitSafely();
    }
}
