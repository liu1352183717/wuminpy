package com.wumin.wuminpy.keepalive;

import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;

import com.wumin.logger.AppLog;

import android.app.job.JobParameters;
import android.app.job.JobService;

/**
 * 周期守护 / 一次性恢复 Job 的统一执行端。
 *
 * <p>onStartJob 只做很短的工作，放到单线程 executor 中尝试重新拉起前台服务，
 * 无论成功失败都在 finally 中 jobFinished，避免占用 JobScheduler 配额。</p>
 */
public class KeepAliveGuardJobService extends JobService {
    private static final String TAG = "KeepAliveGuardJob";
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    @Override
    public boolean onStartJob(JobParameters params) {
        final int jobId = params.getJobId();
        AppLog.d(TAG, "onStartJob id=" + jobId);
        try {
            executor.execute(() -> {
                try {
                    boolean started = KeepAliveGuard.tryWakeOwner(getApplicationContext());
                    AppLog.i(TAG, "守护 Job id=" + jobId + " 拉起结果=" + started);
                    try {
                        if (com.wumin.automation.tool.AgentServer.isEnabled(getApplicationContext())) {
                            McpWatchdogService.start(getApplicationContext());
                        }
                    } catch (Throwable ignored) {
                    }
                    if (jobId == KeepAliveGuard.JOB_ID_RECOVERY) {
                        // 恢复 Job 执行时顺便确认周期守护还在，防止覆盖安装/清任务后只剩单次任务。
                        KeepAliveGuard.ensurePeriodic(getApplicationContext());
                    }
                } catch (Throwable t) {
                    AppLog.w(TAG, "守护 Job 执行异常 id=" + jobId, t);
                } finally {
                    jobFinished(params, false);
                }
            });
            return true;
        } catch (RejectedExecutionException e) {
            AppLog.w(TAG, "守护 Job executor 已关闭", e);
            return false;
        }
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        AppLog.i(TAG, "onStopJob id=" + params.getJobId() + "，保活默认常开，请求重试");
        return true;
    }

    @Override
    public void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }
}
