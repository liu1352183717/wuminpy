package com.wumin.wuminpy.keepalive;

/**
 * MCP 守护的纯逻辑状态机（不依赖 Android，便于单元测试）。
 *
 * <p>状态只有两个：NORMAL 与 RECOVERING。进入 RECOVERING 时固定
 * {@code recoveryDeadline = now + grace}，恢复期间探测失败只增长失败计数，
 * 不会再次触发恢复或刷新截止时间；直到宽限期到期才升级：
 * 仅当主进程 pid 与恢复开始时记录的目标 pid 相同，才结束该进程；
 * 若 pid 已变化或进程已消失，则只结束本轮并等待冷却，绝不误杀新进程。</p>
 */
final class McpWatchdogState {

    enum Action { NONE, START_RECOVERY, ESCALATE_KILL }

    static final class Decision {
        final Action action;
        final int targetPid;
        final String reason;

        Decision(Action action, int targetPid, String reason) {
            this.action = action;
            this.targetPid = targetPid;
            this.reason = reason == null ? "" : reason;
        }

        static Decision none() {
            return new Decision(Action.NONE, 0, "");
        }
    }

    private final int failThreshold;
    private final long recoveryCooldownMs;
    private final long recoveryGraceMs;

    int failCount;
    int recoveries;
    int kills;
    long lastOkAt;
    long lastRecoveryAt;
    long lastKillAt;
    long recoveryDeadline;
    int recoveryTargetPid;
    boolean recovering;
    long cooldownUntil;
    String lastRecoveryReason = "";

    McpWatchdogState(int failThreshold, long recoveryCooldownMs, long recoveryGraceMs) {
        this.failThreshold = Math.max(1, failThreshold);
        this.recoveryCooldownMs = Math.max(0L, recoveryCooldownMs);
        this.recoveryGraceMs = Math.max(1L, recoveryGraceMs);
    }

    Decision onProbe(long now, boolean healthy, int mainPid) {
        if (healthy) {
            failCount = 0;
            lastOkAt = now;
            recovering = false;
            recoveryDeadline = 0L;
            recoveryTargetPid = 0;
            lastRecoveryReason = "";
            return Decision.none();
        }
        failCount++;
        if (recovering) {
            if (now < recoveryDeadline) return Decision.none();
            return onRecoveryTimeout(now, mainPid);
        }
        if (failCount >= failThreshold && now >= cooldownUntil) {
            return beginRecovery(now, mainPid);
        }
        return Decision.none();
    }

    private Decision beginRecovery(long now, int mainPid) {
        recoveries++;
        lastRecoveryAt = now;
        recovering = true;
        recoveryTargetPid = mainPid;
        recoveryDeadline = now + recoveryGraceMs;
        lastRecoveryReason = "MCP 健康检查连续 " + failCount + " 次失败，"
                + (mainPid > 0 ? "主进程存活 pid=" + mainPid : "主进程不存在")
                + "，拉起 MCP 主流程";
        return new Decision(Action.START_RECOVERY, mainPid, lastRecoveryReason);
    }

    /**
     * 恢复动作本身未能发出（例如系统禁止后台启动前台服务）：
     * 结束本轮恢复并进入冷却，不升级为结束主进程。
     */
    void recoveryLaunchFailed(long now, String error) {
        if (!recovering) return;
        recovering = false;
        recoveryDeadline = 0L;
        recoveryTargetPid = 0;
        cooldownUntil = now + recoveryCooldownMs;
        lastRecoveryReason = "拉起 MCP 主流程失败，跳过进程升级并等待冷却: "
                + (error == null ? "" : error);
    }

    private Decision onRecoveryTimeout(long now, int mainPid) {
        int previousTarget = recoveryTargetPid;
        recovering = false;
        recoveryDeadline = 0L;
        recoveryTargetPid = 0;
        cooldownUntil = now + recoveryCooldownMs;
        if (mainPid > 0 && mainPid == previousTarget) {
            kills++;
            lastKillAt = now;
            lastRecoveryReason = "恢复宽限期（" + recoveryGraceMs + "ms）内 MCP 仍未恢复，"
                    + "已确认主进程仍为 pid=" + mainPid + "，强制结束该进程";
            return new Decision(Action.ESCALATE_KILL, mainPid, lastRecoveryReason);
        }
        lastRecoveryReason = "恢复宽限期结束但主进程身份已变化（原 pid=" + previousTarget
                + "，当前 pid=" + mainPid + "），不升级结束，等待下一轮恢复";
        return new Decision(Action.NONE, 0, lastRecoveryReason);
    }
}
