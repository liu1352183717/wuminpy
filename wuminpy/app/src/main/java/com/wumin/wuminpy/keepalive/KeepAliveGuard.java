package com.wumin.wuminpy.keepalive;

import com.wumin.core.ServiceNotificationCenter;
import com.wumin.logger.AppLog;
import com.wumin.service.ForegroundService;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;

/**
 * 系统合规的 JobScheduler 保活兜底。
 *
 * <p>这里是 WuminPy 自己的轻量实现，思路参考 xuningjack/ServiceKeep：
 * 一个持久化的 15 分钟周期守护 Job + 一个去重的一次性恢复 Job。
 * 只应对普通系统回收/超时；系统「强行停止」会取消全部 Job，本类不能绕过。</p>
 */
public final class KeepAliveGuard {
    private static final String TAG = "KeepAliveGuard";

    /** 与通知 id 0x5757 区分，避免和其他模块的 jobId 冲突。 */
    public static final int JOB_ID_PERIODIC = 0x575701;
    public static final int JOB_ID_RECOVERY = 0x575702;

    /** API 24+ 周期任务最小间隔为 15 分钟。 */
    private static final long PERIODIC_INTERVAL_MS = 15L * 60L * 1000L;
    private static final long MIN_RECOVERY_DELAY_MS = 5_000L;
    private static final long RECOVERY_BACKOFF_MS = 60_000L;

    private KeepAliveGuard() {
    }

    /** 幂等挂载周期守护；已有待执行 Job 时不重复 schedule。 */
    public static boolean ensurePeriodic(Context context) {
        if (context == null) return false;
        Context app = context.getApplicationContext();
        JobScheduler scheduler = app.getSystemService(JobScheduler.class);
        if (scheduler == null) return false;
        try {
            if (scheduler.getPendingJob(JOB_ID_PERIODIC) != null) return true;
            JobInfo job = new JobInfo.Builder(JOB_ID_PERIODIC, component(app))
                    .setPeriodic(PERIODIC_INTERVAL_MS)
                    .setPersisted(true)
                    .build();
            boolean ok = scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS;
            AppLog.i(TAG, "周期守护 Job 挂载" + (ok ? "成功" : "失败"));
            return ok;
        } catch (Throwable t) {
            AppLog.w(TAG, "周期守护 Job 挂载异常", t);
            return false;
        }
    }

    /**
     * 挂一个去重的一次性恢复 Job。用于超时、最近任务移除等需要尽快再核对的场景。
     * 已有恢复 Job 待执行时不重复调度；系统强停后 Job 会被取消且不会再执行。
     */
    public static boolean scheduleRecovery(Context context, long delayMillis) {
        if (context == null) return false;
        Context app = context.getApplicationContext();
        JobScheduler scheduler = app.getSystemService(JobScheduler.class);
        if (scheduler == null) return false;
        try {
            if (scheduler.getPendingJob(JOB_ID_RECOVERY) != null) return true;
            JobInfo job = new JobInfo.Builder(JOB_ID_RECOVERY, component(app))
                    .setMinimumLatency(Math.max(MIN_RECOVERY_DELAY_MS, delayMillis))
                    .setPersisted(true)
                    .setBackoffCriteria(RECOVERY_BACKOFF_MS, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                    .build();
            boolean ok = scheduler.schedule(job) == JobScheduler.RESULT_SUCCESS;
            AppLog.i(TAG, "一次性恢复 Job 调度" + (ok ? "成功" : "失败") + "，延迟=" + delayMillis + "ms");
            return ok;
        } catch (Throwable t) {
            AppLog.w(TAG, "一次性恢复 Job 调度异常", t);
            return false;
        }
    }

    /**
     * 由 JobService 的执行线程调用：尽力把聚合前台服务拉回。
     * Android 12+ 后台启动受限，或 MIUI 自启动策略拒绝时，只记录失败并安静返回。
     */
    public static boolean tryWakeOwner(Context context) {
        if (context == null) return false;
        if (ServiceNotificationCenter.isOwnerAlive()) return true;
        try {
            ForegroundService.start(context.getApplicationContext());
            return true;
        } catch (RuntimeException e) {
            AppLog.w(TAG, "Job 拉回前台服务被系统拒绝，保留周期重试", e);
            return false;
        }
    }

    private static ComponentName component(Context app) {
        return new ComponentName(app.getPackageName(), KeepAliveGuardJobService.class.getName());
    }
}
