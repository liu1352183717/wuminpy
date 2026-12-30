package com.wumin.wuminpy.keepalive;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class McpWatchdogStateTest {

    private static final long GRACE = 12_000L;
    private static final long COOLDOWN = 8_000L;
    private static final int PID = 4242;

    private McpWatchdogState newState() {
        return new McpWatchdogState(3, COOLDOWN, GRACE);
    }

    @Test
    public void recoveryDeadlineIsNotRefreshedWhileRecovering() {
        McpWatchdogState state = newState();
        long deadline = -1L;
        int startRecoveries = 0;
        for (long now = 2_000L; now <= 16_000L; now += 2_000L) {
            McpWatchdogState.Decision d = state.onProbe(now, false, PID);
            if (d.action == McpWatchdogState.Action.START_RECOVERY) {
                startRecoveries++;
                deadline = state.recoveryDeadline;
                assertEquals(now + GRACE, deadline);
            } else if (deadline > 0 && now < deadline) {
                assertEquals(McpWatchdogState.Action.NONE, d.action);
                assertEquals(deadline, state.recoveryDeadline);
            }
        }
        assertEquals(1, startRecoveries);
        assertEquals(1, state.recoveries);
        assertEquals(0, state.kills);
        assertTrue(state.recovering);

        McpWatchdogState.Decision timeout = state.onProbe(18_000L, false, PID);
        assertEquals(McpWatchdogState.Action.ESCALATE_KILL, timeout.action);
        assertEquals(PID, timeout.targetPid);
        assertEquals(1, state.kills);
        assertFalse(state.recovering);
        assertEquals(0L, state.recoveryDeadline);
        assertEquals(18_000L + COOLDOWN, state.cooldownUntil);
    }

    @Test
    public void healthyProbeClearsRecoveryDeadline() {
        McpWatchdogState state = newState();
        state.onProbe(2_000L, false, PID);
        state.onProbe(4_000L, false, PID);
        assertEquals(McpWatchdogState.Action.START_RECOVERY,
                state.onProbe(6_000L, false, PID).action);
        assertTrue(state.recovering);

        McpWatchdogState.Decision ok = state.onProbe(8_000L, true, PID);
        assertEquals(McpWatchdogState.Action.NONE, ok.action);
        assertFalse(state.recovering);
        assertEquals(0, state.failCount);
        assertEquals(0L, state.recoveryDeadline);
        assertEquals(8_000L, state.lastOkAt);

        // 再次持续失败时重新走阈值判断，而不是立刻升级
        assertEquals(McpWatchdogState.Action.NONE, state.onProbe(10_000L, false, PID).action);
        assertEquals(McpWatchdogState.Action.NONE, state.onProbe(12_000L, false, PID).action);
        assertEquals(McpWatchdogState.Action.START_RECOVERY,
                state.onProbe(14_000L, false, PID).action);
        assertTrue(state.recovering);
        assertEquals(14_000L + GRACE, state.recoveryDeadline);
    }

    @Test
    public void changedProcessIdentityDoesNotEscalateKill() {
        McpWatchdogState state = newState();
        state.onProbe(2_000L, false, PID);
        state.onProbe(4_000L, false, PID);
        assertEquals(McpWatchdogState.Action.START_RECOVERY,
                state.onProbe(6_000L, false, PID).action);

        McpWatchdogState.Decision timeout = state.onProbe(18_000L, false, PID + 1);
        assertEquals(McpWatchdogState.Action.NONE, timeout.action);
        assertEquals(0, state.kills);
        assertFalse(state.recovering);
        assertEquals(0, state.recoveryTargetPid);
        assertEquals(18_000L + COOLDOWN, state.cooldownUntil);
        assertTrue(timeout.reason.contains("身份已变化"));

        // 冷却结束后针对新 pid 重新开始恢复
        long afterCooldown = 18_000L + COOLDOWN;
        assertEquals(McpWatchdogState.Action.START_RECOVERY,
                state.onProbe(afterCooldown, false, PID + 1).action);
        assertEquals(PID + 1, state.recoveryTargetPid);
        assertEquals(afterCooldown + GRACE, state.recoveryDeadline);
    }

    @Test
    public void missingProcessNeverGetsKilled() {
        McpWatchdogState state = newState();
        state.onProbe(2_000L, false, 0);
        state.onProbe(4_000L, false, 0);
        state.onProbe(6_000L, false, 0);
        McpWatchdogState.Decision timeout = state.onProbe(18_000L, false, 0);
        assertEquals(McpWatchdogState.Action.NONE, timeout.action);
        assertEquals(0, state.kills);
    }

    @Test
    public void cooldownAfterKillPreventsTightRecoveryLoop() {
        McpWatchdogState state = newState();
        state.onProbe(2_000L, false, PID);
        state.onProbe(4_000L, false, PID);
        state.onProbe(6_000L, false, PID);
        state.onProbe(18_000L, false, PID); // kill, cooldown until 26s
        // 20s/22s/24s 仍失败：在冷却期内不重新恢复
        for (long now = 20_000L; now < 26_000L; now += 2_000L) {
            McpWatchdogState.Decision d = state.onProbe(now, false, PID);
            assertEquals(McpWatchdogState.Action.NONE, d.action);
        }
        assertEquals(1, state.recoveries);
        assertEquals(1, state.kills);
        // 26s 冷却结束，重新开始恢复
        McpWatchdogState.Decision restart = state.onProbe(26_000L, false, PID);
        assertEquals(McpWatchdogState.Action.START_RECOVERY, restart.action);
        assertEquals(2, state.recoveries);
    }
}
