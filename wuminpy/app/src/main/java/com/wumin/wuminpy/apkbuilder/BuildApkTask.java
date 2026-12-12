package com.wumin.wuminpy.apkbuilder;

import android.os.Handler;
import com.wumin.logger.AppLog;

/**
 * 后台任务模板：统一线程创建、异常日志与主线程回调。
 * 子类只负责后台工作与结果处理；Activity 不再重复写 new Thread + mainHandler.post。
 */
abstract class BuildApkTask<T> {
    private final String tag;
    private final Handler mainHandler;

    BuildApkTask(String tag, Handler mainHandler) {
        this.tag = tag;
        this.mainHandler = mainHandler;
    }

    final void execute() {
        new Thread(() -> {
            try {
                T result = runInBackground();
                mainHandler.post(() -> onSuccess(result));
            } catch (Exception e) {
                AppLog.e(tag, "background task failed", e);
                mainHandler.post(() -> onFailure(e));
            } finally {
                onBackgroundFinished();
                mainHandler.post(this::onFinally);
            }
        }, tag).start();
    }

    protected abstract T runInBackground() throws Exception;

    protected abstract void onSuccess(T result);

    protected void onFailure(Exception e) {
    }

    /** 在后台线程的 finally 中执行，用于清理后台状态。 */
    protected void onBackgroundFinished() {
    }

    /** 在主线程执行，无论成功失败都调用。 */
    protected void onFinally() {
    }
}
